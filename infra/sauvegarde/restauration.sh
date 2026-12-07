#!/usr/bin/env bash
# À lancer sur VOTRE poste (jamais sur le serveur) : c'est le seul endroit où se trouve la clé privée (ADR 0013).
# Il ne faut que Docker et ce dossier (sous Windows : Git Bash).
#
#   restauration.sh nouvelle-cle <fichier>          crée la paire de clés ; affiche la clé publique pour le serveur
#   restauration.sh lister [prod|preprod]           sauvegardes présentes chez l'hébergeur
#   restauration.sh tester [prod|preprod]           TEST MENSUEL : restaure la dernière dans une base jetable et la contrôle
#   restauration.sh recuperer <environnement> <dossier> [rythme/instant]   télécharge et déchiffre (dernière par défaut)
#
# Configuration : $SAUVEGARDE_CONFIG (défaut : ~/.config/boutique/sauvegarde.env), voir sauvegarde.env.modele, avec en plus
# SAUVEGARDE_CLE_PRIVEE=<chemin du fichier créé par « nouvelle-cle »> et une clé d'accès en LECTURE SEULE.
set -euo pipefail

ICI="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CONFIGURATION="${SAUVEGARDE_CONFIG:-$HOME/.config/boutique/sauvegarde.env}"
IMAGE_POSTGRES=postgres:17-alpine
erreur() { echo "ERREUR : $*" >&2; exit 1; }
# shellcheck source=commun.sh
source "$ICI/commun.sh"

TEMPORAIRE=""; CONTENEUR=""
menage() { # les fichiers déchiffrés ne restent jamais sur le disque après un test
  [ -z "$CONTENEUR" ] || docker rm -f -v "$CONTENEUR" >/dev/null 2>&1 || true
  [ -z "$TEMPORAIRE" ] || rm -rf "$TEMPORAIRE"
}
trap menage EXIT

nouvelle_cle() {
  local fichier="${1:-}"
  [ -n "$fichier" ] || erreur "nouvelle-cle <fichier>"
  [ ! -e "$fichier" ] || erreur "$fichier existe déjà : une clé ne s'écrase jamais."
  preparer_outils
  mkdir -p "$(dirname "$fichier")"
  ( umask 077; docker run --rm "$IMAGE_OUTILS" age-keygen 2>/dev/null | tr -d '\r' > "$fichier" )
  grep -q '^AGE-SECRET-KEY-' "$fichier" || { rm -f "$fichier"; erreur "clé non créée."; }
  echo "Clé privée écrite dans $fichier."
  echo "Clé publique, à mettre dans SAUVEGARDE_CLES_PUBLIQUES sur le serveur :"
  sed -n 's/^# public key: //p' "$fichier"
  echo "SANS LA CLÉ PRIVÉE, AUCUNE SAUVEGARDE N'EST LISIBLE : gardez-en deux copies hors de ce poste."
}

# Dernier instant « rythme/AAAAMMJJ-HHMMSS » de la base, tous rythmes réguliers et avant déploiement confondus
dernier() { # $1 = environnement
  { for r in 6h avant-deploiement; do
      rcl "" ro lsf --files-only "distant:$COMPARTIMENT/$1/$r/" 2>/dev/null | sed -n "s#^\(.*\)\.base\.dump\.age\$#\1 $r#p"
    done; } | sort | tail -n 1 | awk '{ print $2 "/" $1 }'
}

lister() { # $1 = environnement
  rcl "" ro lsf --recursive --files-only --format tsp "distant:$COMPARTIMENT/$1/" | sort -t';' -k3
}

recuperer() { # $1 = environnement, $2 = dossier de destination, $3 = rythme/instant
  local nom="$1" dossier="$2" instant="${3:-}" cle partie
  cle="$(valeur "$CONFIGURATION" SAUVEGARDE_CLE_PRIVEE)"
  [ -f "$cle" ] || erreur "SAUVEGARDE_CLE_PRIVEE : fichier introuvable (« $cle »)."
  [ -n "$instant" ] || instant="$(dernier "$nom")"
  [ -n "$instant" ] || erreur "aucune sauvegarde trouvée pour « $nom »."
  mkdir -p "$dossier"; chmod 700 "$dossier"
  for partie in base.dump configuration.tar; do
    if [ -z "$(taille_distante "$nom/$instant.$partie.age")" ]; then
      [ "$partie" = base.dump ] && erreur "$nom/$instant.$partie.age introuvable."
      continue
    fi
    rcl "$dossier" rw copyto "distant:$COMPARTIMENT/$nom/$instant.$partie.age" "/donnees/$partie.age" || erreur "téléchargement en échec."
    # rclone peut finir sans erreur et sans rien copier
    [ -s "$dossier/$partie.age" ] || erreur "$nom/$instant.$partie.age non téléchargé."
    # La clé est passée par l'entrée standard : elle n'est montée dans aucun conteneur
    ( umask 077
      MSYS_NO_PATHCONV=1 docker run --rm -i -v "$(chemin_hote "$dossier"):/donnees:ro" "$IMAGE_OUTILS" \
        age -d -i - "/donnees/$partie.age" < "$cle" > "$dossier/$partie" ) || erreur "déchiffrement en échec : mauvaise clé privée ?"
    rm -f "$dossier/$partie.age"
  done
  INSTANT_RECUPERE="$instant"
}

