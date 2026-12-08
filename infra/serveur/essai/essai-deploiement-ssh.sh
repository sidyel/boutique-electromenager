#!/usr/bin/env bash
# La clé SSH de déploiement ne permet qu'une chose. Essai contre un vrai serveur SSH dans un conteneur Ubuntu 24.04
# préparé par preparer-serveur.sh (SANS_SYSTEME=1) ; boutique.sh est remplacé par un témoin.
set -uo pipefail
export MSYS_NO_PATHCONV=1

ICI="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
INFRA="$(cd "$ICI/../.." && pwd)"
if command -v cygpath >/dev/null 2>&1; then INFRA="$(cygpath -m "$INFRA")"; fi
C=electromenager-essai-ubuntu
SHA=0123456789abcdef0123456789abcdef01234567

ECHECS=0
ok()    { echo "  ok    $1"; }
echec() { echo "  ÉCHEC $1"; ECHECS=$((ECHECS + 1)); }
contient() { if grep -q -- "$3" <<<"$2"; then ok "$1"; else echec "$1 (« $3 » absent) : $(head -c 300 <<<"$2")"; fi; }
absent() { if grep -q -- "$3" <<<"$2"; then echec "$1 (« $3 » présent)"; else ok "$1"; fi; }

docker rm -f $C >/dev/null 2>&1
trap 'docker rm -f $C >/dev/null 2>&1' EXIT
docker run -d --name $C -v "$INFRA:/depot/infra:ro" ubuntu:24.04 sleep 3600 >/dev/null || exit 1
dans() { docker exec -i $C bash -c "$1" 2>&1; }

echo "== Préparation d'Ubuntu avec la clé de déploiement (quelques minutes)"
dans 'export DEBIAN_FRONTEND=noninteractive; apt-get update -qq && apt-get install -y -qq openssh-client >/dev/null' >/dev/null || exit 1
dans 'ssh-keygen -q -t ed25519 -N "" -f /root/exploitant && ssh-keygen -q -t ed25519 -N "" -f /root/deploiement' >/dev/null
PREPARER='SANS_SYSTEME=1 bash /depot/infra/serveur/preparer-serveur.sh --utilisateur exploitant --cle "$(cat /root/exploitant.pub)" --cle-deploiement "$(cat /root/deploiement.pub)"'
SORTIE="$(dans "$PREPARER")" || { tail -20 <<<"$SORTIE"; exit 1; }
SORTIE="$(dans "$PREPARER")" && ok "préparation relançable sans erreur" || { echec "seconde préparation"; tail -5 <<<"$SORTIE"; }

# Témoin à la place de boutique.sh : qui l'appelle, avec quoi, et ce qui arrive sur l'entrée standard
dans 'mkdir -p /srv/boutique/depot/infra/serveur && printf "%s\n" "IFS= read -r j; echo APPELE \"\$@\" utilisateur=\$(id -un) entree=\$j" > /srv/boutique/depot/infra/serveur/boutique.sh'
dans 'mkdir -p /run/sshd && ssh-keygen -A >/dev/null && /usr/sbin/sshd' >/dev/null || exit 1
sleep 2
SSH='ssh -i /root/deploiement -o StrictHostKeyChecking=no -o BatchMode=yes -o LogLevel=ERROR deploiement@127.0.0.1'

echo "== Ce que la clé de déploiement permet"
contient "une demande valide arrive à boutique.sh, en root, avec le jeton sur l'entrée" \
  "$(dans "echo jeton123 | $SSH 'deployer preprod $SHA'")" "APPELE deployer preprod $SHA utilisateur=root entree=jeton123"

echo "== Ce qu'elle refuse"
for demande in "id" "deployer preprod abc" "deployer autre $SHA" "deployer prod $SHA --sans-preproduction" "deployer preprod $SHA; id" "retour-arriere prod" ""; do
  R="$(dans "echo x | $SSH '$demande'")"
  contient "refusé : « ${demande:-session interactive} »" "$R" "Refusé"
  absent "… sans rien exécuter" "$R" "APPELE\|uid="
done
R="$(dans "$SSH -W 127.0.0.1:22 </dev/null")"
absent "pas de redirection de port" "$R" "SSH-2.0"
R="$(dans "su deploiement -c 'sudo -n id'")"
absent "aucun autre sudo" "$R" "uid=0"
R="$(dans "su deploiement -c 'sudo -n /usr/local/sbin/boutique-deployer prod $SHA --sans-preproduction </dev/null'")"
absent "l'option réservée à l'exploitant reste inaccessible" "$R" "APPELE"
absent "ni groupe sudo ni groupe docker" "$(dans 'id -nG deploiement')" "sudo\|docker"
R="$(dans "su deploiement -c 'echo ssh-ed25519 autre >> /home/deploiement/.ssh/authorized_keys' && echo MODIFIE")"
absent "l'utilisateur ne peut pas modifier sa propre clé" "$R" "^MODIFIE"

[ "$ECHECS" -eq 0 ] || exit 1
