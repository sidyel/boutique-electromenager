#!/usr/bin/env python3
"""Envoi des photos de produits par l'API de l'administration, à partir d'un fichier par lot.

Simulation par défaut : rien n'est envoyé sans --envoyer. Bibliothèque standard seulement.

Fichier du lot (CSV UTF-8, séparateur « ; ») : dossier;sku;fichier;ordre;texte_alternatif;remplace
  - dossier : sous-dossier de --photos qui contient les fichiers du produit ;
  - sku : un SKU (ou le slug) du produit ;
  - ordre : 1, 2, 3… sans trou ; la photo n° 1 devient la photo principale ;
  - remplace : facultatif, nom d'un fichier du même dossier (photo « -provisoire ») à retirer du produit une fois
    celle de la ligne envoyée, placée et vérifiée.

Sécurité : e-mail, mot de passe et code à 6 chiffres sont saisis au clavier (les deux derniers sans écho), jamais lus
dans un fichier ni affichés. Le jeton d'accès et le cookie de session restent en mémoire ; la session est fermée à la
fin, même en cas d'arrêt. Une seule connexion par lancement. Une photo par requête, avec une pause ; une réponse 429
fait attendre le délai indiqué. Le rapport ne contient aucun secret.

Exemple : python -I infra/scripts/envoyer_photos.py --site http://localhost:8088 \\
              --fichier photos-lot2.csv --photos C:/Users/moi/catalogue/pretes --produit SMART-STS12
"""
import argparse
import csv
import getpass
import hashlib
import http.client
import json
import os
import struct
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from dataclasses import dataclass, field
from datetime import datetime
from pathlib import Path

TAILLE_MAX = 5 * 1024 * 1024
# Plus petit côté : refus sous COTE_MIN (minimum du serveur), avertissement sous COTE_CONSEILLE (zoom moins net).
# Le fichier part tel quel : jamais agrandi ni réduit.
COTE_MIN = 600
COTE_CONSEILLE = 800
MAX_PAR_PRODUIT = 15
TEXTE_MIN, TEXTE_MAX = 5, 150
COLONNES = ["dossier", "sku", "fichier", "ordre", "texte_alternatif", "remplace"]
HOTES_LOCAUX = {"localhost", "127.0.0.1", "::1"}
ESSAIS_429 = 10
ESSAIS_RESEAU = 3


class ArretEnvoi(Exception):
    """Arrêt de tout le lancement (session perdue, réseau coupé, refus de confirmation)."""


class ErreurApi(Exception):
    def __init__(self, statut: int, code: str, detail: str):
        super().__init__(f"{statut} {code} : {detail}")
        self.statut, self.code, self.detail = statut, code, detail


# ------------------------------------------------------------------------------------------- fichiers locaux

def lire_image(chemin: Path) -> tuple[str | None, int | None, int | None]:
    """(type MIME, largeur, hauteur) d'après le contenu ; dimensions None si illisibles (HEIC : le serveur juge)."""
    with open(chemin, "rb") as f:
        tete = f.read(64 * 1024)
    if tete.startswith(b"\x89PNG\r\n\x1a\n") and tete[12:16] == b"IHDR":
        largeur, hauteur = struct.unpack(">II", tete[16:24])
        return "image/png", largeur, hauteur
    if tete.startswith(b"\xff\xd8"):
        return "image/jpeg", *dimensions_jpeg(chemin)
    if tete[:4] == b"RIFF" and tete[8:12] == b"WEBP":
        return "image/webp", *dimensions_webp(tete)
    if tete[4:8] == b"ftyp" and tete[8:12] in (b"heic", b"heix", b"mif1", b"msf1", b"heif"):
        return "image/heic", None, None
    return None, None, None


def dimensions_jpeg(chemin: Path) -> tuple[int | None, int | None]:
    with open(chemin, "rb") as f:
        f.read(2)
        while True:
            octet = f.read(1)
            while octet and octet != b"\xff":
                octet = f.read(1)
            while octet == b"\xff":
                octet = f.read(1)
            if not octet:
                return None, None
            marqueur = octet[0]
            if marqueur in (0xD8, 0x01) or 0xD0 <= marqueur <= 0xD7:
                continue
            longueur_brute = f.read(2)
            if len(longueur_brute) < 2:
                return None, None
            longueur = struct.unpack(">H", longueur_brute)[0]
            if marqueur in (0xC0, 0xC1, 0xC2, 0xC3, 0xC5, 0xC6, 0xC7, 0xC9, 0xCA, 0xCB, 0xCD, 0xCE, 0xCF):
                donnees = f.read(5)
                hauteur, largeur = struct.unpack(">HH", donnees[1:5])
                return largeur, hauteur
            f.seek(longueur - 2, os.SEEK_CUR)


