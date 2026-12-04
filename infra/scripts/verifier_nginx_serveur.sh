#!/usr/bin/env bash
# Vérifie la syntaxe du nginx frontal du serveur (ADR 0012), en mode préparation et ouvert, avec des certificats et des
# mots de passe jetables. La répétition complète (les deux environnements) est infra/serveur/essai/essai-serveur.sh.
set -euo pipefail
cd "$(dirname "$0")/../.."
D="$(mktemp -d)"; trap 'rm -rf "$D"' EXIT
chemin() { if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else printf '%s' "$1"; fi; }
mkdir -p "$D/tls/live/site" "$D/tls/live/preprod" "$D/secrets"
for n in site preprod; do
  MSYS_NO_PATHCONV=1 openssl req -x509 -newkey rsa:2048 -nodes -days 1 -subj "/CN=localhost" \
    -keyout "$(chemin "$D/tls/live/$n/privkey.pem")" -out "$(chemin "$D/tls/live/$n/fullchain.pem")" 2>/dev/null
done
printf 'acces:x\n' > "$D/secrets/preprod.htpasswd"; cp "$D/secrets/preprod.htpasswd" "$D/secrets/prod.htpasswd"
jeton="$(printf 'a%.0s' $(seq 1 64))"
for mode in Preparation off; do
  echo "Frontal, protection de la production : $mode"
  if [ "$mode" = off ]; then cookie=""; robots=""; else cookie="acces_site=$jeton; Path=/"; robots="noindex, nofollow"; fi
  MSYS_NO_PATHCONV=1 docker run --rm \
    -v "$(chemin "$PWD/infra/serveur/frontal/frontal.conf.template"):/etc/nginx/templates/default.conf.template:ro" \
    -v "$(chemin "$D/tls"):/etc/letsencrypt:ro" -v "$(chemin "$D/secrets"):/etc/nginx/secrets:ro" \
    -e DOMAINE=exemple.test -e AMONT_PREPROD=127.0.0.1:8082 -e AMONT_PROD=127.0.0.1:8081 \
    -e JETON_PREPROD="$jeton" -e JETON_PROD="$jeton" -e PROTECTION_PROD="$mode" -e COOKIE_PROD="$cookie" -e ROBOTS_PROD="$robots" \
    nginx:1.29-alpine nginx -t -q
done
echo "Configuration du frontal valide."
