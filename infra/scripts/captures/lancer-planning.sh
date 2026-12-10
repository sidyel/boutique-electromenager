#!/bin/sh
# Contrôle visuel du planning des techniciens contre la pile de démonstration : lit les identifiants dans .env (sans les
# afficher), crée trois commandes avec installation, deux techniciens d'essai (sans accès), puis déroule le parcours.
set -e
racine="$(cd "$(dirname "$0")/../../.." && pwd)"
lire() { grep -m1 "^$1=" "$racine/.env" | cut -d= -f2- | tr -d '\r"'; }
export ADMIN_MOT_DE_PASSE="$(lire DEMO_ADMIN_MOT_DE_PASSE)" ADMIN_TOTP_SECRET="$(lire DEMO_ADMIN_TOTP_SECRET)" ADMIN_EMAIL="$(lire DEMO_ADMIN_EMAIL)"
base="$(lire POSTGRES_USER)"
sql() { docker exec electromenager-postgres-1 psql -q -t -A -U "$base" -d electromenager -c "$1"; }
cd "$(dirname "$0")"

# Les essais précédents ne restent ni proposés ni au planning
ranger() {
  sql "update commande set statut = 'ANNULEE' where email_client like 'client-e2d-%@exemple.sn'" >/dev/null
  sql "update rendez_vous r set statut = 'ANNULE', technicien_id = null from commande c where c.id = r.commande_id and c.email_client like 'client-e2d-%@exemple.sn'" >/dev/null
  sql "update utilisateur set actif = false where role = 'TECHNICIEN'" >/dev/null
}
# Les techniciens actifs avant les essais (dont celui de démonstration) le redeviennent à la fin, même après un échec
actifs="$(sql "select coalesce(string_agg(id::text, ','), '0') from utilisateur
    where role = 'TECHNICIEN' and actif and email not like 'planning-%@exemple.sn'")"
rattachee=""
terminer() {
  ranger
  sql "update utilisateur set actif = true where id in ($actifs)" >/dev/null
  # la commande prêtée au client de démonstration redevient une commande invitée
  [ -z "$rattachee" ] || sql "update commande set utilisateur_id = null where numero = '$rattachee'" >/dev/null
}
trap terminer EXIT
ranger
sql "delete from utilisateur where email like 'planning-%@exemple.sn' and not exists (select 1 from rendez_vous r where r.technicien_id = utilisateur.id)" >/dev/null 2>&1 || true
for prenom in Moussa Awa; do
  sql "insert into utilisateur (email, mot_de_passe_hash, prenom, nom, role, actif, email_verifie)
       select lower('planning-$(date +%s)-$prenom@exemple.sn'), mot_de_passe_hash, '$prenom', 'Planning', 'TECHNICIEN', true, true
         from utilisateur where role = 'SUPER_ADMIN' limit 1" >/dev/null
done
sql "update variante_produit set stock = 20 where sku = 'SAM-WF-15CV'" >/dev/null

ETAPE=commandes node parcours-planning.mjs
export DEMAIN="$(sql "select (now() at time zone 'Africa/Dakar')::date + 1")"
numeros="$(node -e "console.log(require('./sorties-e2d/commandes.json').map(n => \"'\" + n + \"'\").join(','))")"
# Confirmées, toutes demain : les deux premières le matin, la troisième le matin aussi (surcharge à deux techniciens)
sql "update commande set statut = 'CONFIRMEE', expire_le = null where numero in ($numeros)" >/dev/null
sql "update rendez_vous r set date_rdv = '$DEMAIN', creneau = 'MATIN', duree_creneaux = 1 from commande c where c.id = r.commande_id and c.numero in ($numeros)" >/dev/null
export NUMERO_COMPLEMENTAIRE="$(sql "select c.numero from facture f join commande c on c.id = f.commande_id
    where f.complementaire and c.statut = 'LIVREE' and c.email_client is not null
      and not exists (select 1 from avoir a where a.facture_id = f.id) order by f.id desc limit 1")"
export CLIENT_EMAIL="$(lire DEMO_CLIENT_EMAIL)" CLIENT_MOT_DE_PASSE="$(lire DEMO_CLIENT_MOT_DE_PASSE)"
if [ -n "$NUMERO_COMPLEMENTAIRE" ] && [ -n "$CLIENT_MOT_DE_PASSE" ]; then
  rattachee="$(sql "update commande set utilisateur_id = (select id from utilisateur where email = '$CLIENT_EMAIL')
      where numero = '$NUMERO_COMPLEMENTAIRE' and utilisateur_id is null returning numero")"
fi
ETAPE=parcours node parcours-planning.mjs