def dimensions_webp(tete: bytes) -> tuple[int | None, int | None]:
    morceau = tete[12:16]
    if morceau == b"VP8X":
        return 1 + int.from_bytes(tete[24:27], "little"), 1 + int.from_bytes(tete[27:30], "little")
    if morceau == b"VP8 ":
        largeur, hauteur = struct.unpack("<HH", tete[26:30])
        return largeur & 0x3FFF, hauteur & 0x3FFF
    if morceau == b"VP8L":
        b = tete[21:25]
        return 1 + (((b[1] & 0x3F) << 8) | b[0]), 1 + (((b[3] & 0x0F) << 10) | (b[2] << 2) | ((b[1] & 0xC0) >> 6))
    return None, None


def empreinte(chemin: Path) -> str:
    return hashlib.sha256(chemin.read_bytes()).hexdigest()


def texte_valide(texte: str) -> bool:
    t = texte.strip()
    if not TEXTE_MIN <= len(t) <= TEXTE_MAX:
        return False
    extensions = (".jpg", ".jpeg", ".png", ".webp", ".gif", ".heic", ".heif", ".avif", ".bmp", ".tif", ".tiff", ".svg")
    return not t.lower().endswith(extensions)


@dataclass
class Ligne:
    numero: int
    dossier: str
    sku: str
    fichier: str
    ordre: int
    texte: str
    remplace: str
    chemin: Path
    empreinte: str = ""
    empreinte_remplacee: str = ""


@dataclass
class Groupe:
    dossier: str
    sku: str
    lignes: list[Ligne] = field(default_factory=list)
    erreurs: list[str] = field(default_factory=list)
    # Non bloquants : la photo est envoyée (moins de 800 px, par exemple)
    avertissements: list[str] = field(default_factory=list)


def lire_fichier_lot(chemin: Path, photos: Path) -> tuple[list[Groupe], list[str]]:
    """Lit et contrôle le fichier du lot. Les erreurs d'un produit l'empêchent d'être envoyé."""
    erreurs: list[str] = []
    groupes: dict[str, Groupe] = {}
    with open(chemin, encoding="utf-8-sig", newline="") as f:
        lecteur = csv.DictReader(f, delimiter=";")
        manquantes = [c for c in COLONNES[:5] if c not in (lecteur.fieldnames or [])]
        if manquantes:
            return [], [f"colonnes manquantes : {', '.join(manquantes)} (attendu : {';'.join(COLONNES)})"]
        for n, brute in enumerate(lecteur, start=2):
            valeurs = {k: (v or "").strip() for k, v in brute.items() if k}
            dossier = valeurs.get("dossier", "")
            if not dossier:
                erreurs.append(f"ligne {n} : dossier vide")
                continue
            groupe = groupes.setdefault(dossier, Groupe(dossier, valeurs.get("sku", "")))
            try:
                ordre = int(valeurs.get("ordre", ""))
            except ValueError:
                groupe.erreurs.append(f"ligne {n} : ordre « {valeurs.get('ordre', '')} » n'est pas un nombre")
                continue
            ligne = Ligne(n, dossier, valeurs.get("sku", ""), valeurs.get("fichier", ""), ordre,
                          valeurs.get("texte_alternatif", ""), valeurs.get("remplace", ""),
                          photos / dossier / valeurs.get("fichier", ""))
            controler_ligne(ligne, groupe, photos)
            groupe.lignes.append(ligne)
    for groupe in groupes.values():
        ordres = sorted(l.ordre for l in groupe.lignes)
        if ordres != list(range(1, len(ordres) + 1)):
            groupe.erreurs.append(f"ordres {ordres} : il faut 1, 2, 3… sans trou ni doublon")
        if len(groupe.lignes) > MAX_PAR_PRODUIT:
            groupe.erreurs.append(f"{len(groupe.lignes)} photos : {MAX_PAR_PRODUIT} au plus par produit")
        if len({l.sku for l in groupe.lignes}) > 1:
            groupe.erreurs.append("plusieurs SKU pour le même dossier")
        if len({l.fichier for l in groupe.lignes}) != len(groupe.lignes):
            groupe.erreurs.append("un même fichier apparaît deux fois")
        vus: dict[str, str] = {}
        for l in groupe.lignes:
            if l.empreinte and l.empreinte in vus:
                groupe.erreurs.append(f"{l.fichier} et {vus[l.empreinte]} ont le même contenu")
            vus.setdefault(l.empreinte, l.fichier)
        groupe.lignes.sort(key=lambda l: l.ordre)
    return list(groupes.values()), erreurs


