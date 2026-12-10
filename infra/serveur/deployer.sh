#!/usr/bin/env bash
# Déploiement d'une version sur un environnement (ADR 0012 §8). Appelé par « boutique.sh » :
#
#   boutique.sh deployer preprod|prod <commit de 40 caractères> [--sans-preproduction]
#   boutique.sh retour-arriere preprod|prod      remet la version précédente (la base n'est PAS restaurée)
#   boutique.sh sauvegarder preprod|prod         sauvegarde locale de la base
#   boutique.sh sauvegarde-distante preprod|prod   copie chiffrée chez l'hébergeur de sauvegardes (ADR 0013)
#   boutique.sh restaurer preprod|prod <fichier.dump>   remplace la base par ce fichier déchiffré
#   boutique.sh versions                         version en service et précédente de chaque environnement
#
# Un jeton GitHub de lecture peut arriver sur l'entrée standard (déploiement depuis GitHub) : il sert à lire le commit et
# à tirer les images, n'est jamais écrit sur le disque et n'apparaît pas dans la liste des processus.
#
# Étapes : commit présent sur main → fichiers de la version dans son propre dossier → images → (production : mêmes images
# que celles validées en préproduction) → sauvegarde de la base → bascule → contrôle → retour arrière si échec.
set -euo pipefail

ICI="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
B="$ICI/boutique.sh"
RACINE="${BOUTIQUE_RACINE:-/srv/boutique}"
CONFIG="$RACINE/config"
ETAT="$RACINE/etat"
VERSIONS="$RACINE/versions"
SAUVEGARDES="$RACINE/sauvegardes"
GARDER_SAUVEGARDES=10
GARDER_VERSIONS=5
DELAI_DEMARRAGE="${DELAI_DEMARRAGE:-300}"

erreur() { echo "ERREUR : $*" >&2; exit 1; }
etape() { echo "== $*"; }
# Vide si le fichier n'existe pas encore (premier déploiement) : sed échouerait et arrêterait tout, sans message
lire() { [ -f "$1" ] || return 0; sed -n "s/^$2=//p" "$1" | tail -n 1 | tr -d '\r'; }
trap 'echo "ERREUR : arrêt inattendu à la ligne $LINENO de deployer.sh." >&2' ERR
exiger_environnement() { case "${1:-}" in preprod|prod) ;; *) erreur "environnement attendu : preprod ou prod." ;; esac; }
# shellcheck source=../sauvegarde/commun.sh
source "$ICI/../sauvegarde/commun.sh"
# shellcheck source=garde-repli.sh
source "$ICI/garde-repli.sh"
CONFIG_SAUVEGARDE="$CONFIG/sauvegarde.env"

JETON=""
lire_jeton() { # facultatif : une ligne sur l'entrée standard quand elle n'est pas un terminal
  if [ ! -t 0 ]; then IFS= read -r -t 10 JETON || true; fi
  JETON="${JETON%$'\r'}"
  [ -z "$JETON" ] || [[ "$JETON" =~ ^[A-Za-z0-9_]+$ ]] || erreur "jeton illisible."
}

# Un seul déploiement à la fois sur le serveur (les deux environnements partagent la mémoire)
verrouiller() {
  mkdir -p "$ETAT"
  if ! mkdir "$ETAT/verrou" 2>/dev/null; then
    local autre; autre="$(cat "$ETAT/verrou/processus" 2>/dev/null || true)"
    if [ -n "$autre" ] && kill -0 "$autre" 2>/dev/null; then erreur "un déploiement est déjà en cours (processus $autre)."; fi
    echo "Verrou d'un déploiement interrompu : repris."
    rm -rf "$ETAT/verrou"; mkdir "$ETAT/verrou"
  fi
  echo "$$" > "$ETAT/verrou/processus"
  trap 'rm -rf "$ETAT/verrou"' EXIT
}

# ------------------------------------------------------------------------------------------ code de la version

