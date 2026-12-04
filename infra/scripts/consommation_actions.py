#!/usr/bin/env python3
"""Minutes GitHub Actions consommées depuis le début du mois, avec avertissement à 70 % du quota.

Un dépôt privé dispose d'un quota mensuel (environ 2 000 minutes Linux sur le plan Free) ; au-delà, sans moyen de
paiement, GitHub bloque tous les workflows, déploiements compris. Chaque job est compté à la minute supérieure,
comme sur la facture. C'est une estimation : le chiffre qui fait foi est dans Settings → Billing.

Variables : GITHUB_TOKEN (droit « actions: read »), GITHUB_REPOSITORY (« proprietaire/depot »),
QUOTA_ACTIONS_MINUTES (défaut 2000), SEUIL_ALERTE_POURCENT (défaut 70).

Code de sortie : 1 au-delà du seuil avec --echec (GitHub envoie alors un e-mail d'échec), 0 sinon.
"""

from __future__ import annotations

import argparse
import json
import math
import os
import sys
import urllib.request
from collections import defaultdict
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone

API = "https://api.github.com"


def lire(chemin: str) -> dict:
    requete = urllib.request.Request(
        API + chemin,
        headers={
            "Authorization": f"Bearer {os.environ['GITHUB_TOKEN']}",
            "Accept": "application/vnd.github+json",
            "User-Agent": "consommation-actions",
        },
    )
    with urllib.request.urlopen(requete, timeout=60) as reponse:
        return json.load(reponse)


def pages(chemin: str, cle: str):
    separateur = "&" if "?" in chemin else "?"
    numero = 1
    while True:
        lot = lire(f"{chemin}{separateur}per_page=100&page={numero}")[cle]
        yield from lot
        if len(lot) < 100:
            return
        numero += 1


def minutes_facturees(job: dict) -> int:
    """Durée d'un job arrondie à la minute supérieure ; un job sauté ou jamais démarré ne coûte rien."""
    if job.get("conclusion") == "skipped" or not job.get("started_at") or not job.get("completed_at"):
        return 0
    debut = datetime.fromisoformat(job["started_at"].replace("Z", "+00:00"))
    fin = datetime.fromisoformat(job["completed_at"].replace("Z", "+00:00"))
    secondes = (fin - debut).total_seconds()
    return math.ceil(secondes / 60) if secondes > 0 else 0


def consommation(depot: str, depuis: str) -> dict[str, int]:
    executions = list(pages(f"/repos/{depot}/actions/runs?created=%3E%3D{depuis}", "workflow_runs"))
    totaux: dict[str, int] = defaultdict(int)

    def compter(execution: dict):
        # filter=all : les relances d'un même passage sont facturées elles aussi
        jobs = pages(f"/repos/{depot}/actions/runs/{execution['id']}/jobs?filter=all", "jobs")
        return execution["name"], sum(minutes_facturees(j) for j in jobs)

    with ThreadPoolExecutor(max_workers=8) as executants:
        for nom, minutes in executants.map(compter, executions):
            totaux[nom] += minutes
    return dict(totaux)


def bilan(totaux: dict[str, int], quota: int, seuil: int, depuis: str) -> tuple[str, bool]:
    total = sum(totaux.values())
    pourcent = total * 100 / quota
    lignes = [
        f"### Minutes GitHub Actions depuis le {depuis}",
        "",
        "| Workflow | Minutes |",
        "|---|---|",
        *[f"| {nom} | {minutes} |" for nom, minutes in sorted(totaux.items(), key=lambda e: -e[1])],
        f"| **Total** | **{total} / {quota} ({pourcent:.0f} %)** |",
        "",
        "Estimation (jobs arrondis à la minute) ; le chiffre qui fait foi est dans Settings → Billing.",
    ]
    return "\n".join(lignes), pourcent >= seuil


def main() -> int:
    analyseur = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    analyseur.add_argument("--echec", action="store_true", help="code de sortie 1 au-delà du seuil")
    args = analyseur.parse_args()
    quota = int(os.environ.get("QUOTA_ACTIONS_MINUTES") or 2000)
    seuil = int(os.environ.get("SEUIL_ALERTE_POURCENT") or 70)
    depuis = datetime.now(timezone.utc).strftime("%Y-%m-01")

    resume, depasse = bilan(consommation(os.environ["GITHUB_REPOSITORY"], depuis), quota, seuil, depuis)
    print(resume)
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as fichier:
            fichier.write(resume + "\n")
    if depasse:
        print(f"::warning title=Minutes GitHub Actions::au moins {seuil} % du quota mensuel de {quota} minutes "
              "est consommé : au-delà de 100 % sans moyen de paiement, les déploiements sont bloqués.")
        return 1 if args.echec else 0
    return 0


if __name__ == "__main__":
    sys.exit(main())