def controler_ligne(ligne: Ligne, groupe: Groupe, photos: Path) -> None:
    n = ligne.numero
    if not ligne.sku:
        groupe.erreurs.append(f"ligne {n} : SKU vide")
    if not ligne.fichier or "/" in ligne.fichier or "\\" in ligne.fichier or ligne.fichier.startswith("."):
        groupe.erreurs.append(f"ligne {n} : nom de fichier invalide « {ligne.fichier} »")
        return
    if not texte_valide(ligne.texte):
        groupe.erreurs.append(f"ligne {n} : texte alternatif vide, trop court ou trop long ({TEXTE_MIN} à {TEXTE_MAX} "
                              "caractères), ou nom de fichier")
    if not ligne.chemin.is_file():
        groupe.erreurs.append(f"ligne {n} : fichier introuvable {ligne.chemin}")
        return
    taille = ligne.chemin.stat().st_size
    if taille > TAILLE_MAX:
        groupe.erreurs.append(f"ligne {n} : {ligne.fichier} pèse {taille / 1048576:.1f} Mo (5 Mo au plus)")
    mime, largeur, hauteur = lire_image(ligne.chemin)
    if mime is None:
        groupe.erreurs.append(f"ligne {n} : {ligne.fichier} n'est ni JPEG, ni PNG, ni WebP, ni HEIC")
    elif largeur is not None and min(largeur, hauteur) < COTE_MIN:
        groupe.erreurs.append(f"ligne {n} : {ligne.fichier} mesure {largeur} × {hauteur} px ({COTE_MIN} px au moins "
                              "sur le plus petit côté)")
    elif largeur is not None and min(largeur, hauteur) < COTE_CONSEILLE:
        groupe.avertissements.append(f"ligne {n} : {ligne.fichier} mesure {largeur} × {hauteur} px : photo un peu "
                                     f"petite, le zoom sera moins net ({COTE_CONSEILLE} px conseillés) ; envoyée "
                                     "telle quelle, jamais agrandie")
    ligne.empreinte = empreinte(ligne.chemin)
    if ligne.remplace:
        ancien = photos / ligne.dossier / ligne.remplace
        if ligne.remplace == ligne.fichier or "/" in ligne.remplace or "\\" in ligne.remplace:
            groupe.erreurs.append(f"ligne {n} : remplace « {ligne.remplace} » invalide")
        elif not ancien.is_file():
            groupe.erreurs.append(f"ligne {n} : la photo à remplacer {ancien} est introuvable (elle sert à la "
                                  "reconnaître sur le site)")
        else:
            ligne.empreinte_remplacee = empreinte(ancien)


# ------------------------------------------------------------------------------------------- client HTTP

