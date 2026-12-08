# Volet « surveillance » de la répétition (ADR 0014) : inclus par essai-serveur.sh, qui fournit les contrôles et la pile.
# Chaque panne est provoquée, puis l'e-mail d'alerte (et le retour à la normale) est lu dans une boîte de test.
echo "== Surveillance : pannes provoquées (9e)"
PYTHON=python3; "$PYTHON" -c '' >/dev/null 2>&1 || PYTHON=python
hote() { if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else printf '%s' "$1"; fi; }
OUTILS="$(hote "$ICI/outils-surveillance.py")"
T="$BOUTIQUE_RACINE/surveillance-essai"; mkdir -p "$T"
SIGNAUX="$T/signaux.txt"; : > "$SIGNAUX"; : > "$T/pannes-systemd.txt"
printf 'MemTotal: 1000 kB\nMemAvailable: 600 kB\n' > "$T/meminfo"

MSYS_NO_PATHCONV=1 docker run -d --name electromenager-essai-alertes -p 127.0.0.1:18025:8025 -p 127.0.0.1:11025:1025 axllent/mailpit:v1.34 >/dev/null || exit 1
BOITE=http://127.0.0.1:18025
"$PYTHON" "$OUTILS" recepteur 18026 "$(hote "$SIGNAUX")" & RECEPTEUR=$!
sleep 3
export SURVEILLANCE_SYSTEMCTL="'$(hote "$(command -v "$PYTHON")")' '$OUTILS' systemctl '$(hote "$T/pannes-systemd.txt")'"

CONF="$BOUTIQUE_RACINE/config/surveillance.env"
cat > "$CONF" <<CONFIGURATION
ALERTES_DESTINATAIRE=equipe@boutique.test
ALERTES_EXPEDITEUR=alertes@boutique.test
ALERTES_SMTP_HOTE=127.0.0.1
ALERTES_SMTP_PORT=11025
ALERTES_SMTP_STARTTLS=non
PING_SURVEILLANCE=http://127.0.0.1:18026/surveillance
PING_SAUVEGARDE=http://127.0.0.1:18026/sauvegarde
PING_CERTIFICATS=http://127.0.0.1:18026/certificats
PING_MEDIAS=http://127.0.0.1:18026/medias
MEMINFO=$(hote "$T/meminfo")
DISQUE_SURVEILLE=$(hote "$T")
SEUIL_DISQUE_POURCENT=100
CONFIGURATION
reglage() { sed -i "s|^$1=.*|$1=$2|" "$CONF"; }

S() { bash "$B" surveillance 2>&1; }
nombre() { "$PYTHON" "$OUTILS" messages "$BOITE" | tr -d '\r'; }
AVANT_MESSAGES=0
marquer() { AVANT_MESSAGES="$(nombre)"; }
nouveaux() { "$PYTHON" "$OUTILS" nouveaux "$BOITE" "$AVANT_MESSAGES" | tr -d '\r'; }
# Chaque scénario part d'une mémoire vide : le délai entre deux alertes identiques ne masque pas le suivant
oublier() { mkdir -p "$BOUTIQUE_RACINE/etat/surveillance"; echo '{}' > "$BOUTIQUE_RACINE/etat/surveillance/problemes.json"; marquer; }
sain_de_nouveau() { # $1 = environnement, $2 = service
  for _ in $(seq 1 60); do
    [ "$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "electromenager-essai-$1-$2-1" 2>/dev/null)" = healthy ] && return 0
    sleep 3
  done
  return 1
}
retour() { # $1 = libellé, $2 = texte attendu : deux passages sans le problème
  marquer; S >/dev/null; S >/dev/null
  local recu; recu="$(nouveaux)"
  contient "$1 : e-mail de retour à la normale" "$recu" "Retour à la normale"
  contient "$1 : … qui nomme le problème résolu" "$recu" "$2"
}

oublier; R="$(S)"; S >/dev/null
contient "pile en bonne santé : aucun problème en cours" "$R" "^0 problème(s) en cours"
[ "$(grep -c '^0 problème' <<<"$R")" = 1 ] || echo "$R"
contient "signal de vie envoyé à chaque passage" "$(cat "$SIGNAUX")" "^/surveillance |"

