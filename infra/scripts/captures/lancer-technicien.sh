#!/bin/sh
# Contrôle visuel de l'espace technicien contre la pile de démonstration : lit les identifiants dans .env (sans les
# afficher), crée deux commandes avec installation, les confirme et les place aujourd'hui, puis déroule le parcours.
set -e
racine="$(cd "$(dirname "$0")/../../.." && pwd)"
lire() { grep -m1 "^$1=" "$racine/.env" | cut -d= -f2- | tr -d '\r"'; }
export ADMIN_MOT_DE_PASSE="$(lire DEMO_ADMIN_MOT_DE_PASSE)" ADMIN_TOTP_SECRET="$(lire DEMO_ADMIN_TOTP_SECRET)" ADMIN_EMAIL="$(lire DEMO_ADMIN_EMAIL)"
export UTILISATEUR_BASE="$(lire POSTGRES_USER)"
sql() { docker exec electromenager-postgres-1 psql -q -t -A -U "$UTILISATEUR_BASE" -d electromenager -c "$1"; }
cd "$(dirname "$0")"

sql "update variante_produit set stock = 20 where sku = 'SAM-WF-15CV'" >/dev/null
# Les techniciens des essais précédents sont désactivés : un seul « Moussa Fall » reste proposé
sql "update utilisateur set actif = false where role = 'TECHNICIEN' and email like 'technicien-%@exemple.sn'" >/dev/null
ETAPE=commandes node parcours-technicien.mjs
a="$(node -e "console.log(require('./sorties-e2c/commandes.json')['360'])")"
b="$(node -e "console.log(require('./sorties-e2c/commandes.json')['1280'])")"
# Confirmées, rendez-vous aujourd'hui le matin pour les deux (la seconde affectation doit être refusée)
sql "update commande set statut = 'CONFIRMEE', expire_le = null where numero in ('$a', '$b')" >/dev/null
sql "update rendez_vous r set date_rdv = (now() at time zone 'Africa/Dakar')::date, creneau = 'MATIN', duree_creneaux = 1 from commande c where c.id = r.commande_id and c.numero in ('$a', '$b')" >/dev/null
# La seconde passe ensuite l'après-midi pour pouvoir être affectée
export SQL_APRES_MIDI='docker exec electromenager-postgres-1 psql -q -U "$UTILISATEUR_BASE" -d electromenager -c "update rendez_vous r set creneau = '"'"'APRES_MIDI'"'"' from commande c where c.id = r.commande_id and c.numero = '"'"'$NUMERO'"'"'"'
ETAPE=parcours node parcours-technicien.mjs
# Le numéro marchand fictif ne reste pas dans la base de démonstration
sql "update parametres_site set numero_marchand_wave = null, numero_marchand_orange_money = null" >/dev/null
# Le technicien d'essai ne reste pas proposé (celui de démonstration n'est pas concerné)
sql "update utilisateur set actif = false where role = 'TECHNICIEN' and email like 'technicien-%@exemple.sn'" >/dev/null
