#!/usr/bin/env python3
"""Envoi des photos par script, contre un faux serveur local (aucun accès au vrai site, aucune attente réelle)."""
import hashlib
import importlib.util
import json
import re
import shutil
import struct
import tempfile
import threading
import unittest
import zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

SPEC = importlib.util.spec_from_file_location("envoyer_photos", Path(__file__).with_name("envoyer_photos.py"))
E = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(E)

EMAIL, MOT_DE_PASSE, CODE = "equipe@exemple.sn", "Mot-de-passe-tres-secret-42", "246810"
COOKIE = "em_jeton_rafraichissement"


def png(largeur: int, hauteur: int, graine: int) -> bytes:
    """PNG valide et unique (la graine change le contenu)."""
    def morceau(nature: bytes, donnees: bytes) -> bytes:
        return struct.pack(">I", len(donnees)) + nature + donnees + struct.pack(">I", zlib.crc32(nature + donnees))
    brut = b"".join(b"\x00" + bytes([graine % 256]) * largeur for _ in range(hauteur))
    return (b"\x89PNG\r\n\x1a\n" + morceau(b"IHDR", struct.pack(">IIBBBBB", largeur, hauteur, 8, 0, 0, 0, 0))
            + morceau(b"IDAT", zlib.compress(brut)) + morceau(b"IEND", b""))


