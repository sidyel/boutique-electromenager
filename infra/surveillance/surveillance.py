#!/usr/bin/env python3
"""Surveillance du serveur, indépendante de l'application (ADR 0014). Lancée toutes les 5 minutes par systemd.

  surveillance.py              un passage : contrôles, e-mail groupé des nouveautés, signal de vie
  surveillance.py essai        envoie un e-mail d'essai et un signal de vie
  surveillance.py medias       essai à blanc des fichiers Cloudinary orphelins, rapport par e-mail (mensuel)

Elle n'appelle ni le backend ni son service d'e-mail : elle lit Docker, le système et les journaux, et envoie ses
messages elle-même. Healthchecks.io prévient quand elle se tait, ou quand ses e-mails ne partent plus.
Configuration : <racine>/config/surveillance.env (modèle : surveillance.env.modele). Racine : BOUTIQUE_RACINE.
"""
from __future__ import annotations

import json
import os
import re
import shlex
import shutil
import smtplib
import ssl
import subprocess
import sys
import urllib.request
from dataclasses import dataclass
from datetime import datetime, timezone
from email.message import EmailMessage
from pathlib import Path

SERVICES = ("postgres", "redis", "redis-cache", "backend", "frontend", "nginx")
CERTIFICATS = ("site", "preprod")
# Déploiement en cours : conteneurs et site ne sont pas jugés. Au-delà, le verrou est considéré comme abandonné.
VERROU_MAXIMUM_S = 20 * 60
REDEMARRAGES_BOUCLE = 3
FENETRE_REDEMARRAGES_S = 30 * 60

LIGNE_ACCES = re.compile(r'\] "[A-Z]+ [^"]*" (\d{3}) ')
MARQUEUR = re.compile(r"ALERTE_[A-Z_]+")


@dataclass
class Probleme:
    cle: str
    titre: str
    detail: str = ""
    # Nombre de passages consécutifs avant d'alerter (évite les à-coups d'un instant)
    confirmations: int = 1
    # Un événement (ligne de journal) n'a pas de retour à la normale
    evenement: bool = False


# ------------------------------------------------------------------------------------------------ décisions

def decider(etat: dict, problemes: list[Probleme], maintenant: float, delai_min: float, rappel: float,
            non_verifies: tuple[str, ...] = ()) -> tuple[list[dict], list[dict], dict]:
    """Ce qu'il faut annoncer, ce qui est revenu à la normale, et l'état à garder si l'envoi réussit.

    - une seule annonce par problème, puis un rappel au plus tous les « rappel » secondes tant qu'il dure ;
    - jamais deux fois la même alerte à moins de « delai_min » secondes, même après un retour à la normale ;
    - retour à la normale après deux passages sans le problème, seulement s'il avait été annoncé ;
    - un événement répété est compté, et renvoyé au plus tous les « rappel » secondes.
    """
    nouvel_etat = {cle: dict(valeur) for cle, valeur in etat.items()}
    annonces, retours = [], []
    presents = {p.cle: p for p in problemes}

    for cle, probleme in presents.items():
        s = nouvel_etat.setdefault(cle, {"echecs": 0, "ok": 0, "actif": False, "annonce": False,
                                         "envoi": None, "attente": 0, "depuis": maintenant})
        s.update(titre=probleme.titre, detail=probleme.detail, evenement=probleme.evenement, ok=0)
        if probleme.evenement:
            s["attente"] += sum(1 for p in problemes if p.cle == cle)
            continue
        s["echecs"] += 1
        if not s["actif"] and s["echecs"] >= probleme.confirmations:
            s.update(actif=True, annonce=False, depuis=maintenant)
        if s["actif"]:
            seuil = rappel if s["annonce"] else delai_min
            if s["envoi"] is None or maintenant - s["envoi"] >= seuil:
                annonces.append({"cle": cle, **s, "rappel": s["annonce"]})
                s.update(annonce=True, envoi=maintenant)

    for cle, s in list(nouvel_etat.items()):
        if s.get("evenement"):
            if s["attente"] and (s["envoi"] is None or maintenant - s["envoi"] >= rappel):
                annonces.append({"cle": cle, **s, "rappel": False})
                s.update(envoi=maintenant, attente=0)
            elif not s["attente"] and s["envoi"] is not None and maintenant - s["envoi"] >= rappel:
                del nouvel_etat[cle]
            continue
        if cle in presents or cle.startswith(non_verifies or ("\0",)):
            continue
        s["echecs"] = 0
        if s["actif"]:
            s["ok"] += 1
            if s["ok"] >= 2:
                if s["annonce"]:
                    retours.append({"cle": cle, **s})
                s.update(actif=False, annonce=False)
        elif s["envoi"] is None or maintenant - s["envoi"] >= delai_min:
            del nouvel_etat[cle]
    return annonces, retours, nouvel_etat


