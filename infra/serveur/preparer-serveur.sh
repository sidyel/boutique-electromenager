#!/usr/bin/env bash
# Préparation d'un serveur Ubuntu 24.04 neuf (ADR 0012). À lancer UNE FOIS en root, relançable sans danger :
#
#   sudo bash preparer-serveur.sh --utilisateur exploitant --cle "ssh-ed25519 AAAA… vps-boutique" #        [--cle-deploiement "ssh-ed25519 AAAA… deploiement-github"]
#
# --cle-deploiement : utilisateur « deploiement » dont la clé ne permet QUE de déployer un commit.
#
# Fait : utilisateur non root avec sudo ; SSH par clé uniquement, root interdit ; pare-feu (22, 80, 443) ; fail2ban ;
# mises à jour de sécurité automatiques ; Docker (dépôt officiel) ; mémoire d'échange ; dossiers /srv/boutique ;
# renouvellement automatique des certificats.
#
# GARDEZ LA SESSION OUVERTE tant qu'une nouvelle connexion avec la clé n'a pas réussi dans une autre fenêtre.
#
# SANS_SYSTEME=1 : essai dans un conteneur (aucun service démarré, pas de pare-feu activé, pas de swap).
set -euo pipefail

UTILISATEUR=""; CLE=""; CLE_DEPLOIEMENT=""
while [ $# -gt 0 ]; do
  case "$1" in
    --utilisateur) UTILISATEUR="${2:-}"; shift 2 ;;
    --cle) CLE="${2:-}"; shift 2 ;;
    --cle-deploiement) CLE_DEPLOIEMENT="${2:-}"; shift 2 ;;
    *) echo "Option inconnue : $1" >&2; exit 2 ;;
  esac
done
erreur() { echo "ERREUR : $*" >&2; exit 1; }
etape() { echo; echo "== $*"; }
systeme() { [ "${SANS_SYSTEME:-}" = 1 ] && return 1; return 0; }

[ "$(id -u)" = 0 ] || erreur "à lancer en root (sudo)."
[[ "$UTILISATEUR" =~ ^[a-z][a-z0-9_-]{1,30}$ ]] && [ "$UTILISATEUR" != root ] || erreur "--utilisateur : nom simple, différent de root."
[ -n "$CLE" ] || erreur "--cle : la clé PUBLIQUE (contenu du fichier .pub)."
[ "$CLE_DEPLOIEMENT" != "$CLE" ] || erreur "la clé de déploiement doit être différente de la clé d'exploitation."
ICI="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
export DEBIAN_FRONTEND=noninteractive

etape "Paquets de base et mises à jour"
apt-get update -q
apt-get upgrade -y -q
apt-get install -y -q openssh-server sudo ufw fail2ban unattended-upgrades ca-certificates curl openssl git python3

# Contrôlée AVANT de toucher à SSH : une clé mal copiée enfermerait dehors
printf '%s\n' "$CLE" | ssh-keygen -l -f - >/dev/null 2>&1 || erreur "clé publique illisible : copiez la ligne entière du fichier .pub."
case "$CLE" in *"PRIVATE KEY"*) erreur "c'est la clé PRIVÉE : elle ne doit jamais quitter votre ordinateur." ;; esac

etape "Utilisateur $UTILISATEUR"
id "$UTILISATEUR" >/dev/null 2>&1 || adduser --disabled-password --gecos "" "$UTILISATEUR"
usermod -aG sudo "$UTILISATEUR"
dossier="/home/$UTILISATEUR/.ssh"
install -d -m 700 -o "$UTILISATEUR" -g "$UTILISATEUR" "$dossier"
touch "$dossier/authorized_keys"
grep -qxF "$CLE" "$dossier/authorized_keys" || printf '%s\n' "$CLE" >> "$dossier/authorized_keys"
chown "$UTILISATEUR:$UTILISATEUR" "$dossier/authorized_keys"; chmod 600 "$dossier/authorized_keys"
if [ "$(passwd -S "$UTILISATEUR" | cut -d' ' -f2)" != P ]; then
  if [ -t 0 ]; then echo "Choisissez le mot de passe demandé par sudo (il ne sert pas à la connexion SSH) :"; passwd "$UTILISATEUR"
  else echo "ATTENTION : définir le mot de passe sudo avec « passwd $UTILISATEUR » avant de vous déconnecter."; fi
fi

if [ -n "$CLE_DEPLOIEMENT" ]; then
  etape "Utilisateur deploiement (clé limitée à une commande)"
  printf '%s
' "$CLE_DEPLOIEMENT" | ssh-keygen -l -f - >/dev/null 2>&1 || erreur "clé de déploiement illisible."
  case "$CLE_DEPLOIEMENT" in ssh-*|ecdsa-*) ;; *) erreur "clé de déploiement : sans option devant le type." ;; esac
  # Ni sudo général ni groupe docker (qui vaudrait root)
  id deploiement >/dev/null 2>&1 || adduser --disabled-password --gecos "" deploiement
  # « * » : aucun mot de passe utilisable, sans verrouiller le compte (sshd refuserait la clé)
  usermod -p '*' deploiement
  install -m 755 "$ICI/ssh/boutique-ssh" "$ICI/ssh/boutique-deployer" /usr/local/sbin/
  # Dossier et fichier à root : l'utilisateur ne peut pas retirer la restriction de sa propre clé
  install -d -m 755 -o root -g root /home/deploiement/.ssh
  printf 'restrict,command="/usr/local/sbin/boutique-ssh" %s