class Client:
    """Session d'administration en mémoire : jeton d'accès, cookie de rafraîchissement. Rien n'est écrit."""

    def __init__(self, site: str, dormir=time.sleep, afficher=print, delai_reseau: float = 60):
        self.site = site.rstrip("/")
        partie = urllib.parse.urlsplit(self.site)
        self.origine = f"{partie.scheme}://{partie.netloc}"
        self.dormir, self.afficher, self.delai = dormir, afficher, delai_reseau
        self._jeton: str | None = None
        self._cookies: dict[str, str] = {}
        self._ouvreur = urllib.request.build_opener(urllib.request.HTTPHandler, urllib.request.HTTPSHandler)

    # -- requêtes

    def _envoyer(self, methode: str, chemin: str, corps: bytes | None = None, type_corps: str | None = None,
                 authentifie: bool = True, avec_cookie: bool = False) -> tuple[int, dict, bytes]:
        entetes = {"Accept": "application/json"}
        if type_corps:
            entetes["Content-Type"] = type_corps
        if authentifie and self._jeton:
            entetes["Authorization"] = "Bearer " + self._jeton
        if avec_cookie:
            entetes["Origin"] = self.origine
            if self._cookies:
                entetes["Cookie"] = "; ".join(f"{k}={v}" for k, v in self._cookies.items())
        requete = urllib.request.Request(self.site + chemin, data=corps, method=methode, headers=entetes)
        try:
            with self._ouvreur.open(requete, timeout=self.delai) as reponse:
                statut, en_tetes, contenu = reponse.status, reponse.headers, reponse.read()
        except urllib.error.HTTPError as e:
            statut, en_tetes, contenu = e.code, e.headers, e.read()
        for valeur in en_tetes.get_all("Set-Cookie") or []:
            nom, _, reste = valeur.partition("=")
            jeton = reste.split(";", 1)[0]
            if jeton and "max-age=0" not in valeur.lower():
                self._cookies[nom.strip()] = jeton
            else:
                self._cookies.pop(nom.strip(), None)
        return statut, dict(en_tetes.items()), contenu

    def appel(self, methode: str, chemin: str, corps: bytes | None = None, type_corps: str | None = None):
        """Appel authentifié : 429 → attente du délai indiqué ; 401 → un renouvellement de session ; réseau → essais."""
        essais_429 = essais_reseau = 0
        renouvele = False
        while True:
            try:
                statut, entetes, contenu = self._envoyer(methode, chemin, corps, type_corps)
            except (urllib.error.URLError, http.client.HTTPException, ConnectionError, TimeoutError, OSError) as e:
                essais_reseau += 1
                if essais_reseau > ESSAIS_RESEAU:
                    raise ArretEnvoi(f"réseau indisponible ({raison_reseau(e)}) : relancez plus tard, rien ne sera "
                                     "envoyé en double")
                attente = 5 * essais_reseau
                self.afficher(f"  réseau : {raison_reseau(e)} ; nouvel essai dans {attente} s")
                self.dormir(attente)
                continue
            if statut == 429:
                essais_429 += 1
                if essais_429 > ESSAIS_429:
                    raise ArretEnvoi("le site refuse encore après plusieurs attentes (429) : relancez plus tard")
                attente = delai_reessai(entetes, essais_429)
                self.afficher(f"  limite de débit atteinte (429) : attente de {attente} s, comme demandé")
                self.dormir(attente)
                continue
            if statut == 401 and not renouvele:
                renouvele = True
                self.renouveler()
                continue
            if statut == 401:
                raise ArretEnvoi("session refusée après renouvellement : relancez le script")
            if statut >= 400:
                raise erreur_api(statut, contenu)
            return json.loads(contenu) if contenu else None

    # -- session

    def connecter(self, email: str, mot_de_passe: str, demander_code) -> None:
        corps = json.dumps({"email": email, "motDePasse": mot_de_passe}).encode()
        reponse = self._sans_session("POST", "/api/auth/connexion", corps)
        if "jetonAcces" not in reponse:
            etape = reponse.get("etape")
            if etape == "ENROLEMENT_REQUIS":
                raise ArretEnvoi("ce compte n'a pas encore de double authentification : activez-la d'abord dans le "
                                 "navigateur")
            if etape != "CODE_REQUIS":
                raise ArretEnvoi(f"étape de connexion inattendue : {etape}")
            code = demander_code().strip().replace(" ", "")
            cle = "code" if len(code) <= 8 else "codeSecours"
            corps = json.dumps({"jetonEtape": reponse["jetonEtape"], cle: code}).encode()
            reponse = self._sans_session("POST", "/api/auth/second-facteur/verifier", corps)
            if "jetonAcces" not in reponse:
                raise ArretEnvoi("le site demande de confirmer les codes de secours : faites-le dans le navigateur")
        self._jeton = reponse["jetonAcces"]

    def _sans_session(self, methode: str, chemin: str, corps: bytes) -> dict:
        essais = 0
        while True:
            statut, entetes, contenu = self._envoyer(methode, chemin, corps, "application/json", authentifie=False,
                                                     avec_cookie=True)
            if statut == 429 and essais < ESSAIS_429:
                essais += 1
                attente = delai_reessai(entetes, essais)
                self.afficher(f"  limite de débit atteinte (429) : attente de {attente} s, comme demandé")
                self.dormir(attente)
                continue
            if statut >= 400:
                e = erreur_api(statut, contenu)
                raise ArretEnvoi(f"connexion refusée ({e.statut} {e.code}) : {e.detail}")
            return json.loads(contenu) if contenu else {}

    def renouveler(self) -> None:
        if not self._cookies:
            raise ArretEnvoi("session expirée et aucun cookie de renouvellement : relancez le script")
        statut, entetes, contenu = self._envoyer("POST", "/api/auth/rafraichir", b"", None, authentifie=False,
                                                 avec_cookie=True)
        if statut == 429:
            self.dormir(delai_reessai(entetes, 1))
            statut, entetes, contenu = self._envoyer("POST", "/api/auth/rafraichir", b"", None, authentifie=False,
                                                     avec_cookie=True)
        if statut != 200:
            raise ArretEnvoi(f"renouvellement de session refusé ({statut}) : relancez le script")
        self._jeton = json.loads(contenu)["jetonAcces"]
        self.afficher("  session renouvelée")

    def deconnecter(self) -> bool:
        if not self._jeton and not self._cookies:
            return True
        try:
            statut, _, _ = self._envoyer("POST", "/api/auth/deconnexion", b"", None, authentifie=False, avec_cookie=True)
            return statut in (200, 204)
        except (urllib.error.URLError, http.client.HTTPException, OSError):
            return False
        finally:
            self._jeton = None
            self._cookies.clear()

    # -- routes de l'administration

    def produit(self, reference: str) -> dict:
        return self.appel("GET", "/api/admin/produits/par-reference?valeur=" + urllib.parse.quote(reference))

    def medias(self, produit_id: int) -> list[dict]:
        return self.appel("GET", f"/api/admin/produits/{produit_id}/medias")["medias"]

    def envoyer_photo(self, produit_id: int, ligne: Ligne) -> list[dict]:
        separateur = uuid.uuid4().hex
        mime = lire_image(ligne.chemin)[0] or "application/octet-stream"
        nom = ligne.fichier.replace('"', "")
        corps = b"".join([
            f"--{separateur}\r\nContent-Disposition: form-data; name=\"textesAlternatifs\"\r\n"
            f"Content-Type: text/plain; charset=UTF-8\r\n\r\n".encode(), ligne.texte.strip().encode(), b"\r\n",
            f"--{separateur}\r\nContent-Disposition: form-data; name=\"fichiers\"; filename=\"{nom}\"\r\n"
            f"Content-Type: {mime}\r\n\r\n".encode(), ligne.chemin.read_bytes(), b"\r\n",
            f"--{separateur}--\r\n".encode()])
        return self.appel("POST", f"/api/admin/produits/{produit_id}/medias", corps,
                          "multipart/form-data; boundary=" + separateur)["medias"]

    def ordonner(self, produit_id: int, ids: list[int]) -> list[dict]:
        return self.appel("PUT", f"/api/admin/produits/{produit_id}/medias/ordre",
                          json.dumps({"ids": ids}).encode(), "application/json")["medias"]

    def rendre_principale(self, produit_id: int, media_id: int) -> list[dict]:
        return self.appel("PUT", f"/api/admin/produits/{produit_id}/medias/{media_id}/principal")["medias"]

    def supprimer(self, produit_id: int, media_id: int) -> list[dict]:
        return self.appel("DELETE", f"/api/admin/produits/{produit_id}/medias/{media_id}")["medias"]