recuperer_version() { # $1 = commit
  local sha="$1" depot="$RACINE/depot.git" url
  url="$(lire "$CONFIG/serveur.env" DEPOT_URL)"
  [ -n "$url" ] || erreur "DEPOT_URL vide dans serveur.env."
  [ -d "$depot" ] || git init -q --bare "$depot"
  (
    if [ -n "$JETON" ]; then
      # Par l'environnement : jamais dans la ligne de commande ni dans la configuration Git
      GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0="http.extraheader"
      GIT_CONFIG_VALUE_0="AUTHORIZATION: basic $(printf 'x-access-token:%s' "$JETON" | base64 | tr -d '\r\n')"
      export GIT_CONFIG_COUNT GIT_CONFIG_KEY_0 GIT_CONFIG_VALUE_0
    fi
    GIT_TERMINAL_PROMPT=0 git -C "$depot" fetch -q "$url" '+refs/heads/main:refs/heads/main'
  ) || echo "Dépôt injoignable : poursuite seulement si le commit est déjà connu du serveur."
  git -C "$depot" cat-file -e "$sha^{commit}" 2>/dev/null || erreur "commit $sha inconnu."
  git -C "$depot" merge-base --is-ancestor "$sha" main || erreur "le commit $sha n'est pas sur la branche main."

  if [ ! -d "$VERSIONS/$sha" ]; then
    mkdir -p "$VERSIONS"
    rm -rf "$VERSIONS/.en-cours"; mkdir "$VERSIONS/.en-cours"
    # Seuls les fichiers dont le serveur a besoin
    git -C "$depot" -c core.autocrlf=false -c core.eol=lf archive "$sha" infra frontend/public/demo \
      | tar -x -C "$VERSIONS/.en-cours"
    mv "$VERSIONS/.en-cours" "$VERSIONS/$sha"
  fi
  [ -f "$VERSIONS/$sha/infra/serveur/boutique.sh" ] || erreur "version $sha incomplète."
}

# ---------------------------------------------------------------------------------------------------- images

image() { echo "$(lire "$CONFIG/serveur.env" REGISTRE)/$1:$2"; } # $1 = backend|frontend, $2 = commit
identifiant() { docker image inspect -f '{{.Id}}' "$1" 2>/dev/null; }

recuperer_images() { # $1 = commit
  local sha="$1" service reference configuration=""
  [ -n "$(lire "$CONFIG/serveur.env" REGISTRE)" ] || erreur "REGISTRE vide dans serveur.env."
  for service in backend frontend; do
    reference="$(image "$service" "$sha")"
    # Étiquette = commit : une image déjà présente est celle-là, elle n'est pas retirée une seconde fois
    [ -z "$(identifiant "$reference")" ] || continue
    if [ -n "$JETON" ] && [ -z "$configuration" ]; then
      # Identification dans un dossier jetable : aucun jeton ne reste sur le serveur
      configuration="$(mktemp -d)"
      printf '%s' "$JETON" | docker --config "$configuration" login "${reference%%/*}" -u x-access-token --password-stdin >/dev/null \
        || { rm -rf "$configuration"; erreur "identification au registre refusée."; }
    fi
    docker ${configuration:+--config "$configuration"} pull -q "$reference" >/dev/null \
      || { rm -rf "${configuration:-}"; erreur "image $reference introuvable : construite par le workflow « Déploiement » ?"; }
  done
  rm -rf "${configuration:-}"
}

# La production ne reçoit que ce qui a tourné en préproduction, à l'image près
verifier_promotion() { # $1 = commit
  local sha="$1" attendu
  attendu="$sha $(identifiant "$(image backend "$sha")") $(identifiant "$(image frontend "$sha")")"
  cut -d' ' -f1-3 "$ETAT/preprod.historique" 2>/dev/null | grep -qxF "$attendu" \
    || erreur "ces images n'ont pas été déployées avec succès en préproduction. Déployez-les d'abord en préproduction."
}

# ------------------------------------------------------------------------------------------- base de données

extraire_base() { # $1 = preprod|prod, $2 = fichier de destination
  bash "$B" "$1" up -d --no-build --wait --wait-timeout "$DELAI_DEMARRAGE" postgres >/dev/null 2>&1 \
    || erreur "PostgreSQL de « $1 » ne démarre pas."
  ( umask 077
    bash "$B" "$1" exec -T postgres sh -c 'exec pg_dump -Fc -U "$POSTGRES_USER" -d "$POSTGRES_DB"' > "$2" ) \
    || { rm -f "$2"; erreur "sauvegarde de « $1 » en échec."; }
  # Une sauvegarde illisible ne vaut rien : sa table des matières est relue tout de suite
  lisible "$1" "$2" || { rm -f "$2"; erreur "sauvegarde illisible."; }
}

lisible() { bash "$B" "$1" exec -T postgres pg_restore --list < "$2" >/dev/null 2>&1; }

sauvegarder() { # $1 = preprod|prod ; sauvegarde locale (non chiffrée, même disque et mêmes droits que la base)
  local nom="$1" dossier="$SAUVEGARDES/$1" fichier version
  mkdir -p "$dossier"; chmod 700 "$SAUVEGARDES" "$dossier"
  version="$(lire "$ETAT/$nom.env" VERSION)"
  fichier="$dossier/$(date -u +%Y%m%d-%H%M%S)-${version:0:7}.dump"
  [ -n "$version" ] || fichier="${fichier%-.dump}-initiale.dump"
  extraire_base "$nom" "$fichier"
  SAUVEGARDE_LOCALE="$fichier"
  echo "Sauvegarde : $fichier"
  find "$dossier" -name '*.dump' | sort -r | tail -n +$((GARDER_SAUVEGARDES + 1)) | xargs -r rm -f
}