' "$CLE_DEPLOIEMENT" > /home/deploiement/.ssh/authorized_keys
  chmod 644 /home/deploiement/.ssh/authorized_keys
  printf 'deploiement ALL=(root) NOPASSWD: /usr/local/sbin/boutique-deployer
' > /etc/sudoers.d/boutique-deploiement
  chmod 440 /etc/sudoers.d/boutique-deploiement
  visudo -cq -f /etc/sudoers.d/boutique-deploiement || { rm -f /etc/sudoers.d/boutique-deploiement; erreur "règle sudo refusée."; }
fi

etape "SSH : clé uniquement, root interdit"
# « 00- » : sshd retient la PREMIÈRE valeur lue ; les images des hébergeurs ajoutent souvent un fichier 50- plus permissif
cat > /etc/ssh/sshd_config.d/00-boutique.conf <<CONF
PermitRootLogin no
PasswordAuthentication no
KbdInteractiveAuthentication no
PubkeyAuthentication yes
AllowUsers $UTILISATEUR deploiement
X11Forwarding no
MaxAuthTries 4
CONF
mkdir -p /run/sshd
sshd -t || erreur "configuration SSH refusée : rien n'est rechargé."
systeme && { systemctl daemon-reload; systemctl restart ssh; }

etape "Pare-feu : 22, 80, 443"
ufw default deny incoming >/dev/null
ufw default allow outgoing >/dev/null
ufw allow 22/tcp >/dev/null
ufw allow 80/tcp >/dev/null
ufw allow 443/tcp >/dev/null
systeme && ufw --force enable

etape "fail2ban (SSH)"
cat > /etc/fail2ban/jail.d/boutique.local <<'CONF'
[DEFAULT]
bantime  = 1h
bantime.increment = true
findtime = 10m
maxretry = 5

[sshd]
enabled = true
backend = systemd
CONF
systeme && { systemctl enable --now fail2ban; systemctl restart fail2ban; }

etape "Mises à jour de sécurité automatiques"
cat > /etc/apt/apt.conf.d/20auto-upgrades <<'CONF'
APT::Periodic::Update-Package-Lists "1";
APT::Periodic::Unattended-Upgrade "1";
CONF
cat > /etc/apt/apt.conf.d/52boutique <<'CONF'
// Redémarrage nocturne seulement si une mise à jour l'exige (heure UTC, celle de Dakar)
Unattended-Upgrade::Automatic-Reboot "true";
Unattended-Upgrade::Automatic-Reboot-Time "04:20";
CONF

etape "Docker (dépôt officiel)"
if ! command -v docker >/dev/null 2>&1; then
  install -m 0755 -d /etc/apt/keyrings
  curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc
  chmod a+r /etc/apt/keyrings/docker.asc
  . /etc/os-release
  echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/ubuntu $VERSION_CODENAME stable" \
    > /etc/apt/sources.list.d/docker.list
  apt-get update -q
  paquets=(docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin)
  # Essai en conteneur : les paquets sont seulement résolus (Docker ne s'installe pas dans un conteneur)
  if systeme; then apt-get install -y -q "${paquets[@]}"; else apt-get install --simulate -q "${paquets[@]}" >/dev/null; fi
fi
systeme && systemctl enable --now docker

etape "Journaux conservés 30 jours (Docker vers journald)"
install -d -m 755 /etc/docker /etc/systemd/journald.conf.d
printf '[Journal]\nStorage=persistent\nMaxRetentionSec=30day\nSystemMaxUse=2G\n' > /etc/systemd/journald.conf.d/boutique.conf
# Un réglage de Docker déjà présent n'est pas écrasé
if [ ! -f /etc/docker/daemon.json ]; then
  printf '{ "log-driver": "journald" }\n' > /etc/docker/daemon.json
  if systeme; then systemctl restart docker; fi
fi
if systeme; then systemctl restart systemd-journald; fi

etape "Mémoire d'échange (2 Go)"
if systeme && ! swapon --show | grep -q .; then
  fallocate -l 2G /swapfile && chmod 600 /swapfile && mkswap /swapfile && swapon /swapfile
  grep -q '^/swapfile' /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
  echo 'vm.swappiness=10' > /etc/sysctl.d/60-boutique.conf && sysctl -q -p /etc/sysctl.d/60-boutique.conf
fi

etape "Dossiers"
# L'exploitant administre la configuration avec sudo : les secrets ne sont lisibles que par root
install -d -m 755 /srv/boutique

etape "Tâches planifiées (certificats, sauvegardes, surveillance, médias)"
install -m 644 "$ICI/systemd/boutique-certificats.service" "$ICI/systemd/boutique-certificats.timer" \
  "$ICI/systemd/boutique-sauvegarde.service" "$ICI/systemd/boutique-sauvegarde.timer" \
  "$ICI/systemd/boutique-surveillance.service" "$ICI/systemd/boutique-surveillance.timer" \
  "$ICI/systemd/boutique-medias.service" "$ICI/systemd/boutique-medias.timer" /etc/systemd/system/
systeme && { systemctl daemon-reload; systemctl enable --now boutique-certificats.timer boutique-sauvegarde.timer boutique-surveillance.timer boutique-medias.timer; }

echo
echo "Terminé. NE FERMEZ PAS cette session : dans une autre fenêtre, vérifiez « ssh $UTILISATEUR@<adresse> »."
