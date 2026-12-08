#!/usr/bin/env bash
# Répétition locale du serveur (ADR 0012) : préproduction et production (en préparation) côte à côte sur le domaine
# fictif boutique.test, frontal, certificats obtenus et renouvelés auprès de Pebble, puis contrôles.
# Ne touche à aucune autre pile Docker : projets « electromenager-essai-* », supprimés à la fin avec leurs volumes.
#
#   bash infra/serveur/essai/essai-serveur.sh            construit les images puis lance tout
#   SANS_CONSTRUCTION=1 bash …/essai-serveur.sh          réutilise les images boutique-*:essai
#   GARDER=1 bash …/essai-serveur.sh                     laisse la pile en place pour examen
set -uo pipefail

ICI="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SERVEUR="$(dirname "$ICI")"
DEPOT="$(cd "$SERVEUR/../.." && pwd)"
B="$SERVEUR/boutique.sh"
CURL_IMAGE=curlimages/curl:8.17.0

BOUTIQUE_RACINE="$(mktemp -d)"; export BOUTIQUE_RACINE
export PREFIXE_PROJET=electromenager-essai PORT_PREPROD=18082 PORT_PROD=18081
export IMAGE_BACKEND=electromenager-backend:essai IMAGE_FRONTEND=electromenager-frontend:essai
export COMPOSE_FRONTAL_SUPPLEMENT="$ICI/docker-compose.essai-frontal.yml"
if command -v cygpath >/dev/null 2>&1; then DOSSIER_ESSAI="$(cygpath -m "$ICI")"; else DOSSIER_ESSAI="$ICI"; fi
export DOSSIER_ESSAI
export AMONT_PREPROD=electromenager-essai-preprod-nginx-1:80 AMONT_PROD=electromenager-essai-prod-nginx-1:80
RESEAU=electromenager-essai-frontal_essai

ECHECS=0
ok()    { echo "  ok    $1"; }
echec() { echo "  ÉCHEC $1"; ECHECS=$((ECHECS + 1)); }
verifier() { # $1 = libellé, le reste = commande
  local libelle="$1"; shift
  if "$@" >/dev/null 2>&1; then ok "$libelle"; else echec "$libelle"; fi
}
egal() { if [ "$2" = "$3" ]; then ok "$1"; else echec "$1 (attendu « $3 », obtenu « $2 »)"; fi; }
contient() { if grep -qi -- "$3" <<<"$2"; then ok "$1"; else echec "$1 (« $3 » absent)"; fi; }
absent() { if grep -qi -- "$3" <<<"$2"; then echec "$1 (« $3 » présent)"; else ok "$1"; fi; }

# Client HTTP placé sur le même réseau que le frontal ; son dossier conserve les cookies d'un appel à l'autre
client() { MSYS_NO_PATHCONV=1 docker exec electromenager-essai-client curl -sk --max-time 60 "$@"; }
code() { client -o /dev/null -w '%{http_code}' "$@"; }
entetes() { client -D - -o /dev/null "$@" | tr -d '\r'; }

nettoyer() {
  [ "${GARDER:-}" = 1 ] && { echo "Pile conservée (BOUTIQUE_RACINE=$BOUTIQUE_RACINE)."; return; }
  docker rm -f electromenager-essai-client electromenager-essai-mailpit electromenager-essai-alertes >/dev/null 2>&1
  [ -z "${RECEPTEUR:-}" ] || kill "$RECEPTEUR" >/dev/null 2>&1
  bash "$DEPOT/infra/sauvegarde/essai/hebergeur-essai.sh" arreter electromenager-essai-hebergeur-serveur
  docker network rm electromenager-essai-hebergeur-serveur >/dev/null 2>&1
  bash "$B" frontal down -v --remove-orphans >/dev/null 2>&1
  bash "$B" preprod down -v --remove-orphans >/dev/null 2>&1
  bash "$B" prod down -v --remove-orphans >/dev/null 2>&1
  docker images --format '{{.Repository}}:{{.Tag}}' | grep '^electromenager-essai-registre/' | xargs -r docker rmi >/dev/null 2>&1
  rm -rf "$BOUTIQUE_RACINE"
}
trap nettoyer EXIT

