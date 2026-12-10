#!/usr/bin/env bash
# Exploitation du serveur (ADR 0012) : un seul point d'entrée pour la préproduction, la production et le frontal.
#
#   boutique.sh initialiser                    crée la configuration et les secrets manquants (n'écrase jamais rien)
#   boutique.sh acces preprod|prod             nouveau mot de passe d'accès (affiché une seule fois)
#   boutique.sh preprod|prod <compose…>        docker compose sur l'environnement (ex. « prod ps », « prod up -d »)
#   boutique.sh frontal <compose…>             docker compose sur le frontal
#   boutique.sh frontal appliquer              vérifie la configuration puis recrée le frontal
#   boutique.sh premier-admin preprod|prod     premier super-administrateur (refusé s'il en existe un)
#   boutique.sh medias preprod|prod [--supprimer]  fichiers Cloudinary orphelins : essai à blanc, sauf --supprimer
#   boutique.sh csp preprod|prod [jours]       violations de la CSP signalées par les navigateurs (14 jours)
#   boutique.sh deployer preprod|prod <commit>  déploie la version d'un commit de main (voir deployer.sh)
#   boutique.sh retour-arriere preprod|prod    version précédente ; la base n'est pas restaurée
#   boutique.sh sauvegarder preprod|prod       sauvegarde locale de la base
#   boutique.sh sauvegarde-distante preprod|prod   copie chiffrée hors du serveur (toutes les 6 h, ADR 0013)
#   boutique.sh restaurer preprod|prod <fichier>   remplace la base par une sauvegarde déchiffrée
#   boutique.sh surveillance [essai|medias]    un passage de surveillance, un e-mail d'essai ou le rapport des médias
#   boutique.sh versions                       versions en service
#   boutique.sh certificats preparer           certificats provisoires (premier démarrage du frontal)
#   boutique.sh certificats obtenir            certificats Let's Encrypt (DNS déjà pointé vers le serveur)
#   boutique.sh certificats renouveler         renouvelle ceux qui approchent de l'échéance, puis recharge nginx
#   boutique.sh certificats essayer            répétition du renouvellement, sans rien changer
#
# Dossier de travail : BOUTIQUE_RACINE (/srv/boutique), avec config/ (serveur.env, preprod.env, prod.env) et secrets/.
set -euo pipefail

ICI="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
INFRA="$(dirname "$ICI")"
RACINE="${BOUTIQUE_RACINE:-/srv/boutique}"
PREFIXE="${PREFIXE_PROJET:-boutique}"
CONFIG="$RACINE/config"
SECRETS="$RACINE/secrets"

erreur() { echo "ERREUR : $*" >&2; exit 1; }
# Docker sous Windows (essais locaux) attend des chemins « C:/… » ; sur le serveur, rien ne change
chemin() { if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else printf '%s' "$1"; fi; }

# Valeur d'une clé dans un fichier .env (sans l'exécuter) ; vide si absente
lire() { sed -n "s/^$2=//p" "$1" 2>/dev/null | tail -n 1 | tr -d '\r'; }

# Signal de vie Healthchecks.io (ADR 0014) : sans configuration, ou si le service ne répond pas, rien ne s'arrête
signaler() { # $1 = nom de la variable, $2 = « /start », « /fail » ou vide
  # Sans ce test, lire un fichier absent arrêterait le script : plus aucun certificat renouvelé
  [ -f "$CONFIG/surveillance.env" ] || return 0
  local url; url="$(lire "$CONFIG/surveillance.env" "$1")"
  [ -z "$url" ] || curl -fsS -m 10 --retry 2 -X POST "$url${2:-}" >/dev/null 2>&1 || true
}

surveillance() {
  local python=python3
  "$python" -c '' >/dev/null 2>&1 || python=python
  BOUTIQUE_RACINE="$(chemin "$RACINE")" PREFIXE_PROJET="$PREFIXE" BOUTIQUE_BASH="$(chemin "$BASH")" exec "$python" "$(chemin "$INFRA/surveillance/surveillance.py")" "$@"
}