# Signal de vie Healthchecks.io, pour la production seulement (la préproduction n'est pas sauvegardée sur horaire)
NOM_SAUVEGARDE=""
signaler_sauvegarde() { # $1 = « /start », « /fail » ou vide
  local url; url="$(lire "$CONFIG/surveillance.env" PING_SAUVEGARDE)"
  [ "$NOM_SAUVEGARDE" != prod ] || [ -z "$url" ] || curl -fsS -m 10 --retry 2 -X POST "$url${1:-}" >/dev/null 2>&1 || true
}

# Sans verrou : la lecture de la base est cohérente pendant que le site (ou un déploiement) travaille
sauvegarde_distante() { # $1 = preprod|prod
  local nom="$1" tmp
  NOM_SAUVEGARDE="$nom"
  signaler_sauvegarde /start
  tmp="$(mktemp -d)"
  # Le fichier en clair ne survit pas à la commande, même interrompue ; tout échec est signalé (ADR 0014)
  trap "code=\$?; rm -rf '$tmp'; [ \$code -eq 0 ] || signaler_sauvegarde /fail" EXIT
  charger_sauvegarde "$CONFIG_SAUVEGARDE"
  extraire_base "$nom" "$tmp/base.dump"
  envoyer_sauvegarde "$nom" "$tmp/base.dump" "$RACINE" 6h
  mkdir -p "$ETAT"
  date -u +%Y-%m-%dT%H:%M:%SZ > "$ETAT/sauvegarde-$nom.dernier"
  signaler_sauvegarde
}

# Restauration dans une base neuve, échangée avec l'actuelle seulement si elle est complète. L'ancienne est gardée.
restaurer() { # $1 = preprod|prod, $2 = fichier déchiffré
  local nom="$1" fichier="${2:-}" confirmation
  [ -s "$fichier" ] || erreur "fichier de sauvegarde introuvable ou vide."
  echo "La base de « $nom » sera REMPLACÉE par $fichier. Tout ce qui a été enregistré depuis sera absent."
  read -r -p "Retapez « $nom » pour confirmer : " confirmation || true
  [ "${confirmation%$'\r'}" = "$nom" ] || erreur "non confirmé : rien n'a été fait."
  verrouiller
  etape "Sauvegarde de la base actuelle"
  sauvegarder "$nom"
  lisible "$nom" "$fichier" || erreur "ce fichier n'est pas une sauvegarde lisible : rien n'a été fait."
  etape "Restauration dans une base neuve"
  base_sql "$nom" 'DROP DATABASE IF EXISTS restauration WITH (FORCE)' && base_sql "$nom" 'CREATE DATABASE restauration' \
    || erreur "base de restauration non créée."
  bash "$B" "$nom" exec -T postgres sh -c 'exec pg_restore -U "$POSTGRES_USER" -d restauration --exit-on-error --no-owner' < "$fichier" \
    || erreur "restauration en échec : la base en service n'a pas été touchée."
  etape "Échange des bases"
  bash "$B" "$nom" stop backend >/dev/null || erreur "le backend ne s'arrête pas."
  base_sql "$nom" 'DROP DATABASE IF EXISTS avant_restauration WITH (FORCE)' \
    && base_sql "$nom" "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = :'nom' AND pid <> pg_backend_pid()" \
    && base_sql "$nom" 'ALTER DATABASE :"nom" RENAME TO avant_restauration' \
    && base_sql "$nom" 'ALTER DATABASE restauration RENAME TO :"nom"' \
    || erreur "échange des bases en échec : vérifier avec « $nom exec postgres psql -l » avant de relancer."
  # Le cache (sans persistance) garde l'ancien catalogue : il est relancé vide
  bash "$B" "$nom" restart redis-cache >/dev/null || true
  demarrer "$nom" || erreur "le site ne répond pas après la restauration (l'ancienne base : « avant_restauration »)."
  echo "RESTAURÉE. L'ancienne base reste sous le nom « avant_restauration » jusqu'à la prochaine restauration."
}

# Une valeur lue dans la base de l'application (garde de repli)
requete_base() { # $1 = preprod|prod, $2 = requête
  printf '%s;\n' "$2" | bash "$B" "$1" exec -T postgres sh -c 'exec psql -v ON_ERROR_STOP=1 -tA -U "$POSTGRES_USER" -d "$POSTGRES_DB"' | tr -d '\r'
}

