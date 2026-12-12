#!/usr/bin/env python3
"""Lighthouse mobile, plusieurs passages par page, médiane de chaque métrique.

Lighthouse varie d'un passage à l'autre (charge de la machine, réseau simulé) : un seul passage ne prouve
rien. Ce script lance N passages par page, garde la médiane de chaque métrique et le rapport HTML du
passage médian (score de performance), puis applique les seuils du projet (CLAUDE.md, « Mobile d'abord ») :

  - ÉCHEC si LCP > 2,5 s, CLS > 0,1 ou poids du premier chargement > 1 Mo ;
  - simple AVERTISSEMENT si le score de performance ou le TBT médian passe le seuil de la machine de mesure :
    90 et 300 ms sur une machine lente (indice < 2500 : exécuteurs privés à 2 cœurs, ≈ 1 900), 95 et 200 ms sur une
    machine rapide (indice ≥ 2500 : exécuteurs des dépôts publics, ≈ 2 900). LCP, CLS et poids ne dépendent pas de la
    machine (réseau et processeur simulés) : leurs seuils ne bougent pas.

La colonne « Machine » est l'indice de vitesse mesuré par Lighthouse (benchmarkIndex) : le TBT en dépend fortement,
deux passages ne se comparent qu'à indice proche.

Usage :
  python3 infra/scripts/lighthouse_mediane.py --base https://localhost --page accueil=/ \\
      [--page categorie=/categorie/climatiseurs] [--passages 7] [--sortie rapports-lighthouse] \\
      [--certificat-autosigne] [--variante-demo lg-split-dual-inverter --page-panier panier=/panier]

--page-panier nom=/chemin : page personnelle mesurée AVEC un panier de démonstration (panier, commande). Le script
crée un panier invité (1 exemplaire du produit --variante-demo) et le présente à Lighthouse par l'en-tête Cookie.

--certificat-autosigne : le site est servi en HTTPS avec un certificat autosigné (workflow Lighthouse, voir
ADR 0006) ; Chrome et la requête de chauffe acceptent alors ce certificat. Jamais pour un vrai site.

La commande Lighthouse se règle par la variable LIGHTHOUSE_CMD (défaut : « lighthouse »).
Le tableau récapitulatif est ajouté au résumé du job GitHub Actions (GITHUB_STEP_SUMMARY) s'il existe.
"""

from __future__ import annotations

import argparse
import base64
import hashlib
import hmac
import struct
import time
import ssl
import json
import os
import re
import secrets
import uuid
import shlex
import shutil
import statistics
import subprocess
import sys
import urllib.request
from pathlib import Path

SEUIL_LCP_MS = 2500
SEUIL_CLS = 0.1
SEUIL_POIDS_OCTETS = 1_000_000  # 1 Mo
# Avertissements seulement : le TBT et le score varient avec la machine de mesure (indice de vitesse de Lighthouse).
# Mesures du 2026-12-11, même code, 15 pages : indice ≈ 1 900 → TBT 232 à 519 ms, score 87 à 96 ;
# indice ≈ 2 900 → TBT 5 à 150 ms, score 96 à 100.
INDICE_MACHINE_RAPIDE = 2500
SEUILS_MACHINE_LENTE = {"performance": 90, "tbt_ms": 300}
SEUILS_MACHINE_RAPIDE = {"performance": 95, "tbt_ms": 200}


def seuils_avertissement(machine: float) -> dict[str, int]:
    return SEUILS_MACHINE_RAPIDE if machine >= INDICE_MACHINE_RAPIDE else SEUILS_MACHINE_LENTE

CATEGORIES = "performance,accessibility,best-practices,seo"
# Pages publiques destinées à être indexées : un défaut SEO autre que le noindex de la CI y est signalé.
# Les pages privées (connexion, panier, compte, admin...) sont en noindex par conception.
PAGES_PUBLIQUES_INDEXABLES = {"accueil", "categorie", "fiche", "calculateur"}

