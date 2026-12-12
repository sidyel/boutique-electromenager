#!/usr/bin/env bash
# Vérifie le micro-cache des pages publiques (default.conf.template, emplacements.conf.template) avec les vrais modèles nginx
# et un faux serveur de rendu qui répond un identifiant unique par requête : un identifiant identique = réponse servie du cache.
#   - sans cookie : MISS puis HIT, même contenu ; les paramètres de suivi publicitaire (utm_*, fbclid…) ne changent pas la clé,
#     un filtre ou une page la changent ;
#   - cookies sans effet (consentement, publicité) : servi du cache comme sans cookie ; tout autre cookie (panier, session, accès
#     protégé, inconnu, ou un nom qui ressemble) ou un en-tête Authorization : toujours BYPASS, contenu neuf ;
#   - jamais de cache pour l'API, le compte, l'administration, le technicien, les pages à jeton, le tunnel, le panier, la recherche ;
#   - une 404 ou une réponse qui pose un cookie n'est pas gardée ; les en-têtes de sécurité restent sur une réponse du cache ;
#   - l'interrupteur NGINX_MICRO_CACHE_ACTIF=0 coupe tout.
#
# Usage : infra/scripts/verifier_micro_cache.sh        (Docker requis)
set -euo pipefail
export MSYS_NO_PATHCONV=1

racine="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
if command -v cygpath >/dev/null 2>&1; then racine="$(cygpath -m "$racine")"; fi
nginx="$racine/infra/nginx"
suffixe="$$"
reseau="reseau-verif-cache-$suffixe"
conteneurs=()
nettoyer() {
  for c in "${conteneurs[@]}"; do docker rm -f "$c" >/dev/null 2>&1 || true; done
  docker network rm "$reseau" >/dev/null 2>&1 || true
}
trap nettoyer EXIT
docker network create "$reseau" >/dev/null

# Faux serveur de rendu : « frontend:4000 » ; le corps est l'identifiant de la requête
conf_amont='server { listen 4000;
  location = /produit/absent { return 404 "absent"; }
  location = /produit/avec-cookie { add_header Set-Cookie "a=b; Path=/"; return 200 "$request_id"; }
  location / { default_type text/html; return 200 "$request_id"; } }'
docker run -d --name "amont-verif-cache-$suffixe" --network "$reseau" --network-alias frontend -e CONF="$conf_amont" \
  nginx:1.29-alpine sh -c 'printf "%s" "$CONF" > /etc/nginx/conf.d/default.conf && exec nginx -g "daemon off;"' >/dev/null
conteneurs+=("amont-verif-cache-$suffixe")

demarrer() { # $1 = nom, $2 = 1 ou 0 (interrupteur) ; écrit l'adresse dans $base
  docker run -d --name "$1" --network "$reseau" -p 127.0.0.1::80 \
    -v "$nginx/default.conf.template:/etc/nginx/templates/default.conf.template:ro" \
    -v "$nginx/commun/emplacements.conf.template:/etc/nginx/templates/commun/emplacements.conf.template:ro" \
    -v "$nginx/modes/http.conf.template:/etc/nginx/templates/mode/serveurs.conf.template:ro" \
    -e NGINX_DEBIT_API=1000r/s -e NGINX_RAFALE_API=1000 -e NGINX_DEBIT_RECHERCHE=1000r/s -e NGINX_RAFALE_RECHERCHE=1000 \
    -e NGINX_DEBIT_PAGES=1000r/s -e NGINX_RAFALE_PAGES=1000 -e NGINX_TAILLE_MAX_IMPORT=6m \
    -e NGINX_CSP_ENTETE=Content-Security-Policy-Report-Only -e NGINX_MICRO_CACHE_ACTIF="$2" -e NGINX_MICRO_CACHE_DUREE=60s \
    nginx:1.29-alpine >/dev/null
  conteneurs+=("$1")
  local port; port="$(docker port "$1" 80/tcp | head -n1 | sed 's/.*://')"
  base="http://127.0.0.1:$port"
  for _ in $(seq 1 30); do curl -s -o /dev/null "$base/actuator/x" && break; sleep 1; done
}

echecs=0
ok() { echo "ok    $1"; }
ko() { echo "ÉCHEC $1"; echecs=1; }
verifier() { if eval "$2"; then ok "$1"; else ko "$1"; fi; }
# $1 = chemin, puis options de curl ; remplit $entetes (en-têtes) et $corps
lire() { local chemin="$1"; shift
  local sortie; sortie="$(curl -s -D - --max-time 20 "$@" "$base$chemin" | tr -d '\r')"
  entetes="$(printf '%s\n' "$sortie" | sed '/^$/q')"; corps="$(printf '%s\n' "$sortie" | sed '1,/^$/d')"; }
cache() { printf '%s\n' "$entetes" | sed -n 's/^X-Cache: //Ip'; }
statut() { printf '%s\n' "$entetes" | head -n1 | cut -d' ' -f2; }

demarrer "nginx-verif-cache-$suffixe" 1

# --- Sans cookie : MISS puis HIT, même contenu ---------------------------------------------------------------------
for chemin in / /categorie/climatiseurs /produit/split-1-5-cv /pack/pack-chambre /packs /faq /installation /installation/pose/dakar /blog /blog/un-article /marque/lg; do
  lire "$chemin"; premier="$corps"; c1="$(cache)"
  lire "$chemin"; c2="$(cache)"
  verifier "$chemin : MISS puis HIT avec le même contenu" '[ "$c1" = MISS ] && [ "$c2" = HIT ] && [ "$corps" = "$premier" ] && [ -n "$corps" ]'
done

