#!/usr/bin/env bash
# Vérifie que l'image Docker du frontend, celle qui va en production, ne contient AUCUNE image de démonstration :
# ni dossier « demo », ni copie d'une de ces images sous un autre nom (comparaison des empreintes).
#
# Usage : infra/scripts/verifier_image_sans_demo.sh [image]     sans argument : construit l'image puis la contrôle
set -euo pipefail
export MSYS_NO_PATHCONV=1

racine="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
sources="$racine/frontend/public/demo"
image="${1:-}"
if [ -z "$image" ]; then
  image=electromenager-frontend:verification
  contexte="$racine/frontend"
  if command -v cygpath >/dev/null 2>&1; then contexte="$(cygpath -m "$contexte")"; fi
  docker build -q -t "$image" "$contexte" >/dev/null
fi

attendues="$(find "$sources" -type f -exec sha256sum {} + | cut -d' ' -f1 | sort -u)"
[ -n "$attendues" ] || { echo "ÉCHEC : aucune image de démonstration trouvée dans $sources, le contrôle ne prouverait rien." >&2; exit 1; }

contenu="$(docker run --rm --entrypoint sh "$image" -c 'find /application -type f -exec sha256sum {} +')"
[ -n "$contenu" ] || { echo "ÉCHEC : image vide ou illisible." >&2; exit 1; }

par_nom="$(printf '%s\n' "$contenu" | grep -i '/demo/' || true)"
par_empreinte="$(printf '%s\n' "$contenu" | grep -F "$attendues" || true)"
if [ -n "$par_nom$par_empreinte" ]; then
  echo "ÉCHEC : l'image $image contient des fichiers de démonstration :" >&2
  printf '%s\n%s\n' "$par_nom" "$par_empreinte" | sed '/^$/d' | cut -c67- | sort -u | head -n 10 >&2
  exit 1
fi
echo "OK : aucune image de démonstration dans $image ($(printf '%s\n' "$attendues" | wc -l | tr -d ' ') images recherchées)."