charger_serveur() {
  [ -f "$CONFIG/serveur.env" ] || erreur "$CONFIG/serveur.env absent : lancer « boutique.sh initialiser »."
  DOMAINE="$(lire "$CONFIG/serveur.env" DOMAINE)"
  EMAIL_ACME="$(lire "$CONFIG/serveur.env" EMAIL_ACME)"
  PROD_PREPARATION="$(lire "$CONFIG/serveur.env" PROD_PREPARATION)"
  ACME_SERVEUR="$(lire "$CONFIG/serveur.env" ACME_SERVEUR)"
  [[ "$DOMAINE" =~ ^[a-z0-9-]+(\.[a-z0-9-]+)+$ ]] || erreur "DOMAINE invalide dans serveur.env : « $DOMAINE »."
  case "$PROD_PREPARATION" in
    oui|non) ;;
    *) erreur "PROD_PREPARATION doit valoir « oui » ou « non » (serveur.env)." ;;
  esac
}

alea_hex() { openssl rand -hex "${1:-24}" | tr -d '\r'; }

generer_environnement() { # $1 = preprod|prod
  local cible="$CONFIG/$1.env" ligne
  if [ -f "$cible" ]; then echo "Conservé : $cible"; return; fi
  : > "$cible"; chmod 600 "$cible"
  # Un tirage par occurrence : aucune valeur n'est partagée entre deux variables ni entre deux environnements
  while IFS= read -r ligne || [ -n "$ligne" ]; do
    ligne="${ligne%$'\r'}"
    case "$ligne" in
      \#*) ;;
      *__ALEA_HEX__*) ligne="${ligne/__ALEA_HEX__/$(alea_hex)}" ;;
      *__ALEA_B64_32__*) ligne="${ligne/__ALEA_B64_32__/$(openssl rand -base64 32 | tr -d '\r\n')}" ;;
      *__ALEA_B64_48__*) ligne="${ligne/__ALEA_B64_48__/$(openssl rand -base64 48 | tr -d '\r\n')}" ;;
    esac
    printf '%s\n' "$ligne" >> "$cible"
  done < "$ICI/modeles/$1.env.modele"
  echo "Créé : $cible"
}

nouvel_acces() { # $1 = preprod|prod
  local mot_de_passe empreinte
  mot_de_passe="$(openssl rand -base64 18 | tr -d '\r\n' | tr '+/' '-_')"
  # Par l'entrée standard : un tirage commençant par « - » serait pris pour une option, et rien n'apparaît dans les processus
  empreinte="$(printf '%s\n' "$mot_de_passe" | openssl passwd -apr1 -stdin | tr -d '\r\n')"
  printf 'acces:%s\n' "$empreinte" > "$SECRETS/frontal/$1.htpasswd"
  chmod 644 "$SECRETS/frontal/$1.htpasswd" # lu par nginx ; ne contient qu'une empreinte
  # Nouveau jeton de cookie : les accès déjà ouverts sont fermés
  printf '%s\n' "$(alea_hex 32)" > "$SECRETS/jetons/$1"
  chmod 600 "$SECRETS/jetons/$1"
  echo "Accès « $1 » — utilisateur : acces  mot de passe : $mot_de_passe  (affiché une seule fois)"
}

initialiser() {
  mkdir -p "$CONFIG" "$SECRETS/frontal" "$SECRETS/jetons"
  chmod 750 "$CONFIG" "$SECRETS"; chmod 755 "$SECRETS/frontal"; chmod 700 "$SECRETS/jetons"
  if [ ! -f "$CONFIG/serveur.env" ]; then
    cp "$ICI/modeles/serveur.env.modele" "$CONFIG/serveur.env"
    echo "Créé : $CONFIG/serveur.env — renseigner DOMAINE et EMAIL_ACME"
  fi
  generer_environnement preprod
  generer_environnement prod
  local e
  for e in preprod prod; do
    [ -f "$SECRETS/frontal/$e.htpasswd" ] && [ -f "$SECRETS/jetons/$e" ] || nouvel_acces "$e"
  done
}

