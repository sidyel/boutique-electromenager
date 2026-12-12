#!/usr/bin/env bash
# Vérifie que la limitation du débit de nginx compte tout un préfixe IPv6 /64 comme un seul client, et chaque adresse
# IPv4 séparément. Lance nginx avec les vrais modèles (mode « derrière le frontal ») et une limite minuscule ; l'adresse
# du visiteur est donnée par X-Forwarded-For, que ce mode croit depuis une adresse privée. Sans backend, une requête
# acceptée finit en 502 et une requête limitée en 429.
#
# Usage : infra/scripts/verifier_limite_ipv6.sh        (Docker requis)
set -euo pipefail
export MSYS_NO_PATHCONV=1

racine="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
# Docker sous Windows attend un chemin « C:/… »
if command -v cygpath >/dev/null 2>&1; then racine="$(cygpath -m "$racine")"; fi
nginx="$racine/infra/nginx"
nom="nginx-verif-ipv6-$$"
reseau="reseau-verif-ipv6-$$"
nettoyer() {
  docker rm -f "$nom" >/dev/null 2>&1 || true
  docker network rm "$reseau" >/dev/null 2>&1 || true
}
trap nettoyer EXIT

docker network create "$reseau" >/dev/null
# 1 requête par minute, rafale de 1 : deux requêtes passent, la troisième du même client est refusée
docker run -d --name "$nom" --network "$reseau" \
  -v "$nginx/default.conf.template:/etc/nginx/templates/default.conf.template:ro" \
  -v "$nginx/commun/emplacements.conf.template:/etc/nginx/templates/commun/emplacements.conf.template:ro" \
  -v "$nginx/modes/derriere-frontal.conf.template:/etc/nginx/templates/mode/serveurs.conf.template:ro" \
  -e NGINX_DEBIT_API=1r/m -e NGINX_RAFALE_API=1 -e NGINX_DEBIT_RECHERCHE=1r/m -e NGINX_RAFALE_RECHERCHE=1 \
  -e NGINX_DEBIT_PAGES=1r/m -e NGINX_RAFALE_PAGES=1 -e NGINX_TAILLE_MAX_IMPORT=6m -e NGINX_CSP_ENTETE=Content-Security-Policy-Report-Only -e NGINX_MICRO_CACHE_ACTIF=1 -e NGINX_MICRO_CACHE_DUREE=5s \
  nginx:1.29-alpine >/dev/null
for _ in $(seq 1 30); do
  docker exec "$nom" sh -c 'wget -q -O /dev/null "http://$(hostname -i)/actuator/x" 2>&1 | grep -q . ; nginx -t -q' && break
  sleep 1
done
sleep 1

# Statut d'une requête faite par un visiteur d'adresse $1 sur le chemin $2
statut() {
  docker exec "$nom" sh -c "wget -S -q -T 15 -O /dev/null --header 'X-Forwarded-For: $1' \"http://\$(hostname -i)$2\" 2>&1" \
    | sed -n 's/^ *HTTP\/1\.1 \([0-9]\{3\}\).*/\1/p' | head -n 1 || true
}

echecs=0
attendre_statut() { # $1 = adresse, $2 = chemin, $3 = « refus » ou « accepte », $4 = libellé
  local obtenu; obtenu="$(statut "$1" "$2")"
  local bon=0
  if [ "$3" = refus ]; then [ "$obtenu" = 429 ] && bon=1; else [ -n "$obtenu" ] && [ "$obtenu" != 429 ] && bon=1; fi
  if [ "$bon" = 1 ]; then echo "ok    $4 ($obtenu)"; else echo "ÉCHEC $4 (statut « $obtenu »)"; echecs=1; fi
}

for zone in /api/produits /api/recherche /page; do
  attendre_statut 2001:db8:1:2::1 "$zone" accepte "$zone : première adresse du /64"
  attendre_statut 2001:db8:1:2:ffff:ffff:ffff:2 "$zone" accepte "$zone : deuxième adresse du même /64 (rafale)"
  attendre_statut 2001:db8:1:2:1:: "$zone" refus "$zone : troisième adresse du même /64"
  attendre_statut 2001:db8:1:3::1 "$zone" accepte "$zone : /64 voisin"
  attendre_statut 41.82.1.1 "$zone" accepte "$zone : adresse IPv4"
  attendre_statut 41.82.1.1 "$zone" accepte "$zone : même IPv4 (rafale)"
  attendre_statut 41.82.1.1 "$zone" refus "$zone : même IPv4 au-delà"
  attendre_statut 41.82.1.2 "$zone" accepte "$zone : IPv4 voisine"
done
# Préfixe contenant des groupes nuls, écrit différemment d'une adresse à l'autre
attendre_statut 2001:db8::1 /api/x accepte "préfixe à zéros : première forme"
attendre_statut 2001:db8:0:0:1:0:0:0 /api/x accepte "préfixe à zéros : deuxième forme (rafale)"
attendre_statut 2001:db8::ffff:2 /api/x refus "préfixe à zéros : troisième adresse"

[ "$echecs" = 0 ] || { echo "La limitation IPv6 de nginx n'est pas conforme." >&2; exit 1; }
echo "Limitation par /64 conforme."