# Requête sur la base d'administration ; « :nom » désigne la base de l'application
base_sql() { # $1 = preprod|prod, $2 = requête
  printf '%s;\n' "$2" | bash "$B" "$1" exec -T postgres sh -c 'exec psql -v ON_ERROR_STOP=1 -q -o /dev/null -U "$POSTGRES_USER" -d postgres -v nom="$POSTGRES_DB"'
}

# ------------------------------------------------------------------------------------------ bascule et contrôle

demarrer() { # $1 = preprod|prod
  bash "$B" "$1" up -d --no-build --remove-orphans --wait --wait-timeout "$DELAI_DEMARRAGE" || return 1
  # nginx garde l'adresse des anciens conteneurs : il est relancé après eux
  bash "$B" "$1" restart nginx >/dev/null || return 1
  sain "$1"
}

# Le site et l'API répondent à travers le nginx de l'environnement
sain() { # $1 = preprod|prod
  local nom="$1" hote chemin essai
  hote="$(lire "$CONFIG/serveur.env" DOMAINE)"
  [ "$nom" = prod ] || hote="preprod.$hote"
  for chemin in / /api/parametres /api/categories; do
    for essai in $(seq 1 15); do
      MSYS_NO_PATHCONV=1 bash "$B" "$nom" exec -T nginx wget -q -O /dev/null --header "Host: $hote" "http://127.0.0.1$chemin" \
        >/dev/null 2>&1 && break
      [ "$essai" -lt 15 ] || { echo "Contrôle en échec : $chemin ne répond pas." >&2; return 1; }
      sleep 2
    done
  done
}

# REPLI_MIGRATION : dernière migration de la version de repli. Le backend refuse d'écrire ce qu'elle ne saurait pas lire
# (ADR 0017).
ecrire_etat() { # $1 = preprod|prod, $2 = commit, $3 = commit de la version de repli
  printf 'VERSION=%s\nIMAGE_BACKEND=%s\nIMAGE_FRONTEND=%s\nREPLI_MIGRATION=%s\n' \
    "$2" "$(image backend "$2")" "$(image frontend "$2")" "$(migration_max "$3")" > "$ETAT/$1.env"
}

deployer() { # $1 = preprod|prod, $2 = commit, $3 = --sans-preproduction (facultatif, à la main seulement)
  local nom="${1:-}" sha="${2:-}" option="${3:-}" precedent=""
  exiger_environnement "$nom"
  [[ "$sha" =~ ^[0-9a-f]{40}$ ]] || erreur "commit attendu : 40 caractères hexadécimaux."
  case "$option" in ""|--sans-preproduction) ;; *) erreur "option inconnue : $option" ;; esac
  [ -f "$CONFIG/serveur.env" ] || erreur "serveur.env absent."
  lire_jeton
  verrouiller

  etape "Version $sha"
  recuperer_version "$sha"
  recuperer_images "$sha"
  JETON=""
  if [ "$nom" = prod ] && [ "$option" != --sans-preproduction ]; then verifier_promotion "$sha"; fi

  etape "Sauvegarde de la base avant migration"
  sauvegarder "$nom"
  verifier_repli "$nom" "$sha"
  if [ -f "$CONFIG_SAUVEGARDE" ]; then
    # Une panne chez l'hébergeur n'empêche pas un correctif : la sauvegarde locale existe
    ( charger_sauvegarde "$CONFIG_SAUVEGARDE" && envoyer_sauvegarde "$nom" "$SAUVEGARDE_LOCALE" "$RACINE" avant-deploiement ) \
      || echo "ATTENTION : copie distante non envoyée ; la sauvegarde locale est faite, le déploiement continue." >&2
  fi

  etape "Bascule de « $nom »"
  rm -f "$ETAT/$nom.avant"
  if [ -f "$ETAT/$nom.env" ]; then cp "$ETAT/$nom.env" "$ETAT/$nom.avant"; precedent="$(lire "$ETAT/$nom.env" VERSION)"; fi
  # Version de repli : celle qu'on quitte ; au redéploiement de la même, la précédente ; sans précédente, elle-même
  local repli="$precedent"
  [ "$repli" != "$sha" ] || repli="$(lire "$ETAT/$nom.precedent" VERSION)"
  ecrire_etat "$nom" "$sha" "${repli:-$sha}"
  if demarrer "$nom"; then
    [ -z "$precedent" ] || [ "$precedent" = "$sha" ] || cp "$ETAT/$nom.avant" "$ETAT/$nom.precedent"
    rm -f "$ETAT/$nom.avant"
    echo "$sha $(identifiant "$(image backend "$sha")") $(identifiant "$(image frontend "$sha")") $(date -u +%Y-%m-%dT%H:%M:%SZ)" \
      >> "$ETAT/$nom.historique"
    menage || echo "Ménage des anciennes versions incomplet (sans effet sur le déploiement)." >&2
    echo "DÉPLOYÉ : « $nom » sert la version $sha."
    return
  fi

  echo "ÉCHEC du démarrage de la version $sha. Journaux du backend :" >&2
  bash "$B" "$nom" logs --tail 40 backend >&2 || true
  if [ -f "$ETAT/$nom.avant" ]; then
    etape "Retour arrière vers $precedent"
    mv "$ETAT/$nom.avant" "$ETAT/$nom.env"
    demarrer "$nom" || erreur "le retour arrière échoue aussi : intervention nécessaire (voir « $nom logs »)."
    erreur "déploiement annulé : « $nom » sert de nouveau la version $precedent. La base n'a pas été restaurée."
  fi
  rm -f "$ETAT/$nom.env"
  erreur "premier déploiement en échec : aucune version précédente à remettre."
}