environnement() { # $1 = preprod|prod, puis arguments de docker compose
  local nom="$1"; shift
  # Version déployée : ses fichiers (compose, nginx, boutique.sh) et ses images, jamais ceux du dossier courant. Une
  # préproduction plus récente ne change donc rien à la production.
  local etat="$RACINE/etat/$nom.env" version
  if [ -z "${BOUTIQUE_VERSION_FIXEE:-}" ] && [ -f "$etat" ]; then
    version="$(lire "$etat" VERSION)"
    [ -f "$RACINE/versions/$version/infra/serveur/boutique.sh" ] || erreur "dossier de la version « $version » absent."
    IMAGE_BACKEND="$(lire "$etat" IMAGE_BACKEND)" IMAGE_FRONTEND="$(lire "$etat" IMAGE_FRONTEND)" REPLI_MIGRATION="$(lire "$etat" REPLI_MIGRATION)" BOUTIQUE_VERSION_FIXEE=1       bash "$RACINE/versions/$version/infra/serveur/boutique.sh" "$nom" "$@"
    return
  fi
  charger_serveur
  [ -f "$CONFIG/$nom.env" ] || erreur "$CONFIG/$nom.env absent."
  if [ "$nom" = preprod ]; then
    export NOM_HOTE="preprod.$DOMAINE" PORT_LOCAL="${PORT_PREPROD:-8082}" PROFILS="prod,demo"
    export INDEXATION=false FLUX=false MENTIONS_OBLIGATOIRES=true PREPARATION=false DOSSIER_MEDIAS=preprod/electromenager
  else
    export NOM_HOTE="$DOMAINE" PORT_LOCAL="${PORT_PROD:-8081}" PROFILS=prod DOSSIER_MEDIAS=electromenager
    if [ "$PROD_PREPARATION" = oui ]; then
      export INDEXATION=false FLUX=false MENTIONS_OBLIGATOIRES=false PREPARATION=true
    else
      INDEXATION="$(lire "$CONFIG/prod.env" INDEXATION_AUTORISEE)"
      FLUX="$(lire "$CONFIG/prod.env" FLUX_ACTIFS)"
      export INDEXATION="${INDEXATION:-false}" FLUX="${FLUX:-false}" MENTIONS_OBLIGATOIRES=true PREPARATION=false
    fi
  fi
  FICHIER_ENV="$(chemin "$CONFIG/$nom.env")"; export FICHIER_ENV
  export NGINX_MODE=derriere-frontal
  local fichiers=(-f "$(chemin "$INFRA/docker-compose.yml")" -f "$(chemin "$ICI/docker-compose.environnement.yml")")
  # Images de démonstration : préproduction seulement
  [ "$nom" != preprod ] || fichiers+=(-f "$(chemin "$ICI/docker-compose.demo.yml")")
  docker compose -p "$PREFIXE-$nom" "${fichiers[@]}" --env-file "$FICHIER_ENV" "$@"
}

frontal() { # arguments de docker compose
  charger_serveur
  [ -f "$SECRETS/jetons/preprod" ] && [ -f "$SECRETS/jetons/prod" ] || erreur "Accès non initialisés."
  JETON_PREPROD="$(tr -d '\r\n' < "$SECRETS/jetons/preprod")"
  JETON_PROD="$(tr -d '\r\n' < "$SECRETS/jetons/prod")"
  [[ "$JETON_PREPROD" =~ ^[0-9a-f]{64}$ && "$JETON_PROD" =~ ^[0-9a-f]{64}$ ]] || erreur "Jeton d'accès illisible."
  export DOMAINE JETON_PREPROD JETON_PROD
  export AMONT_PREPROD="${AMONT_PREPROD:-127.0.0.1:${PORT_PREPROD:-8082}}"
  export AMONT_PROD="${AMONT_PROD:-127.0.0.1:${PORT_PROD:-8081}}"
  if [ "$PROD_PREPARATION" = oui ]; then
    export PROTECTION_PROD=Preparation ROBOTS_PROD="noindex, nofollow"
    export COOKIE_PROD="acces_site=$JETON_PROD; Path=/; Secure; HttpOnly; SameSite=Lax; Max-Age=2592000"
  else
    # Site ouvert : aucun cookie d'accès n'est distribué
    export PROTECTION_PROD=off ROBOTS_PROD="" COOKIE_PROD=""
  fi
  DOSSIER_SECRETS_FRONTAL="$(chemin "$SECRETS/frontal")"; export DOSSIER_SECRETS_FRONTAL
  local supplement="${COMPOSE_FRONTAL_SUPPLEMENT:-$ICI/frontal/docker-compose.hote.yml}"
  docker compose -p "$PREFIXE-frontal" \
    -f "$(chemin "$ICI/frontal/docker-compose.yml")" -f "$(chemin "$supplement")" "$@"
}