# Plantages de l'OUTIL, sans rapport avec le site : Chrome qui ne démarre pas, trace non enregistrée. Un passage ainsi
# perdu est relancé une seule fois. Rien d'autre ne l'est : ni une page qui n'affiche rien (NO_FCP), ni une erreur du
# serveur, et les seuils sont évalués après les mesures, sans jamais en refaire.
PLANTAGES_OUTIL = (
    "waiting for dynamic debugging port",
    "Unable to connect to Chrome",
    "NO_NAVSTART",
    "NO_TRACING_STARTED",
    "recording the trace over your page load",
)


def executer_avec_reprise(commande: list[str]) -> None:
    for essai in (1, 2):
        resultat = subprocess.run(commande, capture_output=True, text=True, encoding="utf-8", errors="replace")
        sys.stdout.write(resultat.stdout)
        sys.stderr.write(resultat.stderr)
        if resultat.returncode == 0:
            return
        plantage = next((p for p in PLANTAGES_OUTIL if p in resultat.stdout + resultat.stderr), None)
        if essai == 1 and plantage:
            # « ::warning:: » : visible dans le résumé du workflow, pour remarquer un outil qui plante souvent
            print(f"::warning::Plantage de Lighthouse ({plantage}) : un seul nouvel essai.", flush=True)
            continue
        raise subprocess.CalledProcessError(resultat.returncode, commande)


def lancer_lighthouse(url: str, destination: Path, certificat_autosigne: bool, entetes: dict | None = None) -> dict:
    commande = shlex.split(os.environ.get("LIGHTHOUSE_CMD", "lighthouse"))
    commande += [
        url,
        "--quiet",
        "--output=json",
        "--output=html",
        f"--output-path={destination}",
        f"--only-categories={CATEGORIES}",
        # Profil mobile par défaut de Lighthouse : téléphone moyen, 4G lente et processeur ralenti simulés
        "--chrome-flags=--headless=new --no-sandbox"
        + (" --ignore-certificate-errors" if certificat_autosigne else ""),
    ]
    if entetes:
        # Envoyés avec toutes les requêtes de la page, y compris les appels à l'API faits par Angular
        commande.append("--extra-headers=" + json.dumps(entetes))
    executer_avec_reprise(commande)
    with open(f"{destination}.report.json", encoding="utf-8") as fichier:
        return json.load(fichier)


def seo_hors_indexation(rapport: dict) -> float:
    """Score SEO (0 à 100) sans l'audit « page bloquée à l'indexation » (`is-crawlable`).

    La pile de la CI est toujours en `noindex` (INDEXATION_AUTORISEE=false, ADR 0007, et le backend refuse de démarrer
    avec l'indexation autorisée si la limitation du débit est coupée) : l'audit échoue donc toujours et plafonne le
    score à 69. Sans lui, le score dit si autre chose cloche (description, canonique, liens, balise robots...)."""
    refs = [a for a in rapport["categories"]["seo"]["auditRefs"] if a.get("weight", 0) > 0 and a["id"] != "is-crawlable"]
    notes = [(a["weight"], rapport["audits"][a["id"]].get("score")) for a in refs]
    notes = [(poids, note) for poids, note in notes if note is not None]  # audits non applicables : ignorés
    total = sum(poids for poids, _ in notes)
    return round(100 * sum(poids * note for poids, note in notes) / total) if total else 100


def metriques(rapport: dict) -> dict:
    audits = rapport["audits"]
    categories = rapport["categories"]
    return {
        "performance": round(categories["performance"]["score"] * 100),
        "accessibilite": round(categories["accessibility"]["score"] * 100),
        "bonnes_pratiques": round(categories["best-practices"]["score"] * 100),
        "seo": round(categories["seo"]["score"] * 100),
        "seo_hors_indexation": seo_hors_indexation(rapport),
        "fcp_ms": audits["first-contentful-paint"]["numericValue"],
        "lcp_ms": audits["largest-contentful-paint"]["numericValue"],
        "cls": audits["cumulative-layout-shift"]["numericValue"],
        "tbt_ms": audits["total-blocking-time"]["numericValue"],
        "poids_octets": audits["total-byte-weight"]["numericValue"],
        "machine": rapport["environment"]["benchmarkIndex"],
    }