# --- Backend arrêté : conteneur, site injoignable, erreurs 5xx, sans aucun message de l'application
oublier
bash "$B" prod stop backend >/dev/null 2>&1
for _ in $(seq 1 25); do MSYS_NO_PATHCONV=1 docker exec electromenager-essai-prod-nginx-1 wget -q -O /dev/null --header "Host: boutique.test" http://127.0.0.1/api/categories >/dev/null 2>&1; done
S >/dev/null; R="$(nouveaux)"
contient "backend arrêté : alerte « conteneur arrêté »" "$R" "Conteneur arrêté : electromenager-essai-prod-backend-1"
contient "rafale d'erreurs 5xx : alerte" "$R" "Erreurs 5xx sur « prod »"
S >/dev/null; R="$(nouveaux)"
contient "site qui ne répond pas : alerte au deuxième passage" "$R" "Le site « prod » ne répond pas"
marquer; S >/dev/null; S >/dev/null
egal "même panne aux passages suivants : aucun nouvel e-mail" "$(nombre)" "$AVANT_MESSAGES"
bash "$B" prod start backend >/dev/null 2>&1; sain_de_nouveau prod backend || echec "le backend ne redémarre pas"
bash "$B" prod restart nginx >/dev/null 2>&1; sleep 5
retour "backend" "prod-backend-1"

# --- Redémarrages en boucle
oublier; S >/dev/null
for _ in 1 2 3; do MSYS_NO_PATHCONV=1 docker exec electromenager-essai-preprod-redis-cache-1 kill 1 >/dev/null 2>&1; sleep 8; done
S >/dev/null
contient "redémarrages répétés : alerte « en boucle »" "$(nouveaux)" "Redémarrages en boucle : electromenager-essai-preprod-redis-cache-1"

# --- Disque et mémoire (seuil abaissé et mémoire simulée : rien n'est réellement rempli)
oublier; reglage SEUIL_DISQUE_POURCENT 1; S >/dev/null
contient "disque plein au-delà du seuil : alerte" "$(nouveaux)" "Disque presque plein"
reglage SEUIL_DISQUE_POURCENT 100; retour "disque" "Disque presque plein"
oublier; printf 'MemTotal: 1000 kB\nMemAvailable: 30 kB\n' > "$T/meminfo"; S >/dev/null
# D'autres problèmes encore en cours (la boucle de redémarrages dure 30 minutes) peuvent être annoncés
absent "mémoire basse un seul instant : pas encore d'alerte" "$(nouveaux)" "Mémoire presque"
S >/dev/null; contient "mémoire basse deux passages : alerte" "$(nouveaux)" "Mémoire presque épuisée"
printf 'MemTotal: 1000 kB\nMemAvailable: 600 kB\n' > "$T/meminfo"; retour "mémoire" "Mémoire presque"

# --- Certificat proche de l'expiration (vrai certificat de 5 jours mis à la place de celui de la préproduction)
oublier
certbot_essai() { MSYS_NO_PATHCONV=1 bash "$B" frontal run --rm --no-deps -T --entrypoint sh certbot -c "$1"; }
MSYS_NO_PATHCONV=1 openssl req -x509 -newkey rsa:2048 -nodes -days 5 -subj "/CN=preprod.boutique.test" \
  -keyout "$(hote "$T/court.key")" -out "$(hote "$T/court.pem")" 2>/dev/null
certbot_essai 'cat /etc/letsencrypt/live/preprod/fullchain.pem > /etc/letsencrypt/sauve-preprod.pem' >/dev/null 2>&1
certbot_essai 'cat > /etc/letsencrypt/live/preprod/fullchain.pem' < "$T/court.pem" >/dev/null 2>&1
S >/dev/null
contient "certificat à 5 jours de l'échéance : alerte" "$(nouveaux)" "Certificat « preprod » proche de l'expiration"
certbot_essai 'cat /etc/letsencrypt/sauve-preprod.pem > /etc/letsencrypt/live/preprod/fullchain.pem' >/dev/null 2>&1
retour "certificat" "Certificat « preprod »"
: > "$SIGNAUX"; bash "$B" certificats renouveler >/dev/null 2>&1
contient "renouvellement : début et réussite signalés" "$(cat "$SIGNAUX")" "^/certificats |"

# --- Sauvegardes : retard, puis échec réel
oublier
cp "$BOUTIQUE_RACINE/etat/sauvegarde-prod.dernier" "$T/dernier"
echo "2020-01-01T00:00:00Z" > "$BOUTIQUE_RACINE/etat/sauvegarde-prod.dernier"; S >/dev/null
contient "sauvegarde trop ancienne : alerte" "$(nouveaux)" "Sauvegarde distante en retard"
cp "$T/dernier" "$BOUTIQUE_RACINE/etat/sauvegarde-prod.dernier"; retour "sauvegarde" "Sauvegarde distante"
cp "$BOUTIQUE_RACINE/config/sauvegarde.env" "$T/sauvegarde.env"
sed -i 's/^SAUVEGARDE_SECRET=.*/SAUVEGARDE_SECRET=faux-secret-de-repetition/' "$BOUTIQUE_RACINE/config/sauvegarde.env"
: > "$SIGNAUX"; bash "$B" sauvegarde-distante prod >/dev/null 2>&1
contient "envoi refusé par l'hébergeur : échec signalé" "$(cat "$SIGNAUX")" "^/sauvegarde/fail"
cp "$T/sauvegarde.env" "$BOUTIQUE_RACINE/config/sauvegarde.env"
: > "$SIGNAUX"; bash "$B" sauvegarde-distante prod >/dev/null 2>&1
contient "sauvegarde réussie : signalée" "$(cat "$SIGNAUX")" "^/sauvegarde |"
absent "… sans signal d'échec" "$(cat "$SIGNAUX")" "/sauvegarde/fail"

