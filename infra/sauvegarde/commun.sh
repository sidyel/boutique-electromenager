# Fonctions communes aux sauvegardes distantes (ADR 0013). À inclure avec « source » ; ne s'exécute pas seul.
# L'appelant fournit « erreur() » et charge une configuration avec « charger_sauvegarde <fichier> ».

DOSSIER_OUTILS="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

# Docker sous Windows (poste de vérification) attend des chemins « C:/… »
chemin_hote() { if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else printf '%s' "$1"; fi; }
valeur() { sed -n "s/^$2=//p" "$1" 2>/dev/null | tail -n 1 | tr -d '\r'; }

preparer_outils() {
  # L'étiquette suit le contenu du Dockerfile : une modification reconstruit l'image
  IMAGE_OUTILS="boutique-sauvegarde:$(tr -d '\r' < "$DOSSIER_OUTILS/Dockerfile" | cksum | cut -d' ' -f1)"
  docker image inspect "$IMAGE_OUTILS" >/dev/null 2>&1 && return 0
  docker build -q -t "$IMAGE_OUTILS" "$(chemin_hote "$DOSSIER_OUTILS")" >/dev/null || erreur "image des outils de sauvegarde non construite."
}

charger_sauvegarde() { # $1 = fichier de configuration
  local fichier="$1" type identifiant secret
  [ -f "$fichier" ] || erreur "configuration des sauvegardes absente : $fichier"
  type="$(valeur "$fichier" SAUVEGARDE_TYPE)"
  identifiant="$(valeur "$fichier" SAUVEGARDE_IDENTIFIANT)"
  secret="$(valeur "$fichier" SAUVEGARDE_SECRET)"
  COMPARTIMENT="$(valeur "$fichier" SAUVEGARDE_COMPARTIMENT)"
  CLES_PUBLIQUES="$(valeur "$fichier" SAUVEGARDE_CLES_PUBLIQUES)"
  RESEAU_OUTILS="$(valeur "$fichier" SAUVEGARDE_RESEAU)"
  [ -n "$identifiant" ] && [ -n "$secret" ] && [ -n "$COMPARTIMENT" ] || erreur "$fichier : identifiant, secret et compartiment obligatoires."
  # Transmis à rclone par des variables d'environnement : rien n'apparaît dans la liste des processus ni sur le disque
  export RCLONE_CONFIG_DISTANT_TYPE="$type"
  case "$type" in
    b2)
      export RCLONE_CONFIG_DISTANT_ACCOUNT="$identifiant" RCLONE_CONFIG_DISTANT_KEY="$secret"
      VARIABLES_RCLONE=(TYPE ACCOUNT KEY) ;;
    s3) # essais locaux (MinIO) ou autre hébergeur compatible
      export RCLONE_CONFIG_DISTANT_PROVIDER=Other RCLONE_CONFIG_DISTANT_ACCESS_KEY_ID="$identifiant"
      export RCLONE_CONFIG_DISTANT_SECRET_ACCESS_KEY="$secret"
      RCLONE_CONFIG_DISTANT_ENDPOINT="$(valeur "$fichier" SAUVEGARDE_POINT_ACCES)"; export RCLONE_CONFIG_DISTANT_ENDPOINT
      # La clé du serveur n'a pas le droit de lire : aucune consultation d'objet avant ou après l'envoi
      export RCLONE_CONFIG_DISTANT_NO_CHECK_BUCKET=true RCLONE_CONFIG_DISTANT_NO_HEAD=true RCLONE_CONFIG_DISTANT_NO_HEAD_OBJECT=false
      VARIABLES_RCLONE=(TYPE PROVIDER ACCESS_KEY_ID SECRET_ACCESS_KEY ENDPOINT NO_CHECK_BUCKET NO_HEAD NO_HEAD_OBJECT) ;;
    *) erreur "$fichier : SAUVEGARDE_TYPE doit valoir « b2 » ou « s3 »." ;;
  esac
  preparer_outils
}

# $1 = dossier local monté sur /donnees (vide : aucun), $2 = « ro » ou « rw », le reste = arguments de rclone
rcl() {
  local dossier="$1" mode="$2" options=() v
  shift 2
  for v in "${VARIABLES_RCLONE[@]}"; do options+=(-e "RCLONE_CONFIG_DISTANT_$v"); done
  [ -z "$RESEAU_OUTILS" ] || options+=(--network "$RESEAU_OUTILS")
  [ -z "$dossier" ] || options+=(-v "$(chemin_hote "$dossier"):/donnees:$mode")
  MSYS_NO_PATHCONV=1 docker run --rm -i "${options[@]}" "$IMAGE_OUTILS" rclone --config /dev/null --retries 3 --log-level ERROR "$@"
}

