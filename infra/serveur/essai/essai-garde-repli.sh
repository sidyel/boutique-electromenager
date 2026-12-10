#!/usr/bin/env bash
# Garde de repli (ADR 0017) sans serveur ni Docker : un faux dépôt de deux versions et des réponses de base simulées.
# Vérifie aussi que deployer.sh l'appelle bien et que la production a son propre dossier de médias.
set -uo pipefail
ICI="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SERVEUR="$(dirname "$ICI")"

ECHECS=0
ok()    { echo "  ok    $1"; }
echec() { echo "  ÉCHEC $1"; ECHECS=$((ECHECS + 1)); }

RACINE="$(mktemp -d)"
trap 'rm -rf "$RACINE"' EXIT
git init -q -b main "$RACINE/travail"
version() { # $1 = numéro de la dernière migration
  mkdir -p "$RACINE/travail/backend/src/main/resources/db/migration"
  echo "-- $1" > "$RACINE/travail/backend/src/main/resources/db/migration/V$1__essai.sql"
  # Ce que deployer.sh extrait d'une version
  mkdir -p "$RACINE/travail/infra/serveur" "$RACINE/travail/frontend/public/demo"
  touch "$RACINE/travail/infra/serveur/boutique.sh" "$RACINE/travail/frontend/public/demo/vide"
  git -C "$RACINE/travail" -c core.autocrlf=false add -A
  git -C "$RACINE/travail" -c user.name=essai -c user.email=essai@boutique.test commit -q -m "V$1"
  git -C "$RACINE/travail" rev-parse HEAD
}
V44="$(version 44)"; V49="$(version 49)"; V51="$(version 51)"
git clone -q --bare "$RACINE/travail" "$RACINE/depot.git"

erreur() { echo "ERREUR : $*" >&2; exit 1; }
# Base simulée : MIGRATIONS appliquées jusqu'à MAX_BASE, LIGNES et TECHNICIENS valent « t » ou « f »
requete_base() {
  case "$2" in
    *to_regclass*) [ "$MAX_BASE" -gt 0 ] && echo t || echo f ;;
    *flyway_schema_history*) local v="${2#*version = \'}"; [ "${v%%\'*}" -le "$MAX_BASE" ] && echo t || echo f ;;
    *ligne_commande*) echo "$LIGNES" ;;
    *TECHNICIEN*) echo "$TECHNICIENS" ;;
    *) return 1 ;;
  esac
}
# shellcheck source=../garde-repli.sh
source "$SERVEUR/garde-repli.sh"

permis() { if (verifier_repli prod "$2") >/dev/null 2>&1; then ok "$1"; else echec "$1 (refusé)"; fi; }
refuse() { if (verifier_repli prod "$2") >/dev/null 2>&1; then echec "$1 (accepté)"; else ok "$1"; fi; }

[ "$(migration_max "$V49")" = 49 ] && ok "dernière migration lue dans le dépôt" || echec "migration_max"
MAX_BASE=0 LIGNES=f TECHNICIENS=f;  permis "premier déploiement, base vide" "$V44"
MAX_BASE=51 LIGNES=f TECHNICIENS=f; permis "retour permis tant qu'aucune donnée ne l'interdit" "$V44"
MAX_BASE=51 LIGNES=f TECHNICIENS=t; refuse "un technicien existe : pas de retour sous V50" "$V49"
permis "un technicien existe : retour à une version qui le lit" "$V51"
MAX_BASE=51 LIGNES=t TECHNICIENS=f; refuse "des prestations vendues : pas de retour sous V45" "$V44"
permis "des prestations vendues : V49 les lit" "$V49"
MAX_BASE=44 LIGNES=t TECHNICIENS=t; permis "base jamais migrée jusqu'au palier : requête non posée" "$V44"
requete_base() { return 1; }
refuse "base illisible : on ne bascule pas" "$V49"

[ "$(grep -c 'verifier_repli "\$nom"' "$SERVEUR/deployer.sh")" -eq 2 ] \
  && ok "appelée au déploiement et au retour arrière" || echec "appels dans deployer.sh"
grep -q 'DOSSIER_MEDIAS=electromenager$' "$SERVEUR/boutique.sh" && ! grep -q 'DOSSIER_MEDIAS=boutique' "$SERVEUR/boutique.sh" \
  && ok "médias de production dans « electromenager »" || echec "dossier de médias de la production"

echo "== deployer.sh de bout en bout, avec un faux Docker"
FAUX="$RACINE/faux"
mkdir -p "$FAUX/serveur" "$FAUX/sauvegarde" "$FAUX/bin" "$RACINE/config"
cp "$SERVEUR/deployer.sh" "$SERVEUR/garde-repli.sh" "$FAUX/serveur/"
cp "$SERVEUR/../sauvegarde/commun.sh" "$FAUX/sauvegarde/"
# boutique.sh : répond aux requêtes de la garde, rend une « sauvegarde », accepte tout le reste
cat > "$FAUX/serveur/boutique.sh" <<'FIN'
case "$*" in
  *pg_dump*) echo sauvegarde ;;
  *"-tA"*)
    requete="$(cat)"
    case "$requete" in
      *to_regclass*|*flyway_schema_history*) echo t ;;
      *TECHNICIEN*) echo "${TECHNICIENS:-f}" ;;
      *) echo f ;;
    esac ;;
  *pg_restore*) cat >/dev/null ;;
esac
FIN
printf '#!/bin/sh\necho identifiant\n' > "$FAUX/bin/docker"; chmod +x "$FAUX/bin/docker"
printf 'DEPOT_URL=%s\nREGISTRE=essai\nDOMAINE=boutique.test\n' "$RACINE/depot.git" > "$RACINE/config/serveur.env"
D() { PATH="$FAUX/bin:$PATH" BOUTIQUE_RACINE="$RACINE" bash "$FAUX/serveur/deployer.sh" "$@" </dev/null >"$RACINE/sortie" 2>&1; }
etat() { sed -n "s/^$1=//p" "$RACINE/etat/preprod.env"; }
attendu() { # $1 = libellé, $2 = version, $3 = migration de repli
  if [ "$(etat VERSION)" = "$2" ] && [ "$(etat REPLI_MIGRATION)" = "$3" ]; then ok "$1"
  else echec "$1 (version $(etat VERSION | head -c 7), repli $(etat REPLI_MIGRATION)) : $(tail -n 3 "$RACINE/sortie")"; fi
}

D deployer preprod "$V44"; attendu "premier déploiement : repli = elle-même" "$V44" 44
D deployer preprod "$V49"; attendu "deuxième : repli = la version quittée" "$V49" 44
D deployer preprod "$V51"; attendu "troisième" "$V51" 49
D deployer preprod "$V51"; attendu "même version redéployée : repli inchangé" "$V51" 49
D retour-arriere preprod;  attendu "retour arrière : le repli devient la version quittée" "$V49" 51
TECHNICIENS=t D deployer preprod "$V44" && echec "ancienne version acceptée malgré un technicien" || attendu "ancienne version refusée, rien n'a changé" "$V49" 51
D deployer preprod "$V44"; D deployer preprod "$V51"
TECHNICIENS=t D retour-arriere preprod && echec "retour arrière accepté malgré un technicien" || attendu "retour arrière refusé, rien n'a changé" "$V51" 44

[ "$ECHECS" -eq 0 ] || exit 1