if [ "${SANS_CONSTRUCTION:-}" != 1 ]; then
  echo "== Construction des images"
  docker build -q -t "$IMAGE_BACKEND" "$DEPOT/backend" || exit 1
  docker build -q -t "$IMAGE_FRONTEND" "$DEPOT/frontend" || exit 1
fi

echo "== Configuration et secrets"
SORTIE="$(bash "$B" initialiser)" || exit 1
sed -i 's/^DOMAINE=.*/DOMAINE=boutique.test/; s/^EMAIL_ACME=.*/EMAIL_ACME=essai@boutique.test/; s#^ACME_SERVEUR=.*#ACME_SERVEUR=https://pebble:14000/dir#' "$BOUTIQUE_RACINE/config/serveur.env"
MDP_PREPROD="$(sed -n 's/.*« preprod ».*mot de passe : \([^ ]*\).*/\1/p' <<<"$SORTIE")"
MDP_PROD="$(sed -n 's/.*« prod ».*mot de passe : \([^ ]*\).*/\1/p' <<<"$SORTIE")"
[ -n "$MDP_PREPROD" ] && [ -n "$MDP_PROD" ] || { echo "Mots de passe d'accès introuvables"; exit 1; }
# Aucun envoi vers un vrai serveur de messagerie pendant la répétition
sed -i 's/^SMTP_HOTE=.*/SMTP_HOTE=127.0.0.1/; s/^SMTP_PORT=.*/SMTP_PORT=2525/; s/^SMTP_STARTTLS=.*/SMTP_STARTTLS=false/' "$BOUTIQUE_RACINE"/config/preprod.env "$BOUTIQUE_RACINE"/config/prod.env
# La production envoie vers une boîte de test (Mailpit), pour essayer la commande « premier-admin »
sed -i 's/^SMTP_HOTE=.*/SMTP_HOTE=electromenager-essai-mailpit/; s/^SMTP_PORT=.*/SMTP_PORT=1025/; s/^SMTP_UTILISATEUR=.*/SMTP_UTILISATEUR=/; s/^SMTP_MOT_DE_PASSE=.*/SMTP_MOT_DE_PASSE=/' "$BOUTIQUE_RACINE/config/prod.env"
secrets_distincts() {
  local cle
  for cle in POSTGRES_PASSWORD REDIS_MOT_DE_PASSE JWT_SECRET ADMIN_CLE_CHIFFREMENT; do
    [ "$(sed -n "s/^$cle=//p" "$BOUTIQUE_RACINE/config/preprod.env")" != "$(sed -n "s/^$cle=//p" "$BOUTIQUE_RACINE/config/prod.env")" ] || return 1
  done
  ! grep -v '^#' "$BOUTIQUE_RACINE"/config/*.env | grep -q __ALEA
}
verifier "secrets générés et différents entre préproduction et production" secrets_distincts

echo "== Démarrage des deux environnements"
bash "$B" preprod up -d --wait --wait-timeout 600 || { bash "$B" preprod logs --tail 80 backend; exit 1; }
bash "$B" prod up -d --wait --wait-timeout 600 || { bash "$B" prod logs --tail 80 backend; exit 1; }
ok "préproduction (démonstration) et production en préparation démarrées"

echo "== Frontal et certificats (Pebble)"
bash "$B" frontal up -d pebble >/dev/null 2>&1 || exit 1
bash "$B" certificats preparer || exit 1
bash "$B" frontal appliquer || exit 1
sleep 3
bash "$B" certificats obtenir || exit 1
sleep 3 # le rechargement de nginx est asynchrone
MSYS_NO_PATHCONV=1 docker run -d --name electromenager-essai-client --network "$RESEAU" --entrypoint sleep "$CURL_IMAGE" 3600 >/dev/null || exit 1
sleep 2
emetteur() { client -v -o /dev/null "https://$1/" -w '' --stderr - | sed -n 's/^\* *issuer: //p'; }
contient "certificat de préproduction émis par Pebble" "$(emetteur preprod.boutique.test)" Pebble
contient "certificat du site émis par Pebble" "$(emetteur boutique.test)" Pebble
empreinte() { MSYS_NO_PATHCONV=1 bash "$B" frontal exec -T frontal sha256sum /etc/letsencrypt/live/site/fullchain.pem | cut -d' ' -f1; }
AVANT="$(empreinte)"
verifier "répétition du renouvellement (--dry-run)" bash "$B" certificats essayer
verifier "renouvellement forcé et rechargement de nginx" bash "$B" certificats renouveler --force-renewal
APRES="$(empreinte)"
if [ -n "$AVANT" ] && [ "$AVANT" != "$APRES" ]; then ok "le certificat a bien été remplacé"; else echec "certificat inchangé après renouvellement"; fi

echo "== Redirections et noms inconnus"
contient "HTTP redirigé vers HTTPS" "$(entetes http://boutique.test/categorie/x)" "location: https://boutique.test/categorie/x"
IP_FRONTAL="$(docker inspect -f "{{(index .NetworkSettings.Networks \"$RESEAU\").IPAddress}}" electromenager-essai-frontal-frontal-1)"
egal "nom inconnu refusé dès la négociation TLS" "$(code --resolve "inconnu.test:443:$IP_FRONTAL" https://inconnu.test/)" 000

echo "== Préproduction : accès protégé, jamais indexée"
P=https://preprod.boutique.test
egal "sans mot de passe : refus" "$(code $P/)" 401
egal "API sans mot de passe : refus" "$(code $P/api/produits)" 401
egal "mauvais mot de passe : refus" "$(code -u acces:faux $P/)" 401
absent "aucun cookie d'accès sur un refus" "$(entetes -u acces:faux $P/)" "set-cookie: acces_site"
R="$(entetes -u "acces:$MDP_PREPROD" -c /tmp/preprod.cookies $P/)"
contient "mot de passe accepté" "$R" "^HTTP/2 200"
contient "cookie d'accès posé (Secure, HttpOnly)" "$R" "set-cookie: acces_site=.*Secure; HttpOnly"
contient "HSTS" "$R" "strict-transport-security: max-age=31536000"
contient "X-Robots-Tag noindex" "$R" "x-robots-tag: noindex"
egal "le cookie suffit ensuite" "$(code -b /tmp/preprod.cookies $P/api/produits)" 200
R="$(client -D - -b /tmp/preprod.cookies -H 'Authorization: Bearer faux' $P/api/compte/profil | tr -d '\r')"
contient "avec le cookie, le jeton de l'application atteint le backend (qui le refuse)" "$R" "^HTTP/2 401"
absent "… sans que le frontal redemande le mot de passe" "$R" "www-authenticate: Basic"
egal "le mot de passe d'accès n'est pas transmis au backend" "$(code -u "acces:$MDP_PREPROD" $P/api/produits)" 200
egal "cookie inventé : refus" "$(code -b 'acces_site=0000' $P/)" 401
contient "robots.txt interdit tout" "$(client -b /tmp/preprod.cookies $P/robots.txt)" "Disallow: /"
egal "flux produits inactifs" "$(code -b /tmp/preprod.cookies $P/flux/google-merchant.xml)" 404
contient "pages en noindex" "$(client -b /tmp/preprod.cookies $P/)" 'content="noindex'
R="$(client -D - -o /dev/null -u inconnu:x -X POST --data 'data[hash]=faux' $P/api/paiements/paydunya/webhook | tr -d '\r')"
contient "notification de paiement jusqu'au backend sans mot de passe" "$R" "^HTTP/2 401"
absent "… sans demande de mot de passe" "$R" "www-authenticate: Basic"
absent "… et sans jamais poser le cookie d'accès" "$R" "set-cookie: acces_site"

echo "== Production en préparation : ni ouverte au public ni indexable"
S=https://boutique.test
for chemin in / /robots.txt /sitemap.xml /api/produits /api/parametres /flux/meta-catalogue.xml /admin /categorie/pc-portables; do
  egal "fermé sans mot de passe : $chemin" "$(code "$S$chemin")" 401
done
egal "aucune exception pour la notification de paiement" "$(code -X POST --data 'data[hash]=faux' $S/api/paiements/paydunya/webhook)" 401
egal "le cookie de préproduction n'ouvre pas la production" "$(code -b /tmp/preprod.cookies $S/)" 401
R="$(entetes -u "acces:$MDP_PROD" -c /tmp/prod.cookies $S/)"
contient "ouverte avec son propre mot de passe" "$R" "^HTTP/2 200"
contient "X-Robots-Tag noindex" "$R" "x-robots-tag: noindex"
contient "robots.txt interdit tout" "$(client -b /tmp/prod.cookies $S/robots.txt)" "Disallow: /"
contient "pages en noindex" "$(client -b /tmp/prod.cookies $S/)" 'content="noindex'
egal "flux produits inactifs" "$(code -b /tmp/prod.cookies $S/flux/google-merchant.xml)" 404
contient "www redirigé vers le domaine" "$(entetes https://www.boutique.test/x)" "location: https://boutique.test/x"

echo "== Isolation et journaux"
ports_publies() { docker ps --filter "label=com.docker.compose.project=electromenager-essai-$1" --format '{{.Ports}}' | grep -o '[0-9.]*:[0-9]*->' | sort -u; }
egal "préproduction : seul nginx est publié, sur la machine seulement" "$(ports_publies preprod)" "127.0.0.1:18082->"
egal "production : idem" "$(ports_publies prod)" "127.0.0.1:18081->"
if docker exec electromenager-essai-preprod-backend-1 getent hosts electromenager-essai-prod-postgres-1 >/dev/null 2>&1; then
  echec "la préproduction voit la base de production"; else ok "la préproduction ne voit pas la base de production"; fi
IP_CLIENT="$(docker inspect -f "{{(index .NetworkSettings.Networks \"$RESEAU\").IPAddress}}" electromenager-essai-client)"
client -o /dev/null -b /tmp/preprod.cookies -H 'X-Forwarded-For: 203.0.113.9' "$P/api/produits?trace=ip"
JOURNAL="$(docker logs electromenager-essai-preprod-nginx-1 2>&1 | grep 'trace=ip' | tail -1)"
contient "adresse réelle du visiteur dans le journal de l'environnement" "$JOURNAL" "^$IP_CLIENT "
absent "adresse annoncée par le client ignorée" "$JOURNAL" "203.0.113.9"
absent "aucun jeton d'accès dans le journal du frontal" "$(docker logs electromenager-essai-frontal-frontal-1 2>&1)" "acces_site"
CONF_SSR="$(docker inspect -f '{{range .Config.Env}}{{println .}}{{end}}' electromenager-essai-prod-frontend-1)"
absent "le serveur SSR ne reçoit aucun secret" "$CONF_SSR" "JWT_SECRET\|POSTGRES\|REDIS\|ADMIN_CLE"
MEDIAS="$(docker inspect -f '{{range .Config.Env}}{{println .}}{{end}}' electromenager-essai-preprod-backend-1)"
contient "dossier Cloudinary propre à la préproduction" "$MEDIAS" "^BOUTIQUE_MEDIAS_DOSSIERRACINE=preprod/electromenager$"

echo "== Images de démonstration"
verifier "image du frontend sans fichier de démonstration" bash "$DEPOT/infra/scripts/verifier_image_sans_demo.sh" "$IMAGE_FRONTEND"
egal "préproduction : images de démonstration servies" "$(code -b /tmp/preprod.cookies $P/demo/images/accessoire.webp)" 200
egal "production : aucune image de démonstration" "$(code -b /tmp/prod.cookies $S/demo/images/accessoire.webp)" 404

echo "== En-têtes et rapports de la CSP"
R="$(entetes -b /tmp/preprod.cookies $P/)"
contient "CSP en observation" "$R" "content-security-policy-report-only: default-src 'self'"
contient "caméra interdite hors de l'administration" "$R" "permissions-policy: camera=()"
contient "caméra permise dans /admin" "$(entetes -b /tmp/preprod.cookies $P/admin)" "permissions-policy: camera=(self)"
egal "rapport de violation reçu" "$(code -b /tmp/preprod.cookies -X POST -H 'Content-Type: application/csp-report' --data '{"csp-report":{"document-uri":"https://preprod.boutique.test/produit/x","violated-directive":"script-src","blocked-uri":"https://essai.exemple.com/a.js"}}' $P/api/rapports-csp)" 204
contient "résumé consultable par la commande « csp »" "$(bash "$B" csp preprod 2>&1)" "https://essai.exemple.com"

echo "== Commandes d'exploitation"
MSYS_NO_PATHCONV=1 docker run -d --name electromenager-essai-mailpit --network electromenager-essai-prod_default axllent/mailpit:v1.34 >/dev/null || exit 1
sleep 3
admin() { printf '%s\n' "$1" "$1" Awa Diop | bash "$B" premier-admin prod 2>&1; }
R="$(admin exploitant@boutique.test)"; CODE=$?
egal "premier administrateur créé" "$CODE" 0
contient "invitation envoyée, adresse masquée" "$R" "envoyé à e\*\*\*@boutique.test"
absent "aucun lien ni jeton dans le terminal" "$R" "jeton=\|/admin/invitation"
R="$(admin second@boutique.test)"; CODE=$?
egal "second appel refusé (code de sortie)" "$CODE" 1
contient "second appel refusé (message)" "$R" "existe déjà"
R="$(printf '%s\n' a@boutique.test b@boutique.test | bash "$B" premier-admin prod 2>&1)"
contient "adresses différentes : rien n'est fait" "$R" "rien n'a été fait"
R="$(bash "$B" medias prod 2>&1)"; CODE=$?
egal "nettoyage sans clé Cloudinary : refus propre" "$CODE" 1
contient "… avec un message explicite" "$R" "CLOUDINARY_URL"
absent "aucun jeton dans les journaux de la production" "$(docker logs electromenager-essai-prod-backend-1 2>&1)" "jeton=[A-Za-z0-9_-]\{20\}"

echo "== Déploiement, sauvegarde et retour arrière (9c)"
# Dépôt d'essai : le commit courant (v1), un deuxième (v2), un troisième dont l'image est cassée (v3), et un hors de main
ORIGINE="$BOUTIQUE_RACINE/origine"
git clone -q "$DEPOT" "$ORIGINE" || exit 1
git -C "$ORIGINE" checkout -q -B main
commit_vide() { git -C "$ORIGINE" -c user.name=essai -c user.email=essai@boutique.test commit -q --allow-empty -m "$1" && git -C "$ORIGINE" rev-parse HEAD; }
V1="$(git -C "$ORIGINE" rev-parse HEAD)"; V2="$(commit_vide v2)"; V3="$(commit_vide v3)"
git -C "$ORIGINE" checkout -q -b autre; V4="$(commit_vide hors-main)"; git -C "$ORIGINE" checkout -q main
if command -v cygpath >/dev/null 2>&1; then ORIGINE="$(cygpath -m "$ORIGINE")"; fi
sed -i "s#^DEPOT_URL=.*#DEPOT_URL=$ORIGINE#; s#^REGISTRE=.*#REGISTRE=electromenager-essai-registre#" "$BOUTIQUE_RACINE/config/serveur.env"
for v in "$V1" "$V2" "$V4"; do
  docker tag "$IMAGE_BACKEND" "electromenager-essai-registre/backend:$v"; docker tag "$IMAGE_FRONTEND" "electromenager-essai-registre/frontend:$v"
done
MSYS_NO_PATHCONV=1 docker tag "$CURL_IMAGE" "electromenager-essai-registre/backend:$V3"; docker tag "$IMAGE_FRONTEND" "electromenager-essai-registre/frontend:$V3"
export DELAI_DEMARRAGE=180
D() { bash "$B" "$@" </dev/null 2>&1; }
en_service() { docker inspect -f '{{.Config.Image}}' "electromenager-essai-$1-backend-1" 2>/dev/null; }
# Sous Windows, Docker écrit les chemins avec des barres inversées
montages() { docker inspect -f '{{range .Mounts}}{{.Source}} {{end}}' "electromenager-essai-$1-nginx-1" 2>/dev/null | tr '\\' '/'; }
nombre_sauvegardes() { find "$BOUTIQUE_RACINE/sauvegardes/$1" -name '*.dump' -size +1k 2>/dev/null | wc -l | tr -d ' '; }

R="$(D deployer preprod "$V1")"; CODE=$?
egal "déploiement de la v1 en préproduction" "$CODE" 0 || true
[ "$CODE" -eq 0 ] || tail -40 <<<"$R"
egal "le backend en service est l'image de la v1" "$(en_service preprod)" "electromenager-essai-registre/backend:$V1"
contient "nginx lit la configuration du dossier de la version" "$(montages preprod)" "versions/$V1/infra/nginx"
egal "le site répond après la bascule" "$(code -b /tmp/preprod.cookies $P/)" 200
egal "images de démonstration toujours montées" "$(code -b /tmp/preprod.cookies $P/demo/images/accessoire.webp)" 200
egal "base sauvegardée avant la bascule" "$(nombre_sauvegardes preprod)" 1

R="$(D deployer preprod "$V3")"; CODE=$?
egal "version cassée : le déploiement échoue" "$CODE" 1
contient "… et revient en arrière" "$R" "sert de nouveau la version $V1"
egal "… la v1 est de nouveau en service" "$(en_service preprod)" "electromenager-essai-registre/backend:$V1"
egal "… et le site répond" "$(code -b /tmp/preprod.cookies $P/)" 200
egal "… la base a été sauvegardée avant la tentative" "$(nombre_sauvegardes preprod)" 2

R="$(D deployer prod "$V2")"
contient "production : refus d'images jamais passées par la préproduction" "$R" "préproduction"
R="$(D deployer preprod "$V4")"
contient "refus d'un commit hors de main" "$R" "pas sur la branche main\|inconnu"
R="$(D deployer preprod abc)"
contient "refus d'une version mal formée" "$R" "40 caractères"
R="$(D deployer prod "$V1")"; CODE=$?
egal "promotion de la v1 en production" "$CODE" 0
[ "$CODE" -eq 0 ] || tail -40 <<<"$R"
egal "la production sert les images de la préproduction" "$(en_service prod)" "electromenager-essai-registre/backend:$V1"
egal "production toujours fermée sans mot de passe" "$(code $S/)" 401

R="$(printf 'jetonSecretDEssai123\n' | bash "$B" deployer preprod "$V2" 2>&1)"; CODE=$?
egal "déploiement de la v2 avec un jeton sur l'entrée" "$CODE" 0
absent "aucun jeton écrit sur le serveur" "$(grep -rl jetonSecretDEssai123 "$BOUTIQUE_RACINE" 2>/dev/null; echo "$R")" "jetonSecretDEssai123"
contient "la production garde ses propres fichiers" "$(montages prod)" "versions/$V1/infra/nginx"
R="$(D retour-arriere preprod)"; CODE=$?
egal "retour arrière à la demande" "$CODE" 0
egal "… la v1 est de nouveau en service" "$(en_service preprod)" "electromenager-essai-registre/backend:$V1"
egal "… et le site répond" "$(code -b /tmp/preprod.cookies $P/)" 200
R="$(D preprod up -d --wait)"
egal "une commande ordinaire garde la version déployée" "$(en_service preprod)" "electromenager-essai-registre/backend:$V1"
contient "versions consultables" "$(D versions)" "preprod : en service $V1 ; précédente $V2"

echo "== Sauvegardes chiffrées et distantes (9d)"
HEBERGEUR="$DEPOT/infra/sauvegarde/essai/hebergeur-essai.sh"
POSTE="$DEPOT/infra/sauvegarde/restauration.sh"
CONFIGS="$BOUTIQUE_RACINE/hebergeur"
bash "$HEBERGEUR" demarrer electromenager-essai-hebergeur-serveur electromenager-essai-hebergeur-serveur "$CONFIGS" >/dev/null || exit 1
CLE_PUBLIQUE="$(bash "$POSTE" nouvelle-cle "$CONFIGS/poste.cle-age" | grep '^age1')"
cp "$CONFIGS/serveur.env" "$BOUTIQUE_RACINE/config/sauvegarde.env"
echo "SAUVEGARDE_CLES_PUBLIQUES=$CLE_PUBLIQUE" >> "$BOUTIQUE_RACINE/config/sauvegarde.env"
echo "SAUVEGARDE_CLE_PRIVEE=$CONFIGS/poste.cle-age" >> "$CONFIGS/poste.env"
export SAUVEGARDE_CONFIG="$CONFIGS/poste.env"

R="$(D sauvegarde-distante prod)"; CODE=$?
egal "sauvegarde distante de la production" "$CODE" 0
[ "$CODE" -eq 0 ] || tail -20 <<<"$R"
LISTE="$(bash "$POSTE" lister prod 2>&1)"
for rythme in 6h hebdo mensuel; do contient "rangée sous « $rythme », base et configuration" "$LISTE" "$rythme/.*configuration.tar.age"; done
verifier "date de la dernière sauvegarde notée sur le serveur" test -s "$BOUTIQUE_RACINE/etat/sauvegarde-prod.dernier"
D sauvegarde-distante prod >/dev/null
egal "au deuxième passage, une seule copie hebdomadaire" "$(bash "$POSTE" lister prod | grep -c ';hebdo/.*base')" 1
R="$(bash "$POSTE" tester prod 2>&1)"; CODE=$?
egal "test de restauration depuis le poste (clé privée absente du serveur)" "$CODE" 0
contient "… configuration du serveur comprise" "$R" "prod.env présent"
[ "$CODE" -eq 0 ] || tail -20 <<<"$R"
absent "la clé privée n'est pas dans la configuration du serveur" "$(cat "$BOUTIQUE_RACINE/config/sauvegarde.env")" "AGE-SECRET-KEY"

R="$(D deployer preprod "$V2")"; CODE=$?
egal "déploiement avec les sauvegardes distantes configurées" "$CODE" 0
contient "copie chiffrée envoyée avant la bascule" "$(bash "$POSTE" lister preprod)" "avant-deploiement/.*base.dump.age"

echo "== Restauration d'un environnement (9d)"
base() { printf '%s\n' "$1" | bash "$B" preprod exec -T postgres sh -c 'exec psql -At -U "$POSTGRES_USER" -d "$POSTGRES_DB"' | tr -d '\r'; }
R="$(D sauvegarder preprod)"
DUMP="$(sed -n 's/^Sauvegarde : //p' <<<"$R")"
base 'create table temoin_apres_sauvegarde (id int);' >/dev/null
temoin() { base "select count(*) from information_schema.tables where table_name = 'temoin_apres_sauvegarde';"; }
R="$(echo prod | bash "$B" restaurer preprod "$DUMP" 2>&1)"
contient "restauration refusée sans la bonne confirmation" "$R" "non confirmé"
echo "ceci n'est pas une sauvegarde" > "$BOUTIQUE_RACINE/faux.dump"
R="$(echo preprod | bash "$B" restaurer preprod "$BOUTIQUE_RACINE/faux.dump" 2>&1)"
contient "fichier illisible refusé" "$R" "pas une sauvegarde lisible"
egal "… la base n'a pas été touchée" "$(temoin)" 1
R="$(echo preprod | bash "$B" restaurer preprod "$DUMP" 2>&1)"; CODE=$?
egal "restauration confirmée" "$CODE" 0
[ "$CODE" -eq 0 ] || tail -30 <<<"$R"
egal "la base est revenue à l'état de la sauvegarde" "$(temoin)" 0
egal "l'ancienne base est gardée" "$(base "select count(*) from pg_database where datname = 'avant_restauration';")" 1
egal "le site répond après la restauration" "$(code -b /tmp/preprod.cookies $P/)" 200

# shellcheck source=essai-surveillance.sh
source "$ICI/essai-surveillance.sh"

echo "== Sortie du mode préparation : garde-fou rétabli"
sed -i 's/^PROD_PREPARATION=.*/PROD_PREPARATION=non/' "$BOUTIQUE_RACINE/config/serveur.env"
bash "$B" prod up -d --no-deps backend >/dev/null 2>&1
REFUS=""
for _ in $(seq 1 60); do
  docker logs electromenager-essai-prod-backend-1 2>&1 | grep -q "Pages légales non prêtes\|Mentions légales des factures manquantes" && { REFUS=oui; break; }
  sleep 3
done
egal "base sans mentions ni pages relues : le backend refuse de démarrer" "$REFUS" oui
bash "$B" frontal appliquer >/dev/null 2>&1; sleep 3
R="$(client -D - -o /dev/null -u inconnu:x $S/ | tr -d '\r')"
absent "site ouvert : plus de demande de mot de passe" "$R" "www-authenticate: Basic"
absent "site ouvert : aucun cookie d'accès distribué" "$R" "set-cookie: acces_site"
egal "la préproduction reste fermée" "$(code $P/)" 401

echo "== Clé SSH de déploiement (9c)"
bash "$ICI/essai-deploiement-ssh.sh" || ECHECS=$((ECHECS + 1))

echo
if [ "$ECHECS" -eq 0 ]; then echo "RÉSULTAT : tous les contrôles passent."; else echo "RÉSULTAT : $ECHECS échec(s)."; exit 1; fi