# Chiffre l'entrée standard vers la sortie standard, pour toutes les clés publiques configurées
chiffrer() {
  local options=() cle
  [ -n "$CLES_PUBLIQUES" ] || erreur "SAUVEGARDE_CLES_PUBLIQUES vide : rien ne part en clair."
  for cle in $CLES_PUBLIQUES; do
    [[ "$cle" =~ ^age1[0-9a-z]+$ ]] || erreur "clé publique illisible : une clé commence par « age1 »."
    options+=(-r "$cle")
  done
  docker run --rm -i "$IMAGE_OUTILS" age "${options[@]}"
}

# Taille d'un fichier distant, vide s'il n'existe pas. Par la liste de son dossier : le serveur n'a pas le droit de
# consulter un objet.
taille_distante() { # $1 = chemin dans le compartiment
  rcl "" ro lsf --files-only --format ps "distant:$COMPARTIMENT/${1%/*}/" 2>/dev/null \
    | awk -F';' -v nom="${1##*/}" '{ sub(/\r$/, "") } $1 == nom { print $2 }'
}

envoyer_fichier() { # $1 = dossier local, $2 = nom du fichier, $3 = chemin distant
  local attendu obtenu
  # Pour l'envoi seulement : en lecture, ce réglage ferait ignorer le fichier demandé sans erreur
  RCLONE_CONFIG_DISTANT_NO_HEAD_OBJECT=true rcl "$1" ro copyto --no-check-dest "/donnees/$2" "distant:$COMPARTIMENT/$3" || erreur "envoi de $3 en échec."
  attendu="$(wc -c < "$1/$2" | tr -d ' ')"
  obtenu="$(taille_distante "$3")"
  [ "$obtenu" = "$attendu" ] || erreur "envoi de $3 incomplet (attendu $attendu octets, trouvé « $obtenu »)."
}

# Envoie une sauvegarde chiffrée de la base (et, si donnée, de la configuration du serveur).
#   $1 = preprod|prod, $2 = dump de la base, $3 = dossier contenant config/ et secrets/ (ou vide), $4 = 6h|avant-deploiement
# Au rythme « 6h », la première sauvegarde de la semaine et du mois est aussi rangée sous « hebdo » et « mensuel » :
# chaque dossier a sa propre durée de conservation, appliquée par l'hébergeur (le serveur ne peut rien supprimer).
envoyer_sauvegarde() {
  local nom="$1" dump="$2" racine="$3" rythme="$4" instant tmp periode dossier liste parties
  instant="$(date -u +%Y%m%d-%H%M%S)"
  tmp="$(mktemp -d)"
  ( umask 077
    chiffrer < "$dump" > "$tmp/base.dump.age" ) || { rm -rf "$tmp"; erreur "chiffrement de la base en échec."; }
  parties=(base.dump.age)
  if [ -n "$racine" ]; then
    # Sans les clés de chiffrement de la configuration, une base restaurée serait en partie illisible (codes TOTP)
    ( umask 077
      tar -C "$racine" -c config secrets | chiffrer > "$tmp/configuration.tar.age" ) \
      || { rm -rf "$tmp"; erreur "chiffrement de la configuration en échec."; }
    parties+=(configuration.tar.age)
  fi
  local partie
  for partie in "${parties[@]}"; do envoyer_fichier "$tmp" "$partie" "$nom/$rythme/$instant.$partie"; done
  echo "Envoyé : $nom/$rythme/$instant (${parties[*]})"
  if [ "$rythme" = 6h ]; then
    for dossier in hebdo mensuel; do
      if [ "$dossier" = hebdo ]; then periode="$(date -u +%G-S%V)"; else periode="$(date -u +%Y-%m)"; fi
      liste="$(rcl "" ro lsf --files-only "distant:$COMPARTIMENT/$nom/$dossier/" 2>/dev/null || true)"
      for partie in "${parties[@]}"; do
        grep -q "^$periode\.$partie" <<<"$liste" && continue
        envoyer_fichier "$tmp" "$partie" "$nom/$dossier/$periode.$partie"
        echo "Envoyé : $nom/$dossier/$periode.$partie"
      done
    done
  fi
  rm -rf "$tmp"
}
