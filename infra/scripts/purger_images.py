#!/usr/bin/env python3
"""Anciennes versions des images sur le registre GitHub : ne garder que les utiles, et dire la place occupée.

Une version est CONSERVÉE si elle remplit l'une de ces conditions :
  - elle porte « en-preprod » ou « en-prod » (posées par le workflow après un déploiement réussi) ;
  - son commit est celui d'une des 3 dernières étiquettes Git « prod-… » (production et retour arrière) ;
  - elle fait partie des GARDER versions les plus récentes (5 par défaut) ;
  - elle ne porte aucun commit (étiquette inconnue ou sans étiquette) : elle n'est pas touchée, seulement signalée.

Environnement : GITHUB_TOKEN (droit « packages »), GITHUB_REPOSITORY, GARDER. Option --essai : rien n'est supprimé.
Une version supprimée reste restaurable 30 jours depuis la page du paquet.
"""
from __future__ import annotations

import base64
import json
import os
import re
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request

IMAGES = ("backend", "frontend")
DEPLOYEES = ("en-preprod", "en-prod")
COMMIT = re.compile(r"[0-9a-f]{40}")
ETIQUETTES_PROD_GARDEES = 3
TYPES_MANIFESTE = ", ".join((
    "application/vnd.oci.image.index.v1+json", "application/vnd.oci.image.manifest.v1+json",
    "application/vnd.docker.distribution.manifest.list.v2+json", "application/vnd.docker.distribution.manifest.v2+json"))


def choisir(versions: list[dict], commits_prod: set[str], garder: int) -> tuple[list[tuple[dict, str]], list[dict]]:
    """Sépare les versions en (conservées avec leur raison, à supprimer).

    `versions` : [{"id", "creee", "etiquettes"}] d'une même image."""
    conservees, supprimees, rang = [], [], 0
    for version in sorted(versions, key=lambda v: (v["creee"], v["id"]), reverse=True):
        commits = {e for e in version["etiquettes"] if COMMIT.fullmatch(e)}
        recente = bool(commits) and rang < garder
        rang += bool(commits)
        deployee = [e for e in DEPLOYEES if e in version["etiquettes"]]
        if deployee:
            conservees.append((version, " et ".join(deployee)))
        elif commits & commits_prod:
            conservees.append((version, "étiquette prod récente"))
        elif not commits:
            conservees.append((version, "sans commit : non touchée"))
        elif recente:
            conservees.append((version, "récente"))
        else:
            supprimees.append(version)
    return conservees, supprimees


def commits_des_etiquettes_prod() -> set[str]:
    """Commits des dernières étiquettes « prod-… ». Un échec de Git arrête tout : mieux vaut ne rien supprimer."""
    def git(*arguments: str) -> str:
        return subprocess.run(["git", *arguments], check=True, capture_output=True, text=True).stdout

    etiquettes = git("tag", "--list", "prod-*", "--sort=-creatordate").split()[:ETIQUETTES_PROD_GARDEES]
    return {git("rev-list", "-n", "1", e).strip() for e in etiquettes}


def appeler(url: str, entetes: dict, methode: str = "GET") -> dict | list | None:
    requete = urllib.request.Request(url, headers=entetes, method=methode)
    with urllib.request.urlopen(requete, timeout=60) as reponse:
        corps = reponse.read()
    return json.loads(corps) if corps else None


def lister(base: str, entetes: dict) -> list[dict]:
    versions, page = [], 1
    while True:
        lot = appeler(f"{base}?per_page=100&page={page}", entetes)
        versions += [{"id": v["id"], "empreinte": v["name"], "creee": v["created_at"],
                      "etiquettes": v.get("metadata", {}).get("container", {}).get("tags", [])} for v in lot]
        if len(lot) < 100:
            return versions
        page += 1


def couches(depot: str, reference: str, jeton_registre: str) -> dict[str, int]:
    """Couches compressées (empreinte → octets) d'un manifeste : c'est ce que le registre stocke."""
    manifeste = appeler(f"https://ghcr.io/v2/{depot}/manifests/{reference}",
                        {"Authorization": f"Bearer {jeton_registre}", "Accept": TYPES_MANIFESTE})
    if "manifests" in manifeste:
        resultat = {}
        for enfant in manifeste["manifests"]:
            resultat.update(couches(depot, enfant["digest"], jeton_registre))
        return resultat
    return {c["digest"]: c["size"] for c in [manifeste["config"], *manifeste["layers"]]}


def mo(octets: int) -> str:
    return f"{octets / 1_000_000:.1f} Mo".replace(".", ",")


def main() -> int:
    essai = "--essai" in sys.argv[1:]
    jeton = os.environ["GITHUB_TOKEN"]
    proprietaire, depot = os.environ["GITHUB_REPOSITORY"].lower().split("/", 1)
    garder = int(os.environ.get("GARDER") or 5)
    if garder < 2:
        raise SystemExit("GARDER doit valoir au moins 2 (version en service et précédente).")
    api = {"Authorization": f"Bearer {jeton}", "Accept": "application/vnd.github+json",
           "X-GitHub-Api-Version": "2022-11-28"}
    commits_prod = commits_des_etiquettes_prod()

    lignes = [f"### Images du registre ({'essai : rien n’est supprimé' if essai else 'après purge'})", "",
              "| Image | Commit | Taille (compressée) | Sort |", "|---|---|---|---|"]
    stockees: dict[str, int] = {}
    for image in IMAGES:
        paquet = urllib.parse.quote(f"{depot}/{image}", safe="")
        base = f"https://api.github.com/users/{proprietaire}/packages/container/{paquet}/versions"
        basique = base64.b64encode(f"x:{jeton}".encode()).decode()
        registre = appeler(f"https://ghcr.io/token?service=ghcr.io&scope=repository:{proprietaire}/{depot}/{image}:pull",
                           {"Authorization": f"Basic {basique}"})["token"]
        conservees, supprimees = choisir(lister(base, api), commits_prod, garder)
        # Les tailles sont lues avant toute suppression
        for version, raison in conservees + [(v, "supprimée") for v in supprimees]:
            contenu = couches(f"{proprietaire}/{depot}/{image}", version["empreinte"], registre)
            commit = next((e[:7] for e in version["etiquettes"] if COMMIT.fullmatch(e)), "—")
            lignes.append(f"| {image} | `{commit}` | {mo(sum(contenu.values()))} | {raison} |")
            if raison != "supprimée":
                stockees.update(contenu)
        for version in supprimees:
            if not essai:
                appeler(f"{base}/{version['id']}", api, "DELETE")

    lignes += ["", f"**Espace occupé (couches communes comptées une fois) : {mo(sum(stockees.values()))}**"]
    rapport = "\n".join(lignes)
    print(rapport)
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as fichier:
            fichier.write(rapport + "\n")
    # Aussi en annotation : lisible par l'API sans ouvrir la page
    print("::notice title=Registre::" + " ; ".join(
        " ".join(c.strip().strip("`") for c in ligne.split("|")[1:-1]) for ligne in lignes[4:] if ligne.startswith("|"))
        + f" ; total {mo(sum(stockees.values()))}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
