#!/usr/bin/env bash
# Vérifie les en-têtes de sécurité que nginx pose selon l'adresse : caméra permise dans /admin seulement, CSP en
# observation sur les documents, isolation de la fenêtre sur /admin et /compte. Lance nginx avec les vrais modèles, sans
# backend ni SSR (les réponses 502 portent les en-têtes « always »).
#
# Usage : infra/scripts/verifier_entetes_nginx.sh        (Docker requis)
set -euo pipefail
export MSYS_NO_PATHCONV=1

racine="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
if command -v cygpath >/dev/null 2>&1; then racine="$(cygpath -m "$racine")"; fi
nginx="$racine/infra/nginx"
nom="nginx-verif-entetes-$$"
reseau="reseau-verif-entetes-$$"
nettoyer() {
  docker rm -f "$nom" >/dev/null 2>&1 || true
  docker network rm "$reseau" >/dev/null 2>&1 || true
}
trap nettoyer EXIT

docker network create "$reseau" >/dev/null
docker run -d --name "$nom" --network "$reseau" -p 127.0.0.1::80 \
  -v "$nginx/default.conf.template:/etc/nginx/templates/default.conf.template:ro" \
  -v "$nginx/commun/emplacements.conf.template:/etc/nginx/templates/commun/emplacements.conf.template:ro" \
  -v "$nginx/modes/http.conf.template:/etc/nginx/templates/mode/serveurs.conf.template:ro" \
  -e NGINX_DEBIT_API=1000r/s -e NGINX_RAFALE_API=1000 -e NGINX_DEBIT_RECHERCHE=1000r/s -e NGINX_RAFALE_RECHERCHE=1000 \
  -e NGINX_DEBIT_PAGES=1000r/s -e NGINX_RAFALE_PAGES=1000 -e NGINX_TAILLE_MAX_IMPORT=6m \
  -e NGINX_CSP_ENTETE=Content-Security-Policy-Report-Only -e NGINX_MICRO_CACHE_ACTIF=1 -e NGINX_MICRO_CACHE_DUREE=5s \
  nginx:1.29-alpine >/dev/null
port="$(docker port "$nom" 80/tcp | head -n1 | sed 's/.*://')"
base="http://127.0.0.1:$port"
for _ in $(seq 1 30); do
  curl -s -o /dev/null "$base/actuator/x" && break
  sleep 1
done

echecs=0
verifier() { # $1 = libellé, $2 = commande de test appliquée à $entetes
  if eval "$2"; then echo "ok    $1"; else echo "ÉCHEC $1"; echecs=1; fi
}
lire() { entetes="$(curl -s -D - -o /dev/null --max-time 20 "$base$1" | tr -d '\r')"; }
valeur() { printf '%s\n' "$entetes" | sed -n "s/^$1: //Ip"; }
une_fois() { [ "$(printf '%s\n' "$entetes" | grep -ci "^$1:")" = 1 ]; }

for chemin in / /produit/x /panier /suivi/jeton /commande/retour/jeton /compte /compte/connexion /administration; do
  lire "$chemin"
  verifier "$chemin : caméra interdite" 'une_fois Permissions-Policy && [[ "$(valeur Permissions-Policy)" == "camera=()"* ]]'
done
for chemin in /admin /admin/stock /admin/connexion; do
  lire "$chemin"
  verifier "$chemin : caméra permise au site seulement" 'une_fois Permissions-Policy && [[ "$(valeur Permissions-Policy)" == "camera=(self), microphone=(), geolocation=()" ]]'
done
for chemin in / /admin /compte /suivi/jeton; do
  lire "$chemin"
  verifier "$chemin : CSP en observation, avec adresse des rapports" \
    'une_fois Content-Security-Policy-Report-Only && [[ "$(valeur Content-Security-Policy-Report-Only)" == *"report-uri /api/rapports-csp"* ]] && [ -z "$(valeur Content-Security-Policy)" ]'
done
for chemin in /api/produits /polices/inter.woff2 /main-ABC.js; do
  lire "$chemin"
  verifier "$chemin : pas de CSP (ce n'est pas un document)" '[ -z "$(valeur Content-Security-Policy-Report-Only)" ]'
done
for chemin in /admin /compte/connexion; do
  lire "$chemin"
  verifier "$chemin : fenêtre isolée" '[ "$(valeur Cross-Origin-Opener-Policy)" = same-origin-allow-popups ]'
done
for chemin in / /commande; do
  lire "$chemin"
  verifier "$chemin : fenêtre non isolée (Tag Assistant)" '[ -z "$(valeur Cross-Origin-Opener-Policy)" ]'
done
for chemin in /suivi/jeton /mes-versements/jeton /mon-devis/jeton /rendez-vous/jeton /technicien; do
  lire "$chemin"
  verifier "$chemin : aucun Referer" '[ "$(valeur Referrer-Policy)" = no-referrer ]'
  verifier "$chemin : jamais indexée" '[[ "$(valeur X-Robots-Tag)" == *noindex* ]]'
done

[ "$echecs" = 0 ] || { echo "En-têtes nginx non conformes." >&2; exit 1; }
echo "En-têtes conformes."