def delai_reessai(entetes: dict, essai: int) -> int:
    valeur = next((v for k, v in entetes.items() if k.lower() == "retry-after"), None)
    if valeur and valeur.strip().isdigit():
        return max(1, int(valeur.strip()))
    return min(120, 10 * 2 ** (essai - 1))


def erreur_api(statut: int, contenu: bytes) -> ErreurApi:
    try:
        probleme = json.loads(contenu)
        return ErreurApi(statut, probleme.get("code") or "", probleme.get("detail") or probleme.get("title") or "")
    except (ValueError, AttributeError):
        return ErreurApi(statut, "", contenu[:200].decode("utf-8", "replace"))


def raison_reseau(e: Exception) -> str:
    return str(getattr(e, "reason", "") or e.__class__.__name__)


# ------------------------------------------------------------------------------------------- plan et exécution

@dataclass
class Resultat:
    dossier: str
    fichier: str
    resultat: str  # envoyée, remplacée, ignorée, refusée, à envoyer, à remplacer
    raison: str = ""


@dataclass
class Plan:
    groupe: Groupe
    produit: dict | None = None
    medias: list[dict] = field(default_factory=list)
    a_envoyer: list[Ligne] = field(default_factory=list)
    presentes: dict[str, int] = field(default_factory=dict)  # empreinte -> id du média
    remplacements: dict[str, int] = field(default_factory=dict)  # empreinte nouvelle -> id de l'ancien média
    hors_fichier: list[int] = field(default_factory=list)
    sans_empreinte: int = 0
    erreurs: list[str] = field(default_factory=list)

    @property
    def envoyable(self) -> bool:
        return self.produit is not None and not self.erreurs


def planifier(client: Client, groupe: Groupe) -> Plan:
    plan = Plan(groupe, erreurs=list(groupe.erreurs))
    try:
        plan.produit = client.produit(groupe.sku)
    except ErreurApi as e:
        plan.erreurs.append(f"produit introuvable pour « {groupe.sku} »" if e.statut == 404
                            else f"recherche du produit : {e.code} {e.detail}")
        return plan
    plan.medias = client.medias(plan.produit["id"])
    images = [m for m in plan.medias if m["type"] == "IMAGE"]
    par_empreinte = {m["empreinte"]: m for m in images if m.get("empreinte")}
    plan.sans_empreinte = sum(1 for m in images if not m.get("empreinte"))
    connus: set[int] = set()
    for ligne in groupe.lignes:
        if ligne.empreinte in par_empreinte:
            plan.presentes[ligne.empreinte] = par_empreinte[ligne.empreinte]["id"]
            connus.add(par_empreinte[ligne.empreinte]["id"])
        else:
            plan.a_envoyer.append(ligne)
        if ligne.remplace:
            ancien = par_empreinte.get(ligne.empreinte_remplacee)
            if ancien:
                plan.remplacements[ligne.empreinte] = ancien["id"]
                connus.add(ancien["id"])
            elif ligne.empreinte not in par_empreinte:
                plan.erreurs.append(f"{ligne.fichier} : la photo à remplacer ({ligne.remplace}) n'est pas sur le "
                                    "produit ; ajoutez la ligne sans « remplace » si c'est voulu")
    plan.hors_fichier = [m["id"] for m in plan.medias if m["id"] not in connus]
    maximum = len(images) + len(plan.a_envoyer)
    if maximum > MAX_PAR_PRODUIT:
        plan.erreurs.append(f"{len(images)} image(s) déjà sur le produit + {len(plan.a_envoyer)} à envoyer : "
                            f"{MAX_PAR_PRODUIT} au plus (les remplacées ne partent qu'après)")
    return plan