appliquer_frontal() {
  # Vérification dans un conteneur jetable : une configuration invalide ne remplace jamais celle qui sert
  MSYS_NO_PATHCONV=1 frontal run --rm --no-deps -T frontal nginx -t -q
  frontal up -d --force-recreate --no-deps frontal
}

recharger_frontal() { MSYS_NO_PATHCONV=1 frontal exec -T frontal nginx -s reload; }

certbot_sh() { MSYS_NO_PATHCONV=1 frontal run --rm --no-deps -T --entrypoint sh certbot -c "$1"; }

certbot() { MSYS_NO_PATHCONV=1 frontal run --rm --no-deps -T certbot "$@"; }

# Certificats : « site » (domaine et www) et « preprod »
domaines() { case "$1" in site) echo "-d $DOMAINE -d www.$DOMAINE" ;; preprod) echo "-d preprod.$DOMAINE" ;; esac; }

provisoire() { # $1 = site|preprod : certificat autosigné d'un jour, pour que nginx démarre avant Let's Encrypt
  local d; d="$(mktemp -d)"
  MSYS_NO_PATHCONV=1 openssl req -x509 -newkey rsa:2048 -nodes -days 1 -subj "/CN=provisoire" \
    -keyout "$(chemin "$d/privkey.pem")" -out "$(chemin "$d/fullchain.pem")" 2>/dev/null
  : > "$d/.provisoire"
  tar -C "$d" -c . | certbot_sh "if [ -e /etc/letsencrypt/live/$1/fullchain.pem ]; then cat >/dev/null; else mkdir -p /etc/letsencrypt/live/$1 && tar -x -C /etc/letsencrypt/live/$1; fi"
  rm -rf "$d"
}

certificats() {
  charger_serveur
  local n options
  options=()
  # Serveur ACME de test (essais locaux seulement) : son propre certificat n'est pas reconnu
  [ -z "$ACME_SERVEUR" ] || options=(--server "$ACME_SERVEUR" --no-verify-ssl)
  case "${1:-}" in
    preparer) for n in site preprod; do provisoire "$n"; done ;;
    obtenir)
      [ -n "$EMAIL_ACME" ] || erreur "EMAIL_ACME vide dans serveur.env."
      for n in site preprod; do
        if certbot_sh "[ -e /etc/letsencrypt/renewal/$n.conf ]"; then echo "Certificat « $n » déjà obtenu."; continue; fi
        certbot_sh "rm -rf /etc/letsencrypt/live/$n"
        # shellcheck disable=SC2046
        if ! certbot certonly --webroot -w /var/www/acme --cert-name "$n" $(domaines "$n") \
            --email "$EMAIL_ACME" --agree-tos --non-interactive "${options[@]}"; then
          provisoire "$n"
          erreur "Certificat « $n » refusé : vérifier le DNS et le port 80 (certificat provisoire remis)."
        fi
      done
      recharger_frontal ;;
    renouveler)
      shift
      # Sans attente aléatoire de certbot : la tâche planifiée tire déjà son heure au hasard
      signaler PING_CERTIFICATS /start
      if certbot renew --non-interactive --no-random-sleep-on-renew "${options[@]}" "$@" && recharger_frontal; then
        signaler PING_CERTIFICATS
      else
        signaler PING_CERTIFICATS /fail
        erreur "renouvellement des certificats en échec."
      fi ;;
    essayer) certbot renew --dry-run --non-interactive --no-random-sleep-on-renew "${options[@]}" ;;
    *) erreur "certificats preparer|obtenir|renouveler|essayer" ;;
  esac
}