# --- Minuteries et tâches
oublier; echo "boutique-sauvegarde.timer boutique-certificats.service" > "$T/pannes-systemd.txt"; S >/dev/null; R="$(nouveaux)"
contient "minuterie arrêtée : alerte" "$R" "Minuterie arrêtée : boutique-sauvegarde.timer"
contient "tâche en échec : alerte" "$R" "Dernière exécution en échec : boutique-certificats"
egal "deux problèmes : un seul e-mail" "$(( $(nombre) - AVANT_MESSAGES ))" 1
: > "$T/pannes-systemd.txt"; retour "minuteries" "boutique-sauvegarde.timer"

# --- Alerte de l'application (Redis de limitation arrêté : le backend le signale dans son journal)
oublier; S >/dev/null; marquer
bash "$B" prod stop redis >/dev/null 2>&1
for _ in 1 2 3; do
  MSYS_NO_PATHCONV=1 docker exec electromenager-essai-prod-nginx-1 wget -q -O /dev/null --header "Host: boutique.test" \
    --header "Content-Type: application/json" --header "Origin: https://boutique.test" \
    --post-data '{"email":"inconnu@boutique.test","motDePasse":"faux"}' http://127.0.0.1/api/auth/connexion >/dev/null 2>&1
done
S >/dev/null
contient "alerte écrite par l'application : relayée" "$(nouveaux)" "ALERTE_REDIS_INDISPONIBLE"
bash "$B" prod start redis >/dev/null 2>&1; sain_de_nouveau prod redis || echec "redis ne redémarre pas"

# --- Docker injoignable
oublier
DOCKER_HOST=tcp://127.0.0.1:1 S >/dev/null; DOCKER_HOST=tcp://127.0.0.1:1 S >/dev/null
contient "Docker injoignable : alerte, pas de silence" "$(nouveaux)" "Contrôle « conteneurs » impossible"

# --- Déploiement en cours : pas de fausse alerte
oublier; bash "$B" preprod stop frontend >/dev/null 2>&1; mkdir -p "$BOUTIQUE_RACINE/etat/verrou"
R="$(S)"; absent "pendant un déploiement, un conteneur arrêté n'alerte pas" "$R" "preprod-frontend-1"
rmdir "$BOUTIQUE_RACINE/etat/verrou"
R="$(S)"; contient "… après le déploiement, il alerte" "$R" "preprod-frontend-1"
bash "$B" preprod start frontend >/dev/null 2>&1; sain_de_nouveau preprod frontend || true

# --- E-mails impossibles : Healthchecks prend le relais, et rien n'est perdu
oublier; reglage ALERTES_SMTP_PORT 1; reglage SEUIL_DISQUE_POURCENT 1; : > "$SIGNAUX"; S >/dev/null
contient "e-mail impossible : signal d'échec à Healthchecks" "$(cat "$SIGNAUX")" "^/surveillance/fail"
contient "… qui nomme le problème" "$(cat "$SIGNAUX")" "disque"
absent "… sans ligne de journal ni secret" "$(cat "$SIGNAUX")" "ALERTE_ADMIN\|PASSWORD\|@"
reglage ALERTES_SMTP_PORT 11025; S >/dev/null
contient "… l'alerte repart dès que l'envoi revient" "$(nouveaux)" "Disque presque plein"
reglage SEUIL_DISQUE_POURCENT 100

# --- Rapport mensuel des médias et e-mail d'essai
oublier; : > "$SIGNAUX"; bash "$B" surveillance medias >/dev/null 2>&1
contient "rapport mensuel des médias envoyé" "$(nouveaux)" "médias"
contient "… et signalé" "$(cat "$SIGNAUX")" "^/medias"
marquer; bash "$B" surveillance essai >/dev/null 2>&1
contient "e-mail d'essai" "$(nouveaux)" "Essai de la surveillance"

kill "$RECEPTEUR" >/dev/null 2>&1
unset SURVEILLANCE_SYSTEMCTL