def afficher_plan(plan: Plan, afficher) -> None:
    g = plan.groupe
    if plan.produit:
        p = plan.produit
        afficher(f"\n■ {g.dossier} → produit {p['id']} « {p['nom']} » ({p['slug']}, "
                 f"{'publié' if p['actif'] else 'brouillon'})")
    else:
        afficher(f"\n■ {g.dossier} → produit non trouvé (« {g.sku} »)")
    for ligne in g.lignes:
        if ligne.empreinte in plan.presentes:
            action = "déjà présente"
        elif ligne.remplace and ligne.empreinte in plan.remplacements:
            action = f"à envoyer, remplace {ligne.remplace}"
        else:
            action = "à envoyer"
        principale = " (principale)" if ligne.ordre == 1 else ""
        afficher(f"  {ligne.ordre:>2}. {ligne.fichier}{principale} : {action}")
        afficher(f"      texte : {ligne.texte}")
    for avertissement in g.avertissements:
        afficher(f"  ⚠ {avertissement}")
    if plan.sans_empreinte:
        afficher(f"  ⚠ {plan.sans_empreinte} photo(s) déjà sur le produit sans empreinte (envoyées avant le script)")
    if plan.hors_fichier:
        afficher(f"  {len(plan.hors_fichier)} média(s) du produit absents du fichier : conservés, placés après")
    for erreur in plan.erreurs:
        afficher(f"  ✗ {erreur}")


def executer(client: Client, plan: Plan, resultats: list[Resultat], pause: float) -> None:
    g, pid = plan.groupe, plan.produit["id"]
    for ligne in g.lignes:
        if ligne.empreinte in plan.presentes:
            resultats.append(Resultat(g.dossier, ligne.fichier, "ignorée", "déjà présente sur le produit"))
    for ligne in plan.a_envoyer:
        try:
            client.envoyer_photo(pid, ligne)
            resultats.append(Resultat(g.dossier, ligne.fichier, "envoyée"))
        except ErreurApi as e:
            if e.code == "IMAGE_DEJA_PRESENTE":
                resultats.append(Resultat(g.dossier, ligne.fichier, "ignorée", "déjà présente sur le produit"))
            else:
                resultats.append(Resultat(g.dossier, ligne.fichier, "refusée", f"{e.statut} {e.code} {e.detail}".strip()))
        client.dormir(pause)
    try:
        ranger(client, plan, resultats)
    except ErreurApi as e:
        resultats.append(Resultat(g.dossier, "(ordre et photo principale)", "refusée",
                                  f"{e.statut} {e.code} {e.detail} ; aucune photo provisoire supprimée".strip()))


def ranger(client: Client, plan: Plan, resultats: list[Resultat]) -> None:
    """Ordre du fichier, photo principale, vérification, puis seulement suppression des photos remplacées."""
    g, pid = plan.groupe, plan.produit["id"]
    medias = client.medias(pid)
    par_empreinte = {m["empreinte"]: m for m in medias if m.get("empreinte")}
    principale_avant = next((m["id"] for m in plan.medias if m.get("principal")), None)
    voulus = [par_empreinte[l.empreinte]["id"] for l in g.lignes if l.empreinte in par_empreinte]
    a_retirer = {plan.remplacements[l.empreinte]: l for l in g.lignes
                 if l.empreinte in plan.remplacements and l.empreinte in par_empreinte}
    reste = [m["id"] for m in medias if m["id"] not in voulus and m["id"] not in a_retirer]
    ordre = voulus + list(a_retirer) + reste
    if [m["id"] for m in medias] != ordre:
        medias = client.ordonner(pid, ordre)
    # Photo principale : la nouvelle si elle remplace l'ancienne principale, sinon la photo n° 1 du fichier
    cible = None
    for ancien, ligne in a_retirer.items():
        if ancien == principale_avant:
            cible = par_empreinte[ligne.empreinte]["id"]
    premiere = g.lignes[0]
    if cible is None and premiere.empreinte in par_empreinte:
        cible = par_empreinte[premiere.empreinte]["id"]
    if cible is not None and not next((m["principal"] for m in medias if m["id"] == cible), False):
        medias = client.rendre_principale(pid, cible)
    # Vérification avant toute suppression
    medias = client.medias(pid)
    positions = [m["id"] for m in medias]
    principale_ok = cible is None or next((m["principal"] for m in medias if m["id"] == cible), False)
    if positions[:len(voulus)] != voulus or not principale_ok:
        for ancien, ligne in a_retirer.items():
            resultats.append(Resultat(g.dossier, ligne.remplace, "refusée", "ordre ou photo principale non conforme "
                                      "après envoi : la photo provisoire reste"))
        return
    for ancien, ligne in a_retirer.items():
        actuel = next((m for m in medias if m["id"] == ancien), None)
        if actuel is None or actuel.get("empreinte") != ligne.empreinte_remplacee:
            resultats.append(Resultat(g.dossier, ligne.remplace, "refusée", "photo provisoire introuvable ou modifiée : "
                                      "rien supprimé"))
            continue
        try:
            client.supprimer(pid, ancien)
            resultats.append(Resultat(g.dossier, ligne.remplace, "remplacée", f"par {ligne.fichier}"))
        except ErreurApi as e:
            resultats.append(Resultat(g.dossier, ligne.remplace, "refusée",
                                      f"suppression : {e.statut} {e.code} {e.detail} ; la photo provisoire reste".strip()))