retour_arriere() { # $1 = preprod|prod
  local nom="${1:-}" cible
  exiger_environnement "$nom"
  verrouiller
  [ -f "$ETAT/$nom.precedent" ] || erreur "aucune version précédente pour « $nom »."
  cible="$(lire "$ETAT/$nom.precedent" VERSION)"
  etape "Sauvegarde de la base"
  sauvegarder "$nom"
  verifier_repli "$nom" "$cible"
  etape "Retour de « $nom » à la version $cible"
  cp "$ETAT/$nom.env" "$ETAT/$nom.avant"
  ecrire_etat "$nom" "$cible" "$(lire "$ETAT/$nom.avant" VERSION)"
  if demarrer "$nom"; then
    mv "$ETAT/$nom.avant" "$ETAT/$nom.precedent"
    echo "REVENU : « $nom » sert la version $cible. La base n'a pas été restaurée."
    return
  fi
  mv "$ETAT/$nom.avant" "$ETAT/$nom.env"
  demarrer "$nom" || true
  erreur "retour arrière impossible : la version d'avant la commande a été relancée."
}

# Dossiers et images des versions qui ne servent plus à rien. Appelé après un déploiement réussi : il ne doit jamais
# le faire passer pour un échec.
menage() {
  local utiles dossier sha registre
  # Au premier déploiement, il n'y a pas encore de fichier « .precedent »
  utiles="$({ cat "$ETAT"/*.env "$ETAT"/*.precedent 2>/dev/null || true; } | sed -n 's/^VERSION=//p' | sort -u)"
  # Les plus récentes sont gardées en plus de celles qui servent
  find "$VERSIONS" -mindepth 1 -maxdepth 1 -type d ! -name '.*' -printf '%T@ %p\n' | sort -rn | tail -n +$((GARDER_VERSIONS + 1)) \
    | cut -d' ' -f2- | while IFS= read -r dossier; do
      grep -qx "$(basename "$dossier")" <<<"$utiles" || rm -rf "$dossier"
    done
  # Seules des images déjà déployées ici sont retirées, une fois leur dossier supprimé
  registre="$(lire "$CONFIG/serveur.env" REGISTRE)"
  { cat "$ETAT"/*.historique 2>/dev/null || true; } | cut -d' ' -f1 | sort -u | while IFS= read -r sha; do
    if ! grep -qx "$sha" <<<"$utiles" && [ ! -d "$VERSIONS/$sha" ]; then
      docker rmi "$registre/backend:$sha" "$registre/frontend:$sha" >/dev/null 2>&1 || true
    fi
  done
}

versions() {
  local nom
  for nom in preprod prod; do
    echo "$nom : en service $(lire "$ETAT/$nom.env" VERSION || true) ; précédente $(lire "$ETAT/$nom.precedent" VERSION || true)"
  done
}

action="${1:-}"; [ $# -eq 0 ] || shift
case "$action" in
  deployer) deployer "$@" ;;
  retour-arriere) retour_arriere "$@" ;;
  sauvegarder) exiger_environnement "${1:-}"; verrouiller; sauvegarder "$1" ;;
  sauvegarde-distante) exiger_environnement "${1:-}"; sauvegarde_distante "$1" ;;
  restaurer) exiger_environnement "${1:-}"; restaurer "$@" ;;
  versions) versions ;;
  *) sed -n '2,15p' "${BASH_SOURCE[0]}" >&2; exit 2 ;;
esac
