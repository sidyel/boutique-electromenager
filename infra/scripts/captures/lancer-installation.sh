#!/bin/sh
# Lit les identifiants de démonstration dans .env (sans les afficher) puis lance parcours-installation.mjs
racine="$(cd "$(dirname "$0")/../../.." && pwd)"
lire() { grep -m1 "^$1=" "$racine/.env" | cut -d= -f2- | tr -d '\r"'; }
export ADMIN_MOT_DE_PASSE="$(lire DEMO_ADMIN_MOT_DE_PASSE)" ADMIN_TOTP_SECRET="$(lire DEMO_ADMIN_TOTP_SECRET)" ADMIN_EMAIL="$(lire DEMO_ADMIN_EMAIL)"
# Les commandes de démonstration des essais précédents ont consommé le stock : on le remet pour le produit utilisé
utilisateur="$(lire POSTGRES_USER)"
docker exec electromenager-postgres-1 psql -q -U "$utilisateur" -d electromenager -c "update variante_produit set stock = 20 where sku in ('SAM-WF-15CV', 'MID-CAS-4V')" >/dev/null 2>&1 || echo "Stock non remis (pile Docker absente ?)"
cd "$(dirname "$0")" && node parcours-installation.mjs