def ecrire_rapport(chemin: Path, site: str, mode: str, resultats: list[Resultat], ignores: list[str]) -> None:
    compte = {k: sum(1 for r in resultats if r.resultat == k) for k in ("envoyée", "remplacée", "ignorée", "refusée")}
    lignes = [f"# Rapport d'envoi des photos ({mode})", "",
              f"- Site : {site}", f"- Date : {datetime.now().strftime('%d/%m/%Y %H:%M:%S')}",
              f"- Envoyées : {compte['envoyée']} · remplacées : {compte['remplacée']} · ignorées : {compte['ignorée']} · "
              f"refusées : {compte['refusée']}", "", "| Dossier | Fichier | Résultat | Raison |", "|---|---|---|---|"]
    lignes += [f"| {r.dossier} | {r.fichier} | {r.resultat} | {r.raison.replace('|', '/')} |" for r in resultats]
    if ignores:
        lignes += ["", "## Produits non traités", ""] + [f"- {i}" for i in ignores]
    chemin.write_text("\n".join(lignes) + "\n", encoding="utf-8")


# ------------------------------------------------------------------------------------------- programme

def verifier_site(site: str) -> str:
    partie = urllib.parse.urlsplit(site.strip())
    if partie.scheme not in ("http", "https") or not partie.hostname:
        raise ArretEnvoi(f"adresse du site invalide : {site}")
    if partie.scheme == "http" and partie.hostname not in HOTES_LOCAUX:
        raise ArretEnvoi("HTTPS obligatoire pour un site autre que localhost")
    return f"{partie.scheme}://{partie.netloc}"


def confirmer_envoi(site: str, saisie) -> None:
    """OUI obligatoire ; pour un site distant, l'adresse complète retapée à l'identique."""
    if saisie("Tapez OUI pour continuer : ").strip() != "OUI":
        raise ArretEnvoi("envoi annulé (confirmation non donnée)")
    if urllib.parse.urlsplit(site).hostname not in HOTES_LOCAUX:
        if saisie("Site distant : retapez son adresse complète : ").strip().rstrip("/") != site:
            raise ArretEnvoi("adresse différente : envoi annulé")