# ------------------------------------------------------------------------------------------------- lectures

def codes_5xx(journal: str) -> tuple[int, int]:
    codes = [m.group(1) for m in map(LIGNE_ACCES.search, journal.splitlines()) if m]
    return sum(1 for c in codes if c.startswith("5")), len(codes)


def alertes_application(journal: str) -> list[tuple[str, str]]:
    """(repère de regroupement, message) pour chaque ligne marquée ALERTE_… du backend."""
    resultat = []
    for ligne in journal.splitlines():
        if "ALERTE_" not in ligne:
            continue
        try:
            message = str(json.loads(ligne).get("message", ""))
        except (ValueError, AttributeError):
            message = ligne
        trouve = MARQUEUR.search(message)
        if not trouve:
            continue
        message = message[trouve.start():][:300]
        marqueur = trouve.group(0)
        # « ALERTE_ADMIN Quota atteint : … » : regroupées par sujet ; les autres repères, par repère
        sujet = message[len(marqueur):].split(" : ")[0].strip() if marqueur == "ALERTE_ADMIN" else ""
        resultat.append((f"{marqueur} {sujet}".strip(), message))
    return resultat


def memoire_disponible(meminfo: str) -> float:
    valeurs = dict(re.findall(r"^(\w+):\s+(\d+)", meminfo, re.M))
    return 100 * int(valeurs["MemAvailable"]) / int(valeurs["MemTotal"])


def jours_restants(fin: str, maintenant: float) -> float:
    """« notAfter=Dec  7 12:00:00 2026 GMT » (openssl) en jours restants."""
    return (ssl.cert_time_to_seconds(fin.strip().removeprefix("notAfter=")) - maintenant) / 86400