def creer_panier_demo(base: str, produit: str, certificat_autosigne: bool) -> dict:
    """Panier invité d'un exemplaire de `produit` ; renvoie l'en-tête Cookie à présenter à Lighthouse."""
    contexte = ssl._create_unverified_context() if certificat_autosigne else None
    racine = base.rstrip("/")
    with urllib.request.urlopen(f"{racine}/api/produits/{produit}", timeout=60, context=contexte) as reponse:
        variante = json.load(reponse)["variantes"][0]["id"]
    requete = urllib.request.Request(
        f"{racine}/api/panier/lignes",
        data=json.dumps({"varianteId": variante, "quantite": 1}).encode(),
        headers={"Content-Type": "application/json", "Origin": racine},
        method="POST",
    )
    with urllib.request.urlopen(requete, timeout=60, context=contexte) as reponse:
        cookie = reponse.headers.get("Set-Cookie", "")
    jeton = cookie.split(";", 1)[0]
    if not jeton.startswith("em_panier_invite="):
        raise SystemExit(f"Panier de démonstration non créé (en-tête Set-Cookie : « {cookie[:40]} »)")
    return {"Cookie": jeton}


def creer_commande_demo(base: str, produit: str, certificat_autosigne: bool, psql: str) -> dict:
    """Commande invitée à la livraison, pour mesurer le suivi et la page de retour du paiement avec de vraies données.

    La page de retour exige un jeton que seul un paiement en ligne crée, et la CI n'a pas de prestataire : un paiement
    fictif est inscrit dans la base jetable avec `psql`. Renvoie {"suivi": chemin, "retour": chemin}."""
    contexte = ssl._create_unverified_context() if certificat_autosigne else None
    racine = base.rstrip("/")

    def appeler(chemin: str, corps: dict | None = None, entetes: dict | None = None):
        requete = urllib.request.Request(
            f"{racine}{chemin}",
            data=None if corps is None else json.dumps(corps).encode(),
            headers={"Content-Type": "application/json", "Origin": racine, **(entetes or {})},
        )
        with urllib.request.urlopen(requete, timeout=60, context=contexte) as reponse:
            return json.load(reponse)

    cookie = creer_panier_demo(base, produit, certificat_autosigne)
    panier = appeler("/api/panier", entetes=cookie)
    zone = appeler("/api/livraison/zones")[0]
    commande = appeler("/api/commandes", {
        "nomComplet": "Awa Diop", "telephone": "771234567", "modeLivraison": "DOMICILE", "zoneId": zone["id"],
        "ville": "Dakar", "quartier": "Plateau", "adresse": "Rue 10", "modePaiement": "A_LA_LIVRAISON",
        "totalAttendu": panier["sousTotal"] - (panier.get("remise") or 0) + zone["tarif"],
    }, {**cookie, "Idempotency-Key": str(uuid.uuid4())})
    numero = commande["numero"]
    if not re.fullmatch(r"[A-Z0-9-]+", numero):
        raise SystemExit(f"Numéro de commande inattendu : « {numero} »")

    jeton_retour = secrets.token_urlsafe(32)
    empreinte = hashlib.sha256(jeton_retour.encode()).hexdigest()
    requete_sql = ("INSERT INTO paiement (commande_id, fournisseur, montant, statut, empreinte_jeton_retour) "
                   f"SELECT id, 'PAYDUNYA', total, 'REUSSI', '{empreinte}' FROM commande WHERE numero = '{numero}';")
    subprocess.run(shlex.split(psql) + ["-v", "ON_ERROR_STOP=1", "-c", requete_sql], check=True)

    # Une page d'erreur se mesure très bien : les deux jetons doivent répondre avant toute mesure
    suivi = appeler(f"/api/commandes/suivi/{commande['jetonSuivi']}")
    retour = appeler(f"/api/commandes/retour/{jeton_retour}")
    if suivi.get("numero") != numero or retour.get("statut") != "PAYE":
        raise SystemExit(f"Commande de démonstration illisible (retour : {retour.get('statut')})")
    return {"suivi": f"/suivi/{commande['jetonSuivi']}", "retour": f"/commande/retour/{jeton_retour}"}