class FauxSite:
    """Imite les routes utilisées : connexion avec code, renouvellement, médias, ordre, principale, suppression."""

    def __init__(self):
        self.verrou = threading.Lock()
        self.produits = {}
        self.medias = {}
        self.suivant = 1000
        self.jetons_valides = set()
        self.cookie_valide = None
        self.journal = []
        self.connexions = self.renouvellements = self.deconnexions = 0
        self.envois_recus = 0
        # Pannes à provoquer
        self.expirer_apres_appels = None
        self.reponses_429 = {}          # n° d'envoi -> Retry-After
        self.coupures = set()           # n° d'envoi où la connexion est coupée sans réponse
        self.echec_suppression = False
        self.echec_ordre = False
        self.ordre_ignore = False       # répond 200 sans appliquer l'ordre
        self.sans_code = False          # contrôles de connexion coupés (essais en local) : session dès le mot de passe
        self.appels_admin = 0
        self.serveur = ThreadingHTTPServer(("127.0.0.1", 0), self._gestionnaire())
        self.site = f"http://127.0.0.1:{self.serveur.server_address[1]}"
        threading.Thread(target=self.serveur.serve_forever, daemon=True).start()

    def arreter(self):
        self.serveur.shutdown()
        self.serveur.server_close()

    def produit(self, id_, slug, skus, medias=()):
        self.produits[id_] = {"id": id_, "slug": slug, "nom": slug.replace("-", " "), "actif": False, "skus": skus}
        self.medias[id_] = []
        for m in medias:
            self._ajouter(id_, m)

    def _ajouter(self, pid, empreinte):
        self.suivant += 1
        liste = self.medias[pid]
        liste.append({"id": self.suivant, "type": "IMAGE", "empreinte": empreinte, "position": len(liste),
                      "principal": not any(m["principal"] for m in liste), "texteAlternatif": "x"})
        return self.suivant

    def empreintes(self, pid):
        return [m["empreinte"] for m in self.medias[pid]]

    def principale(self, pid):
        return next(m["empreinte"] for m in self.medias[pid] if m["principal"])

    def _gestionnaire(site):
        class Gestionnaire(BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def _corps(self):
                longueur = int(self.headers.get("Content-Length") or 0)
                return self.rfile.read(longueur) if longueur else b""

            def _repondre(self, statut, corps=None, entetes=()):
                contenu = json.dumps(corps).encode() if corps is not None else b""
                self.send_response(statut)
                for k, v in entetes:
                    self.send_header(k, v)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(contenu)))
                self.end_headers()
                self.wfile.write(contenu)

            def _probleme(self, statut, code, detail, entetes=()):
                self._repondre(statut, {"status": statut, "code": code, "detail": detail}, entetes)

            def _traiter(self, methode):
                corps = self._corps()
                url = urlsplit(self.path)
                site.journal.append((methode, url.path, dict(self.headers), corps))
                with site.verrou:
                    self._router(methode, url, corps)

            def do_GET(self):
                self._traiter("GET")

            def do_POST(self):
                self._traiter("POST")

            def do_PUT(self):
                self._traiter("PUT")

            def do_DELETE(self):
                self._traiter("DELETE")

            def _router(self, methode, url, corps):
                chemin = url.path
                if chemin == "/api/auth/connexion":
                    site.connexions += 1
                    donnees = json.loads(corps)
                    if donnees != {"email": EMAIL, "motDePasse": MOT_DE_PASSE}:
                        return self._probleme(401, "IDENTIFIANTS_INVALIDES", "refusé")
                    if site.sans_code:
                        return self._session()
                    return self._repondre(200, {"etape": "CODE_REQUIS", "jetonEtape": "etape-1"})
                if chemin == "/api/auth/second-facteur/verifier":
                    donnees = json.loads(corps)
                    if donnees.get("jetonEtape") != "etape-1" or donnees.get("code") != CODE:
                        return self._probleme(401, "CODE_INVALIDE", "refusé")
                    return self._session()
                if chemin == "/api/auth/rafraichir":
                    site.renouvellements += 1
                    if self.headers.get("Origin") != site.site or f"{COOKIE}={site.cookie_valide}" not in (
                            self.headers.get("Cookie") or ""):
                        return self._probleme(401, "SESSION_INVALIDE", "refusé")
                    return self._session()
                if chemin == "/api/auth/deconnexion":
                    site.deconnexions += 1
                    site.cookie_valide = None
                    site.jetons_valides.clear()
                    self.send_response(204)
                    self.send_header("Set-Cookie", f"{COOKIE}=; Path=/api/auth; Max-Age=0")
                    self.end_headers()
                    return None
                if not chemin.startswith("/api/admin/"):
                    return self._probleme(404, "", "inconnu")
                jeton = (self.headers.get("Authorization") or "").removeprefix("Bearer ")
                site.appels_admin += 1
                if site.expirer_apres_appels is not None and site.appels_admin > site.expirer_apres_appels:
                    site.expirer_apres_appels = None
                    site.jetons_valides.discard(jeton)
                if jeton not in site.jetons_valides:
                    return self._probleme(401, "", "jeton expiré")
                if chemin == "/api/admin/produits/par-reference":
                    valeur = parse_qs(url.query)["valeur"][0].lower()
                    for p in site.produits.values():
                        if valeur == p["slug"] or valeur in (s.lower() for s in p["skus"]):
                            return self._repondre(200, {**p, "trouvePar": "SKU"})
                    return self._probleme(404, "", "Produit introuvable")
                m = re.fullmatch(r"/api/admin/produits/(\d+)/medias(?:/(ordre|\d+)(?:/(principal))?)?", chemin)
                if not m:
                    return self._probleme(404, "", "inconnu")
                pid, suite, principal = int(m.group(1)), m.group(2), m.group(3)
                liste = site.medias[pid]
                if methode == "GET" and not suite:
                    return self._liste(pid)
                if methode == "POST" and not suite:
                    site.envois_recus += 1
                    n = site.envois_recus
                    if n in site.coupures:
                        self.close_connection = True
                        self.connection.shutdown(2)
                        return None
                    if n in site.reponses_429:
                        return self._probleme(429, "TROP_DE_REQUETES", "patientez",
                                              [("Retry-After", str(site.reponses_429[n]))])
                    fichier = re.search(rb'name="fichiers"; filename="[^"]*"\r\nContent-Type: [^\r]+\r\n\r\n(.*)\r\n--',
                                        corps, re.S).group(1)
                    empreinte = hashlib.sha256(fichier).hexdigest()
                    if empreinte in site.empreintes(pid):
                        return self._probleme(409, "IMAGE_DEJA_PRESENTE", "déjà présent")
                    site._ajouter(pid, empreinte)
                    return self._liste(pid, 201)
                if methode == "PUT" and suite == "ordre":
                    if site.echec_ordre:
                        return self._probleme(500, "", "panne")
                    ids = json.loads(corps)["ids"]
                    if site.ordre_ignore:
                        return self._liste(pid)
                    if sorted(ids) != sorted(x["id"] for x in liste):
                        return self._probleme(422, "ORDRE_INCOMPLET", "incomplet")
                    liste.sort(key=lambda x: ids.index(x["id"]))
                    for i, x in enumerate(liste):
                        x["position"] = i
                    return self._liste(pid)
                if methode == "PUT" and principal:
                    for x in liste:
                        x["principal"] = x["id"] == int(suite)
                    return self._liste(pid)
                if methode == "DELETE" and suite:
                    if site.echec_suppression:
                        return self._probleme(503, "STOCKAGE_INDISPONIBLE", "panne")
                    retire = next(x for x in liste if x["id"] == int(suite))
                    liste.remove(retire)
                    for i, x in enumerate(liste):
                        x["position"] = i
                    if retire["principal"] and liste:
                        liste[0]["principal"] = True
                    return self._liste(pid)
                return self._probleme(405, "", "non géré")

            def _session(self):
                site.jetons_valides = {f"acces-{len(site.journal)}"}
                site.cookie_valide = f"rafraichissement-{len(site.journal)}"
                return self._repondre(200, {"jetonAcces": next(iter(site.jetons_valides)), "typeJeton": "Bearer"},
                                      [("Set-Cookie", f"{COOKIE}={site.cookie_valide}; Path=/api/auth; Secure; "
                                                      "HttpOnly; SameSite=Strict")])

            def _liste(self, pid, statut=200):
                return self._repondre(statut, {"medias": sorted(site.medias[pid], key=lambda x: x["position"])})
        return Gestionnaire