def age_heures(horodatage: str, maintenant: float) -> float:
    instant = datetime.strptime(horodatage.strip(), "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=timezone.utc)
    return (maintenant - instant.timestamp()) / 3600


def credits_cloudinary(reponse: dict) -> tuple[float, float, float] | None:
    """(crédits utilisés, plafond, pourcentage) d'après la réponse de l'API « usage » ; None si elle n'en donne pas."""
    credits = reponse.get("credits") if isinstance(reponse, dict) else None
    if not isinstance(credits, dict):
        return None
    try:
        utilises, plafond = float(credits["usage"]), float(credits["limit"])
    except (KeyError, TypeError, ValueError):
        return None
    if plafond <= 0:
        return None
    pourcent = credits.get("used_percent")
    return utilises, plafond, float(pourcent) if isinstance(pourcent, (int, float)) else 100 * utilises / plafond


def lire_env(fichier: Path) -> dict:
    if not fichier.is_file():
        return {}
    lignes = fichier.read_text(encoding="utf-8").splitlines()
    return dict(l.split("=", 1) for l in (x.strip() for x in lignes) if l and not l.startswith("#") and "=" in l)


# ------------------------------------------------------------------------------------------------- contrôles

class Surveillance:
    def __init__(self, racine: Path, maintenant: float):
        self.racine = racine
        self.maintenant = maintenant
        self.prefixe = os.environ.get("PREFIXE_PROJET", "boutique")
        self.config = lire_env(racine / "config" / "surveillance.env")
        self.serveur = lire_env(racine / "config" / "serveur.env")
        self.environnements = [e for e in ("preprod", "prod") if (racine / "etat" / f"{e}.env").is_file()]
        self.dossier = racine / "etat" / "surveillance"
        self.memoire_etat = self.lire_json("memoire.json")

    def seuil(self, nom: str, defaut: float) -> float:
        return float(self.config.get(nom) or defaut)

    def lire_json(self, nom: str) -> dict:
        try:
            return json.loads((self.dossier / nom).read_text(encoding="utf-8"))
        except (OSError, ValueError):
            return {}

    def ecrire_json(self, nom: str, valeur: dict) -> None:
        self.dossier.mkdir(parents=True, exist_ok=True)
        provisoire = self.dossier / (nom + ".tmp")
        provisoire.write_text(json.dumps(valeur, ensure_ascii=False, indent=1), encoding="utf-8")
        provisoire.replace(self.dossier / nom)

    def commande(self, *arguments: str, entree: str | None = None) -> subprocess.CompletedProcess:
        return subprocess.run(arguments, input=entree, capture_output=True, text=True, encoding="utf-8",
                              errors="replace", timeout=60, env={**os.environ, "MSYS_NO_PATHCONV": "1"})

    def conteneur(self, environnement: str, service: str) -> str:
        return f"{self.prefixe}-{environnement}-{service}-1"

    def deploiement_en_cours(self) -> bool:
        verrou = self.racine / "etat" / "verrou"
        return verrou.is_dir() and self.maintenant - verrou.stat().st_mtime < VERROU_MAXIMUM_S

    def controler_conteneurs(self) -> list[Probleme]:
        noms = [self.conteneur(e, s) for e in self.environnements for s in SERVICES]
        noms.append(f"{self.prefixe}-frontal-frontal-1")
        problemes = []
        historique = self.memoire_etat.setdefault("redemarrages", {})
        for nom in noms:
            r = self.commande("docker", "inspect", "-f",
                              "{{.State.Status}} {{.RestartCount}} {{if .State.Health}}{{.State.Health.Status}}{{end}}", nom)
            if r.returncode != 0:
                if "No such" not in r.stderr:
                    raise RuntimeError(r.stderr.strip()[:200])
                problemes.append(Probleme(f"arret:{nom}", f"Conteneur absent : {nom}"))
                continue
            champs = r.stdout.split()
            statut, compte, sante = champs[0], int(champs[1]), champs[2] if len(champs) > 2 else ""
            releves = [x for x in historique.get(nom, []) if self.maintenant - x[0] < FENETRE_REDEMARRAGES_S]
            releves.append([self.maintenant, compte])
            historique[nom] = releves
            relances = compte - min(x[1] for x in releves)
            if statut == "restarting" or relances >= REDEMARRAGES_BOUCLE:
                problemes.append(Probleme(f"boucle:{nom}", f"Redémarrages en boucle : {nom}",
                                          f"{compte} redémarrages au total, état « {statut} »"))
            elif statut != "running":
                problemes.append(Probleme(f"arret:{nom}", f"Conteneur arrêté : {nom}", f"état « {statut} »"))
            elif sante == "unhealthy":
                problemes.append(Probleme(f"sante:{nom}", f"Conteneur en mauvaise santé : {nom}", confirmations=2))
        return problemes

    def controler_site(self) -> list[Probleme]:
        problemes = []
        domaine = self.serveur.get("DOMAINE", "")
        for environnement in self.environnements:
            hote = domaine if environnement == "prod" else f"preprod.{domaine}"
            for chemin in ("/", "/api/parametres"):
                r = self.commande("docker", "exec", self.conteneur(environnement, "nginx"), "wget", "-q", "-T", "20",
                                  "-O", "/dev/null", "--header", f"Host: {hote}", f"http://127.0.0.1{chemin}")
                if r.returncode != 0:
                    problemes.append(Probleme(f"site:{environnement}", f"Le site « {environnement} » ne répond pas",
                                              f"{chemin} en échec", confirmations=2))
                    break
        return problemes

    def controler_erreurs(self) -> list[Probleme]:
        problemes = []
        for environnement in self.environnements:
            r = self.commande("docker", "logs", "--since", "10m", self.conteneur(environnement, "nginx"))
            erreurs, total = codes_5xx(r.stdout)
            if erreurs >= self.seuil("SEUIL_5XX_NOMBRE", 10) and 100 * erreurs >= total * self.seuil("SEUIL_5XX_POURCENT", 5):
                problemes.append(Probleme(f"erreurs:{environnement}", f"Erreurs 5xx sur « {environnement} »",
                                          f"{erreurs} réponses sur {total} en 10 minutes"))
        return problemes

    def controler_application(self) -> list[Probleme]:
        depuis = self.memoire_etat.get("journaux_jusqu_a", self.maintenant - 600)
        borne = datetime.fromtimestamp(depuis, timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        problemes = []
        for environnement in self.environnements:
            r = self.commande("docker", "logs", "--since", borne, self.conteneur(environnement, "backend"))
            if r.returncode != 0:
                continue  # conteneur absent : déjà signalé
            for repere, message in alertes_application(r.stdout + r.stderr):
                problemes.append(Probleme(f"application:{environnement}:{repere}",
                                          f"Application « {environnement} » : {repere}", message, evenement=True))
        self.memoire_etat["journaux_jusqu_a"] = self.maintenant
        return problemes

    def controler_disque(self) -> list[Probleme]:
        usage = shutil.disk_usage(self.config.get("DISQUE_SURVEILLE") or "/")
        occupe = 100 * (usage.total - usage.free) / usage.total
        if occupe < self.seuil("SEUIL_DISQUE_POURCENT", 80):
            return []
        return [Probleme("disque", "Disque presque plein", f"{occupe:.0f} % occupés, {usage.free // 2**30} Go libres")]

    def controler_memoire(self) -> list[Probleme]:
        disponible = memoire_disponible(Path(self.config.get("MEMINFO") or "/proc/meminfo").read_text(encoding="utf-8"))
        if disponible >= self.seuil("SEUIL_MEMOIRE_DISPONIBLE_POURCENT", 10):
            return []
        return [Probleme("memoire", "Mémoire presque épuisée", f"{disponible:.0f} % disponibles", confirmations=2)]

    def controler_certificats(self) -> list[Probleme]:
        problemes = []
        for nom in CERTIFICATS:
            pem = self.commande("docker", "exec", f"{self.prefixe}-frontal-frontal-1", "cat",
                                f"/etc/letsencrypt/live/{nom}/fullchain.pem")
            if pem.returncode != 0:
                problemes.append(Probleme(f"certificat:{nom}", f"Certificat « {nom} » illisible", confirmations=2))
                continue
            fin = self.commande("openssl", "x509", "-noout", "-enddate", entree=pem.stdout)
            jours = jours_restants(fin.stdout, self.maintenant)
            if jours < self.seuil("SEUIL_CERTIFICAT_JOURS", 21):
                problemes.append(Probleme(f"certificat:{nom}", f"Certificat « {nom} » proche de l'expiration",
                                          f"{jours:.0f} jour(s) restant(s) : le renouvellement automatique ne fonctionne pas"))
        return problemes

    def interroger_cloudinary(self, url: str) -> dict:
        """API d'administration « usage » du compte (lecture seule). `url` : cloudinary://clé:secret@nom-du-compte."""
        m = re.fullmatch(r"cloudinary://([^:@/]+):([^@/]+)@([A-Za-z0-9_-]+)", url.strip())
        if not m:
            raise ValueError("CLOUDINARY_URL illisible")
        cle, secret, compte = m.groups()
        requete = urllib.request.Request(f"https://api.cloudinary.com/v1_1/{compte}/usage")
        import base64
        requete.add_header("Authorization", "Basic " + base64.b64encode(f"{cle}:{secret}".encode()).decode())
        with urllib.request.urlopen(requete, timeout=20) as reponse:
            return json.loads(reponse.read().decode("utf-8"))

    def controler_credits_cloudinary(self) -> list[Probleme]:
        """Crédits du mois du compte Cloudinary, PARTAGÉ par les deux boutiques (dossiers séparés) : alerte à 80 %.

        Interrogé au plus toutes les 6 h (l'API est limitée et la valeur bouge lentement) ; en cas d'échec, la dernière
        valeur connue sert, et seule une valeur vieille de plus de 48 h devient un problème.
        """
        url = ""
        for env in ("prod", "preprod"):
            url = lire_env(self.racine / "config" / f"{env}.env").get("CLOUDINARY_URL", "")
            if url:
                break
        if not url:
            return []
        etat = self.lire_json("cloudinary.json")
        if self.maintenant - float(etat.get("releve", 0)) >= 6 * 3600:
            try:
                lu = credits_cloudinary(self.interroger_cloudinary(url))
                if lu is None:
                    raise ValueError("réponse sans crédits")
                etat = {"releve": self.maintenant, "utilises": lu[0], "plafond": lu[1], "pourcent": lu[2]}
                self.ecrire_json("cloudinary.json", etat)
            except Exception as e:
                # Sans valeur connue, l'attente de 48 h court depuis le premier échec
                if not etat.get("depuis"):
                    etat = {**etat, "depuis": self.maintenant}
                    self.ecrire_json("cloudinary.json", etat)
                if self.maintenant - float(etat.get("releve") or etat["depuis"]) > 48 * 3600:
                    return [Probleme("cloudinary:lecture", "Crédits Cloudinary illisibles depuis plus de 48 h", str(e)[:200])]
        if not etat.get("releve"):
            return []
        if float(etat["pourcent"]) < self.seuil("SEUIL_CLOUDINARY_POURCENT", 80):
            return []
        return [Probleme("cloudinary:credits", "Crédits Cloudinary du mois presque épuisés",
                         f"{etat['pourcent']:.0f} % ({etat['utilises']:.1f} sur {etat['plafond']:.0f} crédits). Le compte est PARTAGÉ "
                         "par les deux boutiques : passer à l'offre payante ou réduire les transformations avant la fin du mois")]

    def sauvegardes_configurees(self) -> bool:
        return (self.racine / "config" / "sauvegarde.env").is_file()

    def controler_sauvegarde(self) -> list[Probleme]:
        if "prod" not in self.environnements:
            return []
        if not self.sauvegardes_configurees():
            return [Probleme("sauvegarde", "Aucune sauvegarde distante configurée", "config/sauvegarde.env absent")]
        temoin = self.racine / "etat" / "sauvegarde-prod.dernier"
        maximum = self.seuil("SEUIL_SAUVEGARDE_HEURES", 7)
        if not temoin.is_file():
            return [Probleme("sauvegarde", "Aucune sauvegarde distante n'a jamais réussi")]
        age = age_heures(temoin.read_text(encoding="utf-8"), self.maintenant)
        if age <= maximum:
            return []
        return [Probleme("sauvegarde", "Sauvegarde distante en retard", f"dernière réussie il y a {age:.0f} h")]

    def controler_minuteries(self) -> list[Probleme]:
        systemctl = shlex.split(os.environ.get("SURVEILLANCE_SYSTEMCTL", "systemctl"))
        unites = ["boutique-certificats", "boutique-medias"]
        if self.sauvegardes_configurees():
            unites.append("boutique-sauvegarde")
        problemes = []
        for unite in unites:
            if self.commande(*systemctl, "is-active", "--quiet", f"{unite}.timer").returncode != 0:
                problemes.append(Probleme(f"minuterie:{unite}", f"Minuterie arrêtée : {unite}.timer"))
            if self.commande(*systemctl, "is-failed", "--quiet", f"{unite}.service").returncode == 0:
                problemes.append(Probleme(f"tache:{unite}", f"Dernière exécution en échec : {unite}",
                                          f"voir « journalctl -u {unite} »"))
        return problemes

    def relever(self) -> tuple[list[Probleme], tuple[str, ...]]:
        controles = [("disque", self.controler_disque), ("memoire", self.controler_memoire),
                     ("sauvegarde", self.controler_sauvegarde), ("minuteries", self.controler_minuteries),
                     ("application", self.controler_application), ("certificats", self.controler_certificats),
                     ("cloudinary", self.controler_credits_cloudinary)]
        non_verifies: tuple[str, ...] = ()
        if self.deploiement_en_cours():
            non_verifies = ("arret:", "boucle:", "sante:", "site:", "erreurs:")
        else:
            controles += [("conteneurs", self.controler_conteneurs), ("site", self.controler_site),
                          ("erreurs", self.controler_erreurs)]
        problemes = []
        for nom, controle in controles:
            try:
                problemes += controle()
            except Exception as e:  # un contrôle en panne ne doit ni arrêter les autres, ni passer inaperçu
                problemes.append(Probleme(f"controle:{nom}", f"Contrôle « {nom} » impossible", str(e)[:200],
                                          confirmations=2))
        return problemes, non_verifies

    # ------------------------------------------------------------------------------------------ messages

    def envoyer(self, sujet: str, corps: str) -> bool:
        c = self.config
        try:
            message = EmailMessage()
            message["Subject"] = f"[{self.serveur.get('DOMAINE') or 'boutique'}] {sujet}"
            message["From"] = c["ALERTES_EXPEDITEUR"]
            message["To"] = c["ALERTES_DESTINATAIRE"]
            message.set_content(corps)
            with smtplib.SMTP(c["ALERTES_SMTP_HOTE"], int(c.get("ALERTES_SMTP_PORT") or 587), timeout=30) as smtp:
                if c.get("ALERTES_SMTP_STARTTLS", "oui") != "non":
                    smtp.starttls(context=ssl.create_default_context())
                if c.get("ALERTES_SMTP_UTILISATEUR"):
                    smtp.login(c["ALERTES_SMTP_UTILISATEUR"], c.get("ALERTES_SMTP_MOT_DE_PASSE", ""))
                smtp.send_message(message)
            return True
        except Exception as e:
            print(f"ERREUR : e-mail « {sujet} » non envoyé : {type(e).__name__} {e}", file=sys.stderr)
            return False

    def signal(self, cle: str, suffixe: str = "", corps: str = "") -> None:
        """Signal de vie Healthchecks.io. Seuls des noms de problèmes partent : jamais de ligne de journal."""
        url = self.config.get(cle)
        if not url:
            return
        try:
            requete = urllib.request.Request(url.rstrip("/") + suffixe, data=corps.encode() or None, method="POST")
            urllib.request.urlopen(requete, timeout=15).close()
        except Exception as e:
            print(f"ERREUR : signal « {cle} » non envoyé : {e}", file=sys.stderr)

    def passage(self) -> int:
        problemes, non_verifies = self.relever()
        annonces, retours, etat = decider(
            self.lire_json("problemes.json"), problemes, self.maintenant,
            self.seuil("DELAI_MINIMUM_MINUTES", 60) * 60, self.seuil("DELAI_RAPPEL_HEURES", 6) * 3600, non_verifies)
        reussi = True
        if annonces:
            reussi = self.envoyer(f"ALERTE : {len(annonces)} problème(s)", composer(annonces, self.maintenant))
        if reussi and retours:
            reussi = self.envoyer(f"Retour à la normale : {len(retours)} problème(s)", composer_retours(retours))
        # Envoi en échec : l'état n'avance pas, les mêmes messages repartiront au prochain passage
        if reussi:
            self.ecrire_json("problemes.json", etat)
        self.ecrire_json("memoire.json", self.memoire_etat)
        actifs = sorted({p.cle for p in problemes if not p.evenement})
        print(f"{len(actifs)} problème(s) en cours, {len(annonces)} annoncé(s), {len(retours)} résolu(s).")
        for p in problemes:
            print(f"  - {p.titre} {p.detail}".rstrip())
        if reussi:
            self.signal("PING_SURVEILLANCE", corps="\n".join(actifs))
        else:
            self.signal("PING_SURVEILLANCE", "/fail",
                        "E-mails d'alerte non envoyés. Problèmes :\n" + "\n".join(sorted({a["cle"].split(":ALERTE")[0] for a in annonces + retours})))
        return 0 if reussi else 1

    def essai(self) -> int:
        reussi = self.envoyer("Essai de la surveillance", "Cet e-mail confirme que les alertes du serveur partent.")
        self.signal("PING_SURVEILLANCE", "" if reussi else "/fail")
        print("E-mail d'essai envoyé." if reussi else "E-mail d'essai NON envoyé.")
        return 0 if reussi else 1

    def medias(self) -> int:
        self.signal("PING_MEDIAS", "/start")
        boutique = Path(__file__).resolve().parent.parent / "serveur" / "boutique.sh"
        r = subprocess.run([os.environ.get("BOUTIQUE_BASH", "bash"), boutique.as_posix(), "medias", "prod"], capture_output=True, text=True,
                           encoding="utf-8", errors="replace", timeout=1800)
        rapport = (r.stdout + ("" if r.returncode == 0 else r.stderr))[-20000:]
        reussi = self.envoyer("Rapport mensuel des médias orphelins" if r.returncode == 0
                              else "ÉCHEC de l'essai à blanc des médias",
                              "Essai à blanc : aucun fichier n'a été supprimé.\n\n" + rapport)
        ok = reussi and r.returncode == 0
        self.signal("PING_MEDIAS", "" if ok else "/fail")
        return 0 if ok else 1


def composer(annonces: list[dict], maintenant: float) -> str:
    lignes = []
    for a in annonces:
        suite = ""
        if a.get("evenement"):
            suite = f" ({a['attente']} fois depuis le dernier message)" if a["attente"] > 1 else ""
        elif a["rappel"]:
            suite = f" (toujours en cours depuis {(maintenant - a['depuis']) / 3600:.0f} h)"
        lignes.append(f"- {a['titre']}{suite}\n    {a['detail']}".rstrip())
    return "\n".join(lignes) + "\n\nDétails sur le serveur : journalctl -u boutique-surveillance\n"


def composer_retours(retours: list[dict]) -> str:
    return "Ces problèmes ne sont plus constatés :\n\n" + "\n".join(f"- {r['titre']}" for r in retours) + "\n"


def principal(arguments: list[str]) -> int:
    for flux in (sys.stdout, sys.stderr):
        flux.reconfigure(encoding="utf-8")
    racine = Path(os.environ.get("BOUTIQUE_RACINE", "/srv/boutique"))
    surveillance = Surveillance(racine, datetime.now(timezone.utc).timestamp())
    if not surveillance.config:
        print(f"ERREUR : {racine}/config/surveillance.env absent.", file=sys.stderr)
        return 1
    action = arguments[0] if arguments else "passage"
    if action not in ("passage", "essai", "medias"):
        print(__doc__, file=sys.stderr)
        return 2
    return getattr(surveillance, action)()


if __name__ == "__main__":
    sys.exit(principal(sys.argv[1:]))