# --- Paramètres de suivi : même entrée ; filtres et pages : entrée propre -------------------------------------------
lire "/categorie/clim"; reference="$corps"
lire "/categorie/clim?fbclid=ABC&utm_source=meta&utm_campaign=x"
verifier "paramètres de suivi seuls : même entrée de cache" '[ "$(cache)" = HIT ] && [ "$corps" = "$reference" ]'
lire "/categorie/clim?gclid=Z"
verifier "gclid seul : même entrée de cache" '[ "$(cache)" = HIT ] && [ "$corps" = "$reference" ]'
lire "/categorie/clim?page=2"; deux="$corps"
verifier "une page de liste a son entrée propre" '[ "$(cache)" = MISS ] && [ "$corps" != "$reference" ]'
lire "/categorie/clim?page=2"
verifier "…et elle est gardée" '[ "$(cache)" = HIT ] && [ "$corps" = "$deux" ]'
lire "/categorie/clim?page=2&utm_source=meta"
verifier "filtre + suivi : entrée propre (pas de confusion avec la page sans filtre)" '[ "$corps" != "$reference" ]'

# --- Cookies sans effet (consentement, publicité) : servi du cache, comme sans cookie ------------------------------------------
lire "/"; sans="$corps"
for cookie in "em_consentement=v1.a1.p1.1797000000" "_ga=GA1.1.1.2; _ga_ABC123=GS1.1.3; _gcl_au=1.1.2; _fbp=fb.1.1.2; _fbc=fb.1.2.3"               "em_attribution=x; em_identifiants=y; _gid=z; _gcl_aw=a; _gac_UA123=b"; do
  lire "/" -H "Cookie: $cookie"
  verifier "cookies sans effet ($cookie) : servi du cache, même contenu" '[ "$(cache)" = HIT ] && [ "$corps" = "$sans" ]'
done

# --- Tout autre cookie, ou Authorization : jamais servi depuis le cache, jamais écrit --------------------------------------------
for cookie in "em_panier_invite=abc" "em_jeton_rafraichissement=abc" "acces_site=abc" "inconnu=1"               "em_consentement=v1.a1.p1.1797000000; em_panier_invite=abc" "_ga=GA1.1.1; session=1" "em_panier_invite=abc; _fbp=x"               "xem_consentement=1" "em_consentement_autre=1"; do
  lire "/" -H "Cookie: $cookie"; a="$corps"; c1="$(cache)"
  lire "/" -H "Cookie: $cookie"; b="$corps"
  verifier "cookie ($cookie) : BYPASS, contenu frais" '[ "$c1" = BYPASS ] && [ "$(cache)" = BYPASS ] && [ "$a" != "$b" ] && [ "$a" != "$sans" ]'
done
lire "/" -H "Authorization: Bearer x"
verifier "avec Authorization : BYPASS" '[ "$(cache)" = BYPASS ]'
lire "/produit/split-1-5-cv" -H "Cookie: em_panier_invite=abc"
verifier "fiche produit avec cookie de panier : BYPASS" '[ "$(cache)" = BYPASS ]'
lire "/"
verifier "le contenu du visiteur sans cookie reste celui du cache (aucune écriture par un visiteur avec cookie)" '[ "$corps" = "$sans" ] && [ "$(cache)" = HIT ]'

# --- Jamais de cache : API, compte, administration, technicien, pages à jeton, tunnel, panier, recherche ----------------
for chemin in /compte /compte/commandes /admin /admin/commandes /technicien /technicien/interventions \
              /suivi/abc /commande/retour/abc /rendez-vous/abc /mes-versements/abc /mon-devis/abc /commande /panier "/recherche?q=clim"; do
  lire "$chemin"; premier="$corps"; lire "$chemin"
  verifier "$chemin : jamais servi depuis le cache" '[ "$(cache)" != HIT ] && [ "$(cache)" != STALE ] && [ "$corps" != "$premier" ]'
done
# Routes du backend (absent ici : réponse 502 identique) : elles n'ont aucun accès au cache, donc pas d'en-tête X-Cache
for chemin in /api/produits /api/categories /api/panier /sitemap.xml /robots.txt /flux/meta.xml; do
  lire "$chemin"; lire "$chemin"
  verifier "$chemin : hors du cache (aucun en-tête X-Cache)" '[ -z "$(cache)" ]'
done

# --- Réponses non gardées ------------------------------------------------------------------------------------------------
lire "/produit/absent"; lire "/produit/absent"
verifier "une 404 n'est pas gardée" '[ "$(statut)" = 404 ] && [ "$(cache)" = MISS ]'
lire "/produit/avec-cookie"; lire "/produit/avec-cookie"
verifier "une réponse qui pose un cookie n'est pas gardée" '[ "$(cache)" = MISS ]'

# --- En-têtes de sécurité conservés sur une réponse du cache --------------------------------------------------------------
lire "/faq"; lire "/faq"
verifier "réponse du cache : en-têtes de sécurité et CSP présents" \
  '[ "$(cache)" = HIT ] && printf "%s\n" "$entetes" | grep -qi "^X-Frame-Options: SAMEORIGIN" && printf "%s\n" "$entetes" | grep -qi "^Permissions-Policy: camera=()" && printf "%s\n" "$entetes" | grep -qi "^Content-Security-Policy-Report-Only:" && printf "%s\n" "$entetes" | grep -qi "^X-Content-Type-Options: nosniff"'

# --- Interrupteur ------------------------------------------------------------------------------------------------------------
demarrer "nginx-verif-cache-coupe-$suffixe" 0
lire "/"; premier="$corps"; lire "/"
verifier "NGINX_MICRO_CACHE_ACTIF=0 : aucune page n'est gardée" '[ "$(cache)" = BYPASS ] && [ "$corps" != "$premier" ]'

[ "$echecs" = 0 ] && echo "Micro-cache conforme." || { echo "Micro-cache NON conforme."; exit 1; }
