#!/bin/sh
# Contrôle visuel des rendez-vous contre la pile de démonstration : lit les identifiants dans .env (sans les afficher),
# lance le parcours, puis active la tâche de rappel toutes les 20 secondes le temps de capturer l'e-mail de la veille.
set -e
racine="$(cd "$(dirname "$0")/../../.." && pwd)"
lire() { grep -m1 "^$1=" "$racine/.env" | cut -d= -f2- | tr -d '\r"'; }
export ADMIN_MOT_DE_PASSE="$(lire DEMO_ADMIN_MOT_DE_PASSE)" ADMIN_TOTP_SECRET="$(lire DEMO_ADMIN_TOTP_SECRET)" ADMIN_EMAIL="$(lire DEMO_ADMIN_EMAIL)"
export CLIENT_EMAIL="$(lire DEMO_CLIENT_EMAIL)" CLIENT_MOT_DE_PASSE="$(lire DEMO_CLIENT_MOT_DE_PASSE)"
utilisateur="$(lire POSTGRES_USER)"
sql() { docker exec electromenager-postgres-1 psql -q -t -A -U "$utilisateur" -d electromenager -c "$1"; }
pile() { DEMO=1 docker compose -f "$racine/infra/docker-compose.yml" -f "$racine/infra/docker-compose.dev.yml" "$@"; }
sql "update variante_produit set stock = 20 where sku = 'SAM-WF-15CV'" >/dev/null
# un essai interrompu laisse des articles au panier du client de démonstration
sql "delete from ligne_panier where panier_id in (select p.id from panier p join utilisateur u on u.id = p.utilisateur_id where u.email = '$CLIENT_EMAIL')" >/dev/null
cd "$(dirname "$0")"
node parcours-rendez-vous.mjs

# La veille : les deux rendez-vous choisis passent à demain, l'un sans adresse e-mail (liste « à appeler »)
avec="$(node -e "console.log(require('./sorties-e2b/commandes.json')['360'].choisie)")"
sans="$(node -e "console.log(require('./sorties-e2b/commandes.json')['1280'].choisie)")"
sql "update commande set email_client = null where numero = '$sans'" >/dev/null
sql "update rendez_vous r set date_rdv = (now() at time zone 'Africa/Dakar')::date + 1, rappel_envoye_le = null from commande c where c.id = r.commande_id and c.numero in ('$avec', '$sans')" >/dev/null
surcharge="$(mktemp)"
printf 'services:\n  backend:\n    environment:\n      BOUTIQUE_PLANIFICATION_RAPPELS_RENDEZ_VOUS_CRON: "*/20 * * * * *"\n' > "$surcharge"
pile -f "$surcharge" up -d --wait backend >/dev/null 2>&1
ETAPE=rappel node parcours-rendez-vous.mjs || code=$?
pile up -d --wait backend >/dev/null 2>&1
rm -f "$surcharge"
exit "${code:-0}"