# Commande d'exploitation exécutée par le backend (voir sn.boutique.serveur) : un conteneur jetable à côté de celui qui
# sert, sans port publié. Les variables « BOUTIQUE_SERVEUR_* » exportées sont transmises par leur nom seulement, pour ne
# pas apparaître dans la liste des processus.
commande_backend() { # $1 = preprod|prod, $2 = commande, puis les noms de variables à transmettre
  local nom="$1" options=(-e "BOUTIQUE_SERVEUR_COMMANDE=$2") variable
  shift 2
  for variable in "$@"; do options+=(-e "$variable"); done
  environnement "$nom" run --rm --no-deps -T "${options[@]}" backend
}

premier_admin() { # $1 = preprod|prod
  local confirmation
  read -r -p "Adresse e-mail du super-administrateur : " BOUTIQUE_SERVEUR_EMAIL
  read -r -p "La même adresse, pour confirmer : " confirmation
  [ "$BOUTIQUE_SERVEUR_EMAIL" = "$confirmation" ] || erreur "Les deux adresses diffèrent : rien n'a été fait."
  read -r -p "Prénom : " BOUTIQUE_SERVEUR_PRENOM
  read -r -p "Nom : " BOUTIQUE_SERVEUR_NOM
  export BOUTIQUE_SERVEUR_EMAIL BOUTIQUE_SERVEUR_PRENOM BOUTIQUE_SERVEUR_NOM
  commande_backend "$1" premier-admin BOUTIQUE_SERVEUR_EMAIL BOUTIQUE_SERVEUR_PRENOM BOUTIQUE_SERVEUR_NOM
}

medias() { # $1 = preprod|prod, $2 = --supprimer (facultatif)
  case "${2:-}" in
    "") export BOUTIQUE_SERVEUR_SUPPRIMER=non ;;
    --supprimer) export BOUTIQUE_SERVEUR_SUPPRIMER=oui ;;
    *) erreur "medias preprod|prod [--supprimer]" ;;
  esac
  commande_backend "$1" medias BOUTIQUE_SERVEUR_SUPPRIMER
}

csp() { # $1 = preprod|prod, $2 = nombre de jours (facultatif)
  export BOUTIQUE_SERVEUR_JOURS="${2:-14}"
  [[ "$BOUTIQUE_SERVEUR_JOURS" =~ ^[0-9]{1,2}$ ]] || erreur "csp preprod|prod [jours]"
  commande_backend "$1" csp BOUTIQUE_SERVEUR_JOURS
}

exiger_environnement() { case "${1:-}" in preprod|prod) ;; *) erreur "$2 preprod|prod" ;; esac; }

commande="${1:-}"; [ $# -eq 0 ] || shift
case "$commande" in
  initialiser) initialiser ;;
  acces)
    case "${1:-}" in preprod|prod) ;; *) erreur "acces preprod|prod" ;; esac
    mkdir -p "$SECRETS/frontal" "$SECRETS/jetons"; nouvel_acces "$1"
    if [ -n "$(frontal ps -q frontal 2>/dev/null)" ]; then appliquer_frontal; fi ;;
  preprod|prod) environnement "$commande" "$@" ;;
  frontal) if [ "${1:-}" = appliquer ]; then appliquer_frontal; else frontal "$@"; fi ;;
  certificats) certificats "$@" ;;
  premier-admin) exiger_environnement "${1:-}" premier-admin; premier_admin "$1" ;;
  medias) exiger_environnement "${1:-}" medias; medias "$@" ;;
  surveillance) surveillance "$@" ;;
  csp) exiger_environnement "${1:-}" csp; csp "$@" ;;
  deployer|retour-arriere|sauvegarder|sauvegarde-distante|restaurer|versions) exec bash "$ICI/deployer.sh" "$commande" "$@" ;;
  *) sed -n '2,24p' "${BASH_SOURCE[0]}" >&2; exit 2 ;;
esac