def main(argv=None, saisie=input, saisie_cachee=getpass.getpass, dormir=time.sleep, afficher=print) -> int:
    parseur = argparse.ArgumentParser(description="Envoi des photos de produits par l'API de l'administration.")
    parseur.add_argument("--site", required=True, help="ex. http://localhost:8088 ou https://www.exemple.sn")
    parseur.add_argument("--fichier", required=True, type=Path, help="fichier du lot (photos-lotN.csv)")
    parseur.add_argument("--photos", required=True, type=Path, help="dossier qui contient les sous-dossiers de photos")
    parseur.add_argument("--produit", help="ne traiter que ce dossier ou ce SKU (essai)")
    parseur.add_argument("--envoyer", action="store_true", help="envoyer vraiment (sinon : simulation)")
    parseur.add_argument("--ajouter-malgre-anciennes", action="store_true",
                         help="proposer d'ajouter les photos aux produits qui en ont déjà sans empreinte (confirmation "
                              "produit par produit)")
    parseur.add_argument("--pause", type=float, default=2.0, help="secondes entre deux photos (défaut 2)")
    parseur.add_argument("--rapport", type=Path, help="chemin du rapport (défaut : à côté du fichier du lot)")
    args = parseur.parse_args(argv)
    mode = "envoi" if args.envoyer else "simulation"
    client = None
    resultats: list[Resultat] = []
    ignores: list[str] = []
    try:
        site = verifier_site(args.site)
        groupes, erreurs = lire_fichier_lot(args.fichier, args.photos)
        for erreur in erreurs:
            afficher(f"✗ {erreur}")
        if args.produit:
            groupes = [g for g in groupes if args.produit.lower() in (g.dossier.lower(), g.sku.lower())]
            if not groupes:
                raise ArretEnvoi(f"aucun dossier ni SKU « {args.produit} » dans {args.fichier}")
        if not groupes:
            raise ArretEnvoi("aucune photo à traiter")
        afficher(f"Site : {site} · mode : {mode.upper()} · {len(groupes)} produit(s), "
                 f"{sum(len(g.lignes) for g in groupes)} photo(s) dans le fichier")
        client = Client(site, dormir=dormir, afficher=afficher)
        email = saisie("E-mail du compte d'administration : ").strip()
        mot_de_passe = saisie_cachee("Mot de passe (rien ne s'affiche) : ")
        client.connecter(email, mot_de_passe, lambda: saisie_cachee("Code à 6 chiffres (rien ne s'affiche) : "))
        del mot_de_passe
        afficher("Connecté.")
        plans = []
        for groupe in groupes:
            plan = planifier(client, groupe)
            afficher_plan(plan, afficher)
            plans.append(plan)
        a_faire = []
        for plan in plans:
            if not plan.envoyable:
                ignores.append(f"{plan.groupe.dossier} : " + " ; ".join(plan.erreurs))
                for ligne in plan.groupe.lignes:
                    resultats.append(Resultat(plan.groupe.dossier, ligne.fichier, "refusée", "voir l'aperçu : "
                                              + " ; ".join(plan.erreurs)))
            elif plan.sans_empreinte and (plan.a_envoyer or plan.remplacements):
                if args.envoyer and args.ajouter_malgre_anciennes and saisie(
                        f"\n{plan.groupe.dossier} a déjà {plan.sans_empreinte} photo(s) sans empreinte. Ajouter "
                        "quand même ? Tapez OUI pour ce produit : ").strip() == "OUI":
                    a_faire.append(plan)
                else:
                    ignores.append(f"{plan.groupe.dossier} : photos déjà présentes sans empreinte (option "
                                   "--ajouter-malgre-anciennes pour ajouter quand même)")
                    for ligne in plan.a_envoyer:
                        resultats.append(Resultat(plan.groupe.dossier, ligne.fichier, "ignorée",
                                                  "produit qui a déjà des photos sans empreinte"))
            else:
                a_faire.append(plan)
        photos = sum(len(p.a_envoyer) for p in a_faire)
        remplacements = sum(len(p.remplacements) for p in a_faire)
        afficher(f"\nÀ faire : {photos} photo(s) à envoyer, {remplacements} remplacement(s), sur "
                 f"{len(a_faire)} produit(s) ; {len(ignores)} produit(s) non traité(s).")
        if not args.envoyer:
            for plan in a_faire:
                for ligne in plan.a_envoyer:
                    resultats.append(Resultat(plan.groupe.dossier, ligne.fichier, "à envoyer"))
                for ligne in plan.groupe.lignes:
                    if ligne.empreinte in plan.presentes:
                        resultats.append(Resultat(plan.groupe.dossier, ligne.fichier, "ignorée", "déjà présente"))
            afficher("SIMULATION : rien n'a été envoyé. Ajoutez --envoyer pour envoyer.")
        elif a_faire:
            afficher(f"\nVous allez modifier les photos de {len(a_faire)} produit(s) sur {site} "
                     f"({photos} photo(s) à envoyer).")
            confirmer_envoi(site, saisie)
            for plan in a_faire:
                afficher(f"\n■ {plan.groupe.dossier}")
                debut = len(resultats)
                executer(client, plan, resultats, args.pause)
                for r in resultats[debut:]:
                    afficher(f"  {r.fichier} : {r.resultat}" + (f" ({r.raison})" if r.raison else ""))
        return 0 if not any(r.resultat == "refusée" for r in resultats) else 1
    except ArretEnvoi as e:
        afficher(f"\nARRÊT : {e}")
        ignores.append(f"arrêt : {e}")
        return 2
    except KeyboardInterrupt:
        afficher("\nARRÊT demandé (Ctrl+C).")
        ignores.append("arrêt demandé (Ctrl+C)")
        return 130
    finally:
        if client is not None:
            afficher("Session fermée." if client.deconnecter() else "Session : fermeture non confirmée par le site "
                     "(elle expirera seule).")
        if resultats or ignores:
            chemin = args.rapport or args.fichier.with_name(
                f"rapport-{mode}-{args.fichier.stem}-{datetime.now().strftime('%Y%m%d-%H%M%S')}.md")
            ecrire_rapport(chemin, args.site, mode, resultats, ignores)
            afficher(f"Rapport : {chemin}")


if __name__ == "__main__":
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    sys.exit(main())
