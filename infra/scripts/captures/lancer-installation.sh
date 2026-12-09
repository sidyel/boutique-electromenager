#!/bin/sh
# Lit les identifiants de démonstration dans .env (sans les afficher) puis lance parcours-installation.mjs
racine="$(cd "$(dirname "$0")/../../.." && pwd)"
lire() { grep -m1 "^$1=" "$racine/.env" | cut -d= -f2- | tr -d '\r"'; }
export ADMIN_MOT_DE_PASSE="$(lire DEMO_ADMIN_MOT_DE_PASSE)" ADMIN_TOTP_SECRET="$(lire DEMO_ADMIN_TOTP_SECRET)" ADMIN_EMAIL="$(lire DEMO_ADMIN_EMAIL)"
cd "$(dirname "$0")" && node parcours-installation.mjs