class EnvoiTest(unittest.TestCase):
    def setUp(self):
        self.site = FauxSite()
        self.addCleanup(self.site.arreter)
        self.dossier = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.dossier, True)
        self.photos = self.dossier / "pretes"
        self.attentes = []
        self.sorties = []
        self.site.produit(1, "split-a", ["SKU-A1", "SKU-A2"])
        self.site.produit(2, "split-b", ["SKU-B"])
        self.fichier = self.lot("lot.csv", [("A", "SKU-A1", "a-1-provisoire.jpg", 1, "Split A : unité intérieure de face"),
                                            ("A", "SKU-A1", "a-2-provisoire.jpg", 2, "Split A : unité extérieure"),
                                            ("A", "SKU-A1", "a-3-provisoire.jpg", 3, "Split A : télécommande"),
                                            ("B", "SKU-B", "b-1.jpg", 1, "Split B : unité intérieure")])

    # -- outils

    def photo(self, dossier, nom, largeur=800, hauteur=800):
        chemin = self.photos / dossier / nom
        chemin.parent.mkdir(parents=True, exist_ok=True)
        if not chemin.exists():
            chemin.write_bytes(png(largeur, hauteur, sum(nom.encode()) + len(nom) * 7))
        return hashlib.sha256(chemin.read_bytes()).hexdigest()

    def lot(self, nom, lignes, creer=True):
        texte = ["dossier;sku;fichier;ordre;texte_alternatif;remplace"]
        for ligne in lignes:
            dossier, sku, fichier, ordre, alt, *remplace = ligne
            if creer:
                self.photo(dossier, fichier)
            texte.append(f"{dossier};{sku};{fichier};{ordre};{alt};{remplace[0] if remplace else ''}")
        chemin = self.dossier / nom
        chemin.write_text("\n".join(texte) + "\n", encoding="utf-8")
        return chemin

    def lancer(self, *options, reponses=("OUI",), fichier=None, mot_de_passe=MOT_DE_PASSE):
        reponses = list(reponses)
        rapport = self.dossier / f"rapport-{len(self.sorties)}.md"
        code = E.main(["--site", self.site.site, "--fichier", str(fichier or self.fichier), "--photos", str(self.photos),
                       "--rapport", str(rapport), "--pause", "1", *options],
                      saisie=lambda invite: EMAIL if "E-mail" in invite else reponses.pop(0),
                      saisie_cachee=lambda invite: mot_de_passe if "Mot de passe" in invite else CODE,
                      dormir=self.attentes.append, afficher=self.sorties.append)
        self.rapport = rapport.read_text(encoding="utf-8") if rapport.exists() else ""
        return code

    def sans_secret(self):
        tout = self.rapport + "\n".join(map(str, self.sorties))
        for secret in (MOT_DE_PASSE, CODE, "acces-", "rafraichissement-"):
            self.assertNotIn(secret, tout)

    def envois(self):
        return [j for j in self.site.journal if j[0] == "POST" and j[1].endswith("/medias")]

    # -- scénarios

    def test_la_simulation_n_envoie_rien_et_ferme_la_session(self):
        self.assertEqual(self.lancer(reponses=()), 0)
        self.assertEqual(self.envois(), [])
        self.assertIn("à envoyer", self.rapport)
        self.assertEqual((self.site.connexions, self.site.deconnexions), (1, 1))
        self.assertTrue(any("SIMULATION" in s for s in self.sorties))
        self.sans_secret()

    def test_l_envoi_respecte_l_ordre_et_la_principale_puis_la_relance_ne_cree_aucun_doublon(self):
        self.assertEqual(self.lancer("--envoyer"), 0)
        attendues = [self.photo("A", f"a-{i}-provisoire.jpg") for i in (1, 2, 3)]
        self.assertEqual(self.site.empreintes(1), attendues)
        self.assertEqual(self.site.principale(1), attendues[0])
        self.assertEqual(len(self.site.empreintes(2)), 1)
        self.assertIn("Envoyées : 4", self.rapport)
        self.assertEqual(self.site.deconnexions, 1)
        self.assertTrue(all(a == 1 for a in self.attentes), "une pause entre chaque photo, rien d'autre")
        self.sans_secret()

        self.assertEqual(self.lancer("--envoyer"), 0)
        self.assertEqual(len(self.envois()), 4, "aucun nouvel envoi")
        self.assertEqual(self.site.empreintes(1), attendues)
        self.assertIn("Envoyées : 0", self.rapport)
        self.assertIn("ignorées : 4", self.rapport)

    def test_une_photo_de_700_px_est_envoyee_telle_quelle_avec_un_avertissement(self):
        empreinte = self.photo("B", "b-petite.jpg", 700, 700)
        lot = self.lot("petite.csv", [("B", "SKU-B", "b-petite.jpg", 1, "Split B : unité intérieure")])
        self.assertEqual(self.lancer("--envoyer", fichier=lot), 0)
        # Les octets reçus sont ceux du fichier : ni agrandi, ni réencodé
        self.assertEqual(self.site.empreintes(2), [empreinte])
        self.assertTrue(any("800 px conseillés" in str(s) for s in self.sorties))
        self.sans_secret()

    def test_sans_oui_rien_n_est_envoye(self):
        self.assertEqual(self.lancer("--envoyer", reponses=("oui",)), 2)
        self.assertEqual(self.envois(), [])
        self.assertEqual(self.site.deconnexions, 1)

    def test_un_site_distant_exige_l_adresse_retapee(self):
        def reponses(*valeurs):
            suite = iter(valeurs)
            return lambda invite: next(suite)
        E.confirmer_envoi("https://www.exemple.sn", reponses("OUI", "https://www.exemple.sn/"))
        with self.assertRaises(E.ArretEnvoi):
            E.confirmer_envoi("https://www.exemple.sn", reponses("OUI", "https://exemple.sn"))
        with self.assertRaises(E.ArretEnvoi):
            E.confirmer_envoi("https://www.exemple.sn", reponses("oui"))
        E.confirmer_envoi("http://localhost:8088", reponses("OUI"))
        with self.assertRaises(E.ArretEnvoi):
            E.verifier_site("http://www.exemple.sn")

    def test_un_seul_produit_pour_un_essai(self):
        self.assertEqual(self.lancer("--envoyer", "--produit", "sku-b"), 0)
        self.assertEqual(len(self.site.empreintes(2)), 1)
        self.assertEqual(self.site.empreintes(1), [])

    def test_session_expiree_renouvelee_en_memoire_sans_nouvelle_connexion(self):
        self.site.expirer_apres_appels = 4
        self.assertEqual(self.lancer("--envoyer"), 0)
        self.assertEqual(self.site.connexions, 1)
        self.assertEqual(self.site.renouvellements, 1)
        self.assertEqual(len(self.site.empreintes(1)), 3)
        renouvellement = next(j for j in self.site.journal if j[1] == "/api/auth/rafraichir")
        self.assertEqual(renouvellement[2]["Origin"], self.site.site)
        self.sans_secret()

    def test_une_reponse_429_fait_attendre_le_delai_indique_puis_reprend(self):
        self.site.reponses_429 = {2: 7}
        self.assertEqual(self.lancer("--envoyer"), 0)
        self.assertIn(7, self.attentes)
        self.assertEqual(len(self.site.empreintes(1)), 3)
        self.assertEqual(len(self.envois()), 5, "4 photos + 1 refus 429 renvoyé")

    def test_une_coupure_reseau_courte_est_reessayee(self):
        self.site.coupures = {2}
        self.assertEqual(self.lancer("--envoyer"), 0)
        self.assertEqual(len(self.site.empreintes(1)), 3)
        self.assertIn(5, self.attentes)

    def test_une_coupure_durable_arrete_proprement_et_la_relance_termine_sans_doublon(self):
        self.site.coupures = {2, 3, 4, 5}
        self.assertEqual(self.lancer("--envoyer"), 2)
        self.assertTrue(any("réseau indisponible" in s for s in self.sorties))
        self.assertEqual(len(self.site.empreintes(1)), 1)
        self.assertEqual(self.site.deconnexions, 1)
        self.assertIn("arrêt", self.rapport)
        self.site.coupures = set()
        self.assertEqual(self.lancer("--envoyer"), 0)
        self.assertEqual(len(self.site.empreintes(1)), 3)
        self.assertEqual(len(set(self.site.empreintes(1))), 3)

    def remplacer_deux_photos(self):
        """Photos provisoires envoyées, plus une photo ajoutée à la main ; puis les originales des n° 1 et 3."""
        self.assertEqual(self.lancer("--envoyer", "--produit", "A"), 0)
        self.site._ajouter(1, "f" * 64)
        self.provisoires = self.site.empreintes(1)[:3]
        return self.lot("lot-originales.csv", [
            ("A", "SKU-A1", "a-1.jpg", 1, "Split A : unité intérieure de face", "a-1-provisoire.jpg"),
            ("A", "SKU-A1", "a-2-provisoire.jpg", 2, "Split A : unité extérieure"),
            ("A", "SKU-A1", "a-3.jpg", 3, "Split A : télécommande", "a-3-provisoire.jpg")])

    def test_le_remplacement_met_l_originale_a_sa_place_principale_comprise_et_ne_supprime_que_la_provisoire(self):
        fichier = self.remplacer_deux_photos()
        self.assertEqual(self.lancer("--envoyer", fichier=fichier), 0)
        originales = [self.photo("A", "a-1.jpg"), self.provisoires[1], self.photo("A", "a-3.jpg")]
        self.assertEqual(self.site.empreintes(1), originales + ["f" * 64], "photo ajoutée à la main conservée")
        self.assertEqual(self.site.principale(1), originales[0])
        self.assertIn("remplacée", self.rapport)
        # Relancer : rien à envoyer, rien à supprimer
        self.assertEqual(self.lancer("--envoyer", fichier=fichier), 0)
        self.assertEqual(self.site.empreintes(1), originales + ["f" * 64])
        self.assertEqual([j for j in self.site.journal if j[0] == "DELETE"].__len__(), 2)

    def test_un_remplacement_en_echec_garde_la_photo_provisoire(self):
        fichier = self.remplacer_deux_photos()
        self.site.echec_suppression = True
        self.assertEqual(self.lancer("--envoyer", fichier=fichier), 1)
        self.assertIn(self.provisoires[0], self.site.empreintes(1))
        self.assertIn(self.provisoires[2], self.site.empreintes(1))
        self.assertIn("la photo provisoire reste", self.rapport)
        # La relance termine le remplacement, sans renvoyer les originales
        self.site.echec_suppression = False
        envois = len(self.envois())
        self.assertEqual(self.lancer("--envoyer", fichier=fichier), 0)
        self.assertEqual(len(self.envois()), envois)
        self.assertNotIn(self.provisoires[0], self.site.empreintes(1))

    def test_si_l_ordre_echoue_rien_n_est_supprime(self):
        fichier = self.remplacer_deux_photos()
        self.site.echec_ordre = True
        self.assertEqual(self.lancer("--envoyer", fichier=fichier), 1)
        self.assertEqual([j for j in self.site.journal if j[0] == "DELETE"], [])
        self.assertIn(self.provisoires[0], self.site.empreintes(1))

    def test_si_l_ordre_n_est_pas_applique_la_verification_empeche_toute_suppression(self):
        fichier = self.remplacer_deux_photos()
        self.site.ordre_ignore = True
        self.assertEqual(self.lancer("--envoyer", fichier=fichier), 1)
        self.assertEqual([j for j in self.site.journal if j[0] == "DELETE"], [])
        self.assertIn("non conforme", self.rapport)

    def test_un_produit_qui_a_des_photos_sans_empreinte_est_ignore_sauf_confirmation(self):
        self.site.medias[2].append({"id": 1, "type": "IMAGE", "empreinte": None, "position": 0, "principal": True})
        self.assertEqual(self.lancer("--envoyer"), 0)
        self.assertEqual(len(self.site.medias[2]), 1)
        self.assertIn("sans empreinte", self.rapport)
        self.assertEqual(self.lancer("--envoyer", "--ajouter-malgre-anciennes", reponses=("OUI", "OUI")), 0)
        self.assertEqual(len(self.site.medias[2]), 2)

    def test_sans_code_demande_par_le_serveur_aucun_code_n_est_demande(self):
        self.site.sans_code = True
        invites = []
        code = E.main(["--site", self.site.site, "--fichier", str(self.fichier), "--photos", str(self.photos),
                       "--rapport", str(self.dossier / "rapport-sans-code.md"), "--pause", "1", "--envoyer"],
                      saisie=lambda invite: EMAIL if "E-mail" in invite else "OUI",
                      saisie_cachee=lambda invite: invites.append(invite) or MOT_DE_PASSE,
                      dormir=self.attentes.append, afficher=self.sorties.append)
        self.assertEqual(code, 0)
        self.assertEqual(len(invites), 1, "seul le mot de passe est demandé")
        self.assertNotIn("/api/auth/second-facteur/verifier", [j[1] for j in self.site.journal])
        self.assertEqual(len(self.site.empreintes(1)), 3)
        self.assertEqual(self.site.deconnexions, 1)

    def test_un_mauvais_mot_de_passe_arrete_sans_rien_afficher_de_secret(self):
        self.assertEqual(self.lancer("--envoyer", mot_de_passe="faux-mot-de-passe-123"), 2)
        self.assertEqual(self.envois(), [])
        self.assertNotIn("faux-mot-de-passe-123", "\n".join(self.sorties) + self.rapport)


