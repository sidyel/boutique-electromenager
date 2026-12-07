#!/usr/bin/env bash
# Hébergeur de sauvegardes d'essai : MinIO avec verrou d'objets, une clé « serveur » (écrire et lister, ni lire ni
# supprimer) et une clé « poste » (lire et lister). Même répartition des droits que sur Backblaze (ADR 0013).
#
#   hebergeur-essai.sh demarrer <nom du conteneur> <réseau Docker, créé au besoin> <dossier des configurations>
#   hebergeur-essai.sh arreter <nom du conteneur>
set -euo pipefail
export MSYS_NO_PATHCONV=1
IMAGE=minio/minio:latest

if [ "${1:-}" = arreter ]; then docker rm -f -v "$2" >/dev/null 2>&1 || true; exit 0; fi
[ "${1:-}" = demarrer ] && [ $# -eq 4 ] || { sed -n '2,6p' "$0" >&2; exit 2; }
nom="$2" reseau="$3" dossier="$4"
alea() { openssl rand -hex 16 | tr -d '\r\n'; }
racine="$(alea)" serveur="$(alea)" poste="$(alea)"

docker network inspect "$reseau" >/dev/null 2>&1 || docker network create "$reseau" >/dev/null
docker run -d --name "$nom" --network "$reseau" -e MINIO_ROOT_USER=essai -e MINIO_ROOT_PASSWORD="$racine" "$IMAGE" server /data >/dev/null
dans() { docker exec -i "$nom" "$@"; }
for _ in $(seq 1 30); do dans mc alias set local http://127.0.0.1:9000 essai "$racine" >/dev/null 2>&1 && break; sleep 1; done
dans mc mb --with-lock local/sauvegardes >/dev/null
dans mc retention set --default compliance 14d local/sauvegardes >/dev/null
politique() { # $1 = nom, $2 = actions sur les objets
  printf '{"Version":"2012-10-17","Statement":[{"Effect":"Allow","Action":["s3:ListBucket","s3:GetBucketLocation"],"Resource":["arn:aws:s3:::sauvegardes"]},{"Effect":"Allow","Action":[%s],"Resource":["arn:aws:s3:::sauvegardes/*"]}]}' "$2" \
    | dans sh -c "cat > /tmp/$1.json"
  dans mc admin policy create local "$1" "/tmp/$1.json" >/dev/null
}
politique ecriture '"s3:PutObject","s3:AbortMultipartUpload","s3:ListMultipartUploadParts"'
politique lecture '"s3:GetObject"'
dans mc admin user add local serveur "$serveur" >/dev/null
dans mc admin user add local poste "$poste" >/dev/null
dans mc admin policy attach local ecriture --user serveur >/dev/null
dans mc admin policy attach local lecture --user poste >/dev/null

mkdir -p "$dossier"
configuration() { # $1 = identifiant, $2 = secret
  printf 'SAUVEGARDE_TYPE=s3\nSAUVEGARDE_COMPARTIMENT=sauvegardes\nSAUVEGARDE_IDENTIFIANT=%s\nSAUVEGARDE_SECRET=%s\nSAUVEGARDE_POINT_ACCES=http://%s:9000\nSAUVEGARDE_RESEAU=%s\n' "$1" "$2" "$nom" "$reseau"
}
( umask 077; configuration serveur "$serveur" > "$dossier/serveur.env"; configuration poste "$poste" > "$dossier/poste.env" )
echo "Hébergeur d'essai prêt ($nom)."