sql() { MSYS_NO_PATHCONV=1 docker exec -i "$CONTENEUR" psql -h 127.0.0.1 -U essai -d essai -At -c "$1" | tr -d '\r'; }

tester() { # $1 = environnement
  local nom="$1" age_max horodatage secondes heures pret=""
  TEMPORAIRE="$(mktemp -d)"
  recuperer "$nom" "$TEMPORAIRE"
  echo "Sauvegarde : $nom/$INSTANT_RECUPERE"

  CONTENEUR="boutique-restauration-$$"
  docker run -d --name "$CONTENEUR" -e POSTGRES_USER=essai -e POSTGRES_PASSWORD=essai -e POSTGRES_DB=essai "$IMAGE_POSTGRES" >/dev/null
  # Par TCP : pendant son initialisation, le serveur provisoire n'écoute que sur la prise locale
  for _ in $(seq 1 60); do
    if docker exec "$CONTENEUR" pg_isready -h 127.0.0.1 -U essai -q 2>/dev/null; then pret=oui; break; fi
    sleep 1
  done
  [ "$pret" = oui ] || erreur "la base jetable ne démarre pas."
  MSYS_NO_PATHCONV=1 docker exec -i "$CONTENEUR" pg_restore -h 127.0.0.1 -U essai -d essai --exit-on-error --no-owner --no-privileges \
    < "$TEMPORAIRE/base.dump" || erreur "RESTAURATION EN ÉCHEC."

  echo "Restauration réussie :"
  echo "  tables : $(sql "select count(*) from information_schema.tables where table_schema = 'public'")"
  echo "  dernière migration : $(sql "select version from flyway_schema_history where success order by installed_rank desc limit 1")"
  echo "  produits : $(sql 'select count(*) from produit') ; commandes : $(sql 'select count(*) from commande') ; comptes : $(sql 'select count(*) from utilisateur')"
  echo "  dernière commande : $(sql 'select coalesce(max(date_creation)::text, $$aucune$$) from commande')"
  [ "$(sql 'select count(*) from flyway_schema_history where not success')" = 0 ] || erreur "une migration en échec figure dans la base."
  [ "$(sql 'select count(*) from utilisateur')" -gt 0 ] || erreur "aucun compte : la sauvegarde est suspecte."

  if [ -f "$TEMPORAIRE/configuration.tar" ]; then
    tar -tf "$TEMPORAIRE/configuration.tar" | grep -q "config/$nom\.env\$" || erreur "configuration : $nom.env absent."
    echo "  configuration du serveur : lisible ($nom.env présent)"
  else
    echo "  configuration du serveur : absente de cette sauvegarde"
  fi

  # Une sauvegarde qui s'est arrêtée il y a des semaines se restaure très bien : son âge compte autant
  age_max="${SAUVEGARDE_AGE_MAX_HEURES:-12}"
  horodatage="${INSTANT_RECUPERE#*/}"
  secondes="$(date -u -d "${horodatage:0:8} ${horodatage:9:2}:${horodatage:11:2}:${horodatage:13:2}" +%s)"
  heures=$(( ($(date -u +%s) - secondes) / 3600 ))
  echo "  ancienneté : $heures h (maximum admis : $age_max h)"
  [ "$heures" -le "$age_max" ] || erreur "la dernière sauvegarde est trop ancienne : vérifier le serveur."
  echo "TEST DE RESTAURATION RÉUSSI."
}

action="${1:-}"; [ $# -eq 0 ] || shift
case "$action" in
  nouvelle-cle) nouvelle_cle "$@" ;;
  lister) charger_sauvegarde "$CONFIGURATION"; lister "${1:-prod}" ;;
  tester) charger_sauvegarde "$CONFIGURATION"; tester "${1:-prod}" ;;
  recuperer)
    [ $# -ge 2 ] || erreur "recuperer <environnement> <dossier> [rythme/instant]"
    charger_sauvegarde "$CONFIGURATION"; recuperer "$@"
    echo "Récupérée et DÉCHIFFRÉE dans $2 ($1/$INSTANT_RECUPERE). Supprimez ce dossier après usage." ;;
  *) sed -n '2,11p' "${BASH_SOURCE[0]}" >&2; exit 2 ;;
esac