class FichierDuLotTest(unittest.TestCase):
    def setUp(self):
        self.dossier = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.dossier, True)
        (self.dossier / "P").mkdir()

    def lire(self, lignes, fichiers=()):
        for nom, contenu in fichiers:
            (self.dossier / "P" / nom).write_bytes(contenu)
        chemin = self.dossier / "lot.csv"
        chemin.write_text("dossier;sku;fichier;ordre;texte_alternatif;remplace\n" + "\n".join(lignes) + "\n",
                          encoding="utf-8")
        groupes, erreurs = E.lire_fichier_lot(chemin, self.dossier)
        return " | ".join(erreurs + [e for g in groupes for e in g.erreurs])

    def test_controles_des_lignes(self):
        bonne = ("a.png", png(800, 900, 1))
        self.assertEqual(self.lire(["P;SKU;a.png;1;Climatiseur vu de face;"], [bonne]), "")
        self.assertIn("introuvable", self.lire(["P;SKU;absent.png;1;Climatiseur vu de face;"]))
        self.assertIn("sans trou", self.lire(["P;SKU;a.png;1;Climatiseur vu de face;", "P;SKU;b.png;3;Climatiseur de dos;"],
                                             [bonne, ("b.png", png(800, 800, 2))]))
        self.assertIn("texte alternatif", self.lire(["P;SKU;a.png;1;;"], [bonne]))
        self.assertIn("texte alternatif", self.lire(["P;SKU;a.png;1;photo.png;"], [bonne]))
        self.assertIn("600 px", self.lire(["P;SKU;p.png;1;Climatiseur vu de face;"], [("p.png", png(599, 1200, 3))]))
        self.assertIn("ni JPEG", self.lire(["P;SKU;t.png;1;Climatiseur vu de face;"], [("t.png", b"pas une image")]))
        self.assertIn("5 Mo", self.lire(["P;SKU;g.png;1;Climatiseur vu de face;"],
                                        [("g.png", png(800, 800, 4) + b"\0" * (5 * 1024 * 1024))]))
        self.assertIn("même contenu", self.lire(["P;SKU;a.png;1;Climatiseur vu de face;", "P;SKU;c.png;2;Climatiseur de dos;"],
                                                [bonne, ("c.png", bonne[1])]))
        self.assertIn("à remplacer", self.lire(["P;SKU;a.png;1;Climatiseur vu de face;absente.png"], [bonne]))
        seize = [f"P;SKU;f{i}.png;{i};Climatiseur vue {i};" for i in range(1, 17)]
        self.assertIn("15 au plus", self.lire(seize, [(f"f{i}.png", png(800, 800, 10 + i)) for i in range(1, 17)]))

    def avertissements(self, largeur, hauteur, graine):
        (self.dossier / "P" / "p.png").write_bytes(png(largeur, hauteur, graine))
        chemin = self.dossier / "lot.csv"
        chemin.write_text("dossier;sku;fichier;ordre;texte_alternatif;remplace\nP;SKU;p.png;1;Climatiseur vu de face;\n",
                          encoding="utf-8")
        groupes, erreurs = E.lire_fichier_lot(chemin, self.dossier)
        return erreurs + groupes[0].erreurs, groupes[0].avertissements

    def test_photo_de_600_a_799_px_acceptee_avec_un_avertissement(self):
        erreurs, avertissements = self.avertissements(599, 1200, 31)
        self.assertIn("600 px au moins", " ".join(erreurs))
        for largeur, hauteur, graine in ((600, 1200, 32), (1200, 799, 33)):
            erreurs, avertissements = self.avertissements(largeur, hauteur, graine)
            self.assertEqual(erreurs, [])
            self.assertEqual(len(avertissements), 1)
            self.assertIn("800 px conseillés", avertissements[0])
            self.assertIn("jamais agrandie", avertissements[0])
        erreurs, avertissements = self.avertissements(800, 1200, 34)
        self.assertEqual((erreurs, avertissements), ([], []))

    def test_dimensions_jpeg_et_webp(self):
        jpeg = (b"\xff\xd8\xff\xe0\x00\x10JFIF\x00\x01\x01\x00\x00\x01\x00\x01\x00\x00"
                b"\xff\xc0\x00\x11\x08" + struct.pack(">HH", 900, 1200) + b"\x03\x01\x22\x00\x02\x11\x01\x03\x11\x01"
                b"\xff\xd9")
        webp = b"RIFF\x00\x00\x00\x00WEBPVP8X" + b"\x0a\x00\x00\x00" + b"\x00" * 4 + (1199).to_bytes(3, "little") \
            + (899).to_bytes(3, "little")
        for nom, contenu, attendu in (("j.jpg", jpeg, ("image/jpeg", 1200, 900)), ("w.webp", webp, ("image/webp", 1200, 900))):
            chemin = self.dossier / nom
            chemin.write_bytes(contenu)
            self.assertEqual(E.lire_image(chemin), attendu)


if __name__ == "__main__":
    unittest.main(verbosity=1)