def ouvrir_session(base: str, email: str, mot_de_passe: str, certificat_autosigne: bool) -> str:
    """Connecte le compte de test et renvoie le cookie de rafraîchissement (`em_jeton_rafraichissement=…`).

    Le cookie tourne à chaque utilisation (rotation + détection de réutilisation) : une session neuve par passage,
    sinon le 2e passage présenterait un ancien cookie et passerait pour un vol (session révoquée)."""
    contexte = ssl._create_unverified_context() if certificat_autosigne else None
    racine = base.rstrip("/")
    requete = urllib.request.Request(
        f"{racine}/api/auth/connexion",
        data=json.dumps({"email": email, "motDePasse": mot_de_passe}).encode(),
        headers={"Content-Type": "application/json", "Origin": racine},
        method="POST",
    )
    with urllib.request.urlopen(requete, timeout=60, context=contexte) as reponse:
        cookie = reponse.headers.get("Set-Cookie", "")
    jeton = cookie.split(";", 1)[0]
    if not jeton.startswith("em_jeton_rafraichissement="):
        raise SystemExit("Connexion du compte de test impossible (pas de cookie de rafraîchissement)")
    return jeton


_dernier_pas_totp = 0


def code_totp(secret_base32: str) -> str:
    """Code TOTP (RFC 6238, 6 chiffres, 30 s) du secret fixe de démonstration. Un même pas ne sert qu'une fois (anti-rejeu
    du serveur) : on attend le pas suivant si le pas courant a déjà été utilisé."""
    global _dernier_pas_totp
    pas = int(time.time() // 30)
    if pas <= _dernier_pas_totp:
        time.sleep((_dernier_pas_totp + 1) * 30 - time.time() + 0.5)
        pas = int(time.time() // 30)
    _dernier_pas_totp = pas
    cle = base64.b32decode(secret_base32.replace(" ", "").upper() + "=" * (-len(secret_base32) % 8))
    digest = hmac.new(cle, struct.pack(">Q", pas), hashlib.sha1).digest()
    decalage = digest[-1] & 0x0F
    valeur = (struct.unpack(">I", digest[decalage:decalage + 4])[0] & 0x7FFFFFFF) % 1_000_000
    return f"{valeur:06d}"


def ouvrir_session_equipe(base: str, email: str, mot_de_passe: str, secret_totp: str, certificat_autosigne: bool) -> str:
    """Connexion d'un compte de l'équipe en deux temps (ADR 0009) : mot de passe, puis code TOTP du secret de démonstration.
    Renvoie le cookie de rafraîchissement, comme `ouvrir_session`."""
    contexte = ssl._create_unverified_context() if certificat_autosigne else None
    racine = base.rstrip("/")

    def poster(chemin: str, corps: dict):
        requete = urllib.request.Request(
            f"{racine}{chemin}",
            data=json.dumps(corps).encode(),
            headers={"Content-Type": "application/json", "Origin": racine},
            method="POST",
        )
        with urllib.request.urlopen(requete, timeout=60, context=contexte) as reponse:
            return json.loads(reponse.read().decode() or "{}"), reponse.headers.get("Set-Cookie", "")

    etape, _ = poster("/api/auth/connexion", {"email": email, "motDePasse": mot_de_passe})
    if etape.get("etape") != "CODE_REQUIS":
        raise SystemExit(f"Compte d'équipe de test non pré-enrôlé (étape reçue : {etape.get('etape')})")
    _, cookie = poster("/api/auth/second-facteur/verifier",
                       {"jetonEtape": etape["jetonEtape"], "code": code_totp(secret_totp)})
    jeton = cookie.split(";", 1)[0]
    if not jeton.startswith("em_jeton_rafraichissement="):
        raise SystemExit("Connexion de l'équipe impossible (pas de cookie de rafraîchissement)")
    return jeton


def mesurer_page(base: str, nom: str, chemin: str, passages: int, sortie: Path, certificat_autosigne: bool,
                 entetes: dict | None = None, compte: tuple[str, str] | None = None,
                 secret_totp: str | None = None) -> dict:
    url = base.rstrip("/") + chemin
    # Chauffe : le premier rendu SSR (compilation à la volée de Node) ne doit pas fausser le 1er passage
    contexte = ssl._create_unverified_context() if certificat_autosigne else None
    urllib.request.urlopen(url, timeout=60, context=contexte).read()

    resultats = []
    for numero in range(1, passages + 1):
        destination = sortie / f"{nom}-{numero}"
        print(f"[{nom}] passage {numero}/{passages} : {url}", flush=True)
        entetes_passage = entetes
        if compte:
            # Session neuve à chaque passage ; le cookie du panier (s'il y en a un) est conservé
            if secret_totp:
                session = ouvrir_session_equipe(base, compte[0], compte[1], secret_totp, certificat_autosigne)
            else:
                session = ouvrir_session(base, compte[0], compte[1], certificat_autosigne)
            entetes_passage = {"Cookie": "; ".join(filter(None, [(entetes or {}).get("Cookie"), session]))}
        resultats.append(metriques(lancer_lighthouse(url, destination, certificat_autosigne, entetes_passage)))

    mediane = {cle: statistics.median(r[cle] for r in resultats) for cle in resultats[0]}
    # Rapport HTML conservé : celui du passage dont le score de performance est le plus proche de la médiane
    indice = min(range(passages), key=lambda i: abs(resultats[i]["performance"] - mediane["performance"]))
    shutil.copyfile(sortie / f"{nom}-{indice + 1}.report.html", sortie / f"{nom}-mediane.report.html")
    return {"nom": nom, "url": url, "mediane": mediane, "passages": resultats}


def verdicts(page: dict) -> tuple[list[str], list[str]]:
    m = page["mediane"]
    echecs, avertissements = [], []
    if m["lcp_ms"] > SEUIL_LCP_MS:
        echecs.append(f"{page['nom']} : LCP {m['lcp_ms'] / 1000:.2f} s > {SEUIL_LCP_MS / 1000} s")
    if m["cls"] > SEUIL_CLS:
        echecs.append(f"{page['nom']} : CLS {m['cls']:.3f} > {SEUIL_CLS}")
    if m["poids_octets"] > SEUIL_POIDS_OCTETS:
        echecs.append(f"{page['nom']} : poids {m['poids_octets'] / 1000:.0f} Ko > 1 Mo")
    seuils = seuils_avertissement(m["machine"])
    if m["performance"] < seuils["performance"]:
        avertissements.append(f"{page['nom']} : performance {m['performance']:.0f} < {seuils['performance']} "
                              f"(indice de la machine : {m['machine']:.0f})")
    if m.get("seo_hors_indexation", 100) < 100 and page["nom"] in PAGES_PUBLIQUES_INDEXABLES:
        avertissements.append(f"{page['nom']} : SEO hors indexation {m['seo_hors_indexation']:.0f} < 100 "
                              "(voir l'audit SEO du rapport)")
    if m["tbt_ms"] > seuils["tbt_ms"]:
        avertissements.append(f"{page['nom']} : TBT {m['tbt_ms']:.0f} ms > {seuils['tbt_ms']} ms "
                              f"(indice de la machine : {m['machine']:.0f})")
    return echecs, avertissements


def tableau(pages: list[dict], passages: int) -> str:
    lignes = [
        f"### Lighthouse mobile : médiane de {passages} passages",
        "",
        "| Page | Perf. | LCP | CLS | TBT | Poids | Access. | Bonnes prat. | SEO | Perf. des passages | Machine |",
        "|---|---|---|---|---|---|---|---|---|---|---|",
    ]
    for page in pages:
        m = page["mediane"]
        detail = ", ".join(str(r["performance"]) for r in page["passages"])
        lignes.append(
            f"| {page['nom']} (`{page['url']}`) | {m['performance']:.0f} | {m['lcp_ms'] / 1000:.2f} s "
            f"| {m['cls']:.3f} | {m['tbt_ms']:.0f} ms | {m['poids_octets'] / 1000:.0f} Ko "
            f"| {m['accessibilite']:.0f} | {m['bonnes_pratiques']:.0f} | {m['seo']:.0f} ({m['seo_hors_indexation']:.0f} hors noindex) | {detail} | {m['machine']:.0f} |"
        )
    lignes += [
        "",
        f"Seuils : échec si LCP > {SEUIL_LCP_MS / 1000} s, CLS > {SEUIL_CLS} ou poids > 1 Mo ; "
        f"avertissement si performance < {SEUILS_MACHINE_LENTE['performance']} ou TBT > {SEUILS_MACHINE_LENTE['tbt_ms']} ms "
        f"(machine d'indice < {INDICE_MACHINE_RAPIDE}), < {SEUILS_MACHINE_RAPIDE['performance']} ou > "
        f"{SEUILS_MACHINE_RAPIDE['tbt_ms']} ms (machine plus rapide). "
        "Machine : indice de vitesse (plus haut = plus rapide) ; le TBT baisse quand il monte. "
        "SEO : la CI est en noindex, d'où un plafond de 69 ; le second chiffre ignore ce seul audit.",
    ]
    return "\n".join(lignes)


def main() -> int:
    analyseur = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    analyseur.add_argument("--base", default="https://localhost")
    analyseur.add_argument("--page", action="append", required=True, help="nom=/chemin (répétable)")
    analyseur.add_argument("--page-panier", action="append", default=[],
                           help="nom=/chemin mesuré avec un panier de démonstration (répétable)")
    analyseur.add_argument("--page-connectee", action="append", default=[],
                           help="nom=/chemin mesuré connecté (compte de test, session neuve à chaque passage) ; "
                                "mot de passe dans la variable LIGHTHOUSE_COMPTE_MOT_DE_PASSE (répétable)")
    analyseur.add_argument("--page-connectee-panier", action="append", default=[],
                           help="comme --page-connectee, avec en plus le panier de démonstration")
    analyseur.add_argument("--page-equipe", action="append", default=[],
                           help="nom=/chemin mesuré connecté avec le compte administrateur de démonstration (deux temps) ; "
                                "variables LIGHTHOUSE_ADMIN_EMAIL, LIGHTHOUSE_ADMIN_MOT_DE_PASSE, DEMO_ADMIN_TOTP_SECRET")
    analyseur.add_argument("--compte-email", default="client@exemple.sn", help="e-mail du compte de test")
    analyseur.add_argument("--page-commande", action="append", default=[], choices=["suivi", "retour"],
                           help="page de suivi ou de retour de paiement, sur une commande de démonstration (répétable)")
    analyseur.add_argument("--variante-commande",
                           help="slug du produit commandé pour --page-commande (sous le plafond du paiement à la livraison)")
    analyseur.add_argument("--psql", help="commande psql de la base jetable, exigée par --page-commande")
    analyseur.add_argument("--variante-demo", help="slug du produit mis dans le panier de démonstration")
    analyseur.add_argument("--passages", type=int, default=7)
    analyseur.add_argument("--sortie", default="rapports-lighthouse")
    analyseur.add_argument(
        "--certificat-autosigne",
        action="store_true",
        help="accepter le certificat autosigné du site (workflow Lighthouse uniquement)",
    )
    args = analyseur.parse_args()

    sortie = Path(args.sortie)
    sortie.mkdir(parents=True, exist_ok=True)

    pages = []
    for definition in args.page:
        nom, _, chemin = definition.partition("=")
        if not nom or not chemin.startswith("/"):
            analyseur.error(f"page invalide : « {definition} » (attendu : nom=/chemin)")
        pages.append(mesurer_page(args.base, nom, chemin, args.passages, sortie, args.certificat_autosigne))
    if args.page_panier:
        if not args.variante_demo:
            analyseur.error("--page-panier exige --variante-demo")
        entetes = creer_panier_demo(args.base, args.variante_demo, args.certificat_autosigne)
        for definition in args.page_panier:
            nom, _, chemin = definition.partition("=")
            if not nom or not chemin.startswith("/"):
                analyseur.error(f"page invalide : « {definition} » (attendu : nom=/chemin)")
            pages.append(mesurer_page(args.base, nom, chemin, args.passages, sortie, args.certificat_autosigne, entetes))

    if args.page_commande:
        if not (args.variante_commande and args.psql):
            analyseur.error("--page-commande exige --variante-commande et --psql")
        chemins = creer_commande_demo(args.base, args.variante_commande, args.certificat_autosigne, args.psql)
        for nom in args.page_commande:
            pages.append(mesurer_page(args.base, nom, chemins[nom], args.passages, sortie, args.certificat_autosigne))

    if args.page_connectee or args.page_connectee_panier:
        mot_de_passe = os.environ.get("LIGHTHOUSE_COMPTE_MOT_DE_PASSE", "")
        if not mot_de_passe:
            analyseur.error("les pages connectées exigent LIGHTHOUSE_COMPTE_MOT_DE_PASSE")
        compte = (args.compte_email, mot_de_passe)
        avec_panier = [(d, True) for d in args.page_connectee_panier]
        sans_panier = [(d, False) for d in args.page_connectee]
        if avec_panier and not args.variante_demo:
            analyseur.error("--page-connectee-panier exige --variante-demo")
        for definition, panier in sans_panier + avec_panier:
            nom, _, chemin = definition.partition("=")
            if not nom or not chemin.startswith("/"):
                analyseur.error(f"page invalide : « {definition} » (attendu : nom=/chemin)")
            entetes = creer_panier_demo(args.base, args.variante_demo, args.certificat_autosigne) if panier else None
            pages.append(mesurer_page(args.base, nom, chemin, args.passages, sortie, args.certificat_autosigne,
                                      entetes, compte))

    if args.page_equipe:
        email = os.environ.get("LIGHTHOUSE_ADMIN_EMAIL", "")
        mot_de_passe = os.environ.get("LIGHTHOUSE_ADMIN_MOT_DE_PASSE", "")
        secret = os.environ.get("DEMO_ADMIN_TOTP_SECRET", "")
        if not (email and mot_de_passe and secret):
            analyseur.error("--page-equipe exige LIGHTHOUSE_ADMIN_EMAIL, LIGHTHOUSE_ADMIN_MOT_DE_PASSE et DEMO_ADMIN_TOTP_SECRET")
        for definition in args.page_equipe:
            nom, _, chemin = definition.partition("=")
            if not nom or not chemin.startswith("/"):
                analyseur.error(f"page invalide : « {definition} » (attendu : nom=/chemin)")
            pages.append(mesurer_page(args.base, nom, chemin, args.passages, sortie, args.certificat_autosigne,
                                      None, (email, mot_de_passe), secret))

    resume = tableau(pages, args.passages)
    print(resume)
    (sortie / "resume.md").write_text(resume + "\n", encoding="utf-8")
    (sortie / "medianes.json").write_text(json.dumps(pages, indent=2, ensure_ascii=False), encoding="utf-8")
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as fichier:
            fichier.write(resume + "\n")

    tous_echecs = []
    for page in pages:
        m = page["mediane"]
        # Annotation lisible sans téléchargement des artefacts (API publique des « check runs »)
        print(
            f"::notice title=Lighthouse {page['nom']} (médiane)::performance {m['performance']:.0f}, "
            f"LCP {m['lcp_ms'] / 1000:.2f} s, CLS {m['cls']:.3f}, TBT {m['tbt_ms']:.0f} ms, "
            f"poids {m['poids_octets'] / 1000:.0f} Ko, machine {m['machine']:.0f} ; passages : "
            + ", ".join(str(r["performance"]) for r in page["passages"])
        )
        echecs, avertissements = verdicts(page)
        for message in avertissements:
            print(f"::warning title=Lighthouse::{message}")
        for message in echecs:
            print(f"::error title=Lighthouse::{message}")
        tous_echecs += echecs
    return 1 if tous_echecs else 0


if __name__ == "__main__":
    sys.exit(main())
