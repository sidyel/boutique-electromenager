#!/usr/bin/env python3
"""Décisions d'alerte et lectures de la surveillance. Aucun Docker ni réseau."""
import importlib.util
import sys
import unittest
from pathlib import Path

SPEC = importlib.util.spec_from_file_location("surveillance", Path(__file__).with_name("surveillance.py"))
S = importlib.util.module_from_spec(SPEC)
sys.modules["surveillance"] = S  # nécessaire aux « dataclass »
SPEC.loader.exec_module(S)

HEURE = 3600
DISQUE = S.Probleme("disque", "Disque presque plein")


class DecisionsTest(unittest.TestCase):
    def setUp(self):
        self.etat = {}

    def passage(self, minute, *problemes, non_verifies=()):
        annonces, retours, self.etat = S.decider(self.etat, list(problemes), minute * 60, HEURE, 6 * HEURE, non_verifies)
        return [a["cle"] for a in annonces], [r["cle"] for r in retours]

    def test_une_annonce_puis_silence_puis_rappel(self):
        self.assertEqual(self.passage(0, DISQUE), (["disque"], []))
        for minute in range(5, 6 * 60, 5):
            self.assertEqual(self.passage(minute, DISQUE), ([], []), minute)
        self.assertEqual(self.passage(6 * 60, DISQUE), (["disque"], []))

    def test_retour_a_la_normale_apres_deux_passages(self):
        self.passage(0, DISQUE)
        self.assertEqual(self.passage(5), ([], []))
        self.assertEqual(self.passage(10), ([], ["disque"]))
        self.assertEqual(self.passage(15), ([], []))

    def test_probleme_qui_clignote_pas_de_deluge(self):
        envois = 0
        for tour in range(12):  # présent deux passages, absent deux passages, pendant une heure
            annonces, _ = self.passage(tour * 5, *([DISQUE] if tour % 4 < 2 else []))
            envois += len(annonces)
        self.assertEqual(envois, 1)

    def test_meme_alerte_differee_apres_un_retour_pas_perdue(self):
        self.passage(0, DISQUE)
        self.passage(5)
        self.passage(10)
        self.assertEqual(self.passage(15, DISQUE), ([], []))
        self.assertEqual(self.passage(61, DISQUE), (["disque"], []))

    def test_confirmations(self):
        memoire = S.Probleme("memoire", "Mémoire", confirmations=2)
        self.assertEqual(self.passage(0, memoire), ([], []))
        self.assertEqual(self.passage(5), ([], []))
        self.assertEqual(self.passage(10, memoire), ([], []))
        self.assertEqual(self.passage(15, memoire), (["memoire"], []))

    def test_plusieurs_problemes_regroupes(self):
        autre = S.Probleme("sauvegarde", "Sauvegarde en retard")
        self.assertEqual(self.passage(0, DISQUE, autre), (["disque", "sauvegarde"], []))

    def test_pas_de_faux_retour_pendant_un_deploiement(self):
        arret = S.Probleme("arret:x", "Arrêté")
        self.passage(0, arret)
        for minute in (5, 10, 15):
            self.assertEqual(self.passage(minute, non_verifies=("arret:",)), ([], []))

    def test_evenements_comptes_et_sans_retour(self):
        quota = S.Probleme("application:prod:ALERTE_ADMIN Quota", "Quota", evenement=True)
        self.assertEqual(self.passage(0, quota), ([quota.cle], []))
        self.assertEqual(self.passage(5, quota, quota), ([], []))
        self.assertEqual(self.passage(10), ([], []))
        annonces, retours, _ = S.decider(self.etat, [], 6 * HEURE, HEURE, 6 * HEURE)
        self.assertEqual([(a["cle"], a["attente"]) for a in annonces], [(quota.cle, 2)])
        self.assertEqual(retours, [])


class LecturesTest(unittest.TestCase):
    def test_codes_5xx(self):
        journal = "\n".join([
            '1.2.3.4 [07/Dec/2026:10:00:00 +0000] "GET /" 200 10 "-" "x 500" rt=0.1 amont=200',
            '1.2.3.4 [07/Dec/2026:10:00:01 +0000] "GET /api/x" 502 0 "-" "x" rt=0.1 amont=502',
            '1.2.3.4 [07/Dec/2026:10:00:02 +0000] "POST /api/y" 500 0 "-" "x" rt=0.1 amont=500',
            "2026/12/07 10:00:03 [notice] démarrage"])
        self.assertEqual(S.codes_5xx(journal), (2, 3))

    def test_alertes_de_l_application(self):
        journal = "\n".join([
            '{"message":"ALERTE_ADMIN Quota d\'e-mails du jour atteint : 100 sur 100","log":{"level":"ERROR"}}',
            '{"message":"ALERTE_ADMIN Conversions publicitaires en échec : 12 envois"}',
            '{"message":"ALERTE_REDIS_PLEIN : OOM command not allowed"}',
            '{"message":"Commande créée"}',
            "texte libre ALERTE_JOURNAL : ligne non écrite"])
        self.assertEqual([r for r, _ in S.alertes_application(journal)],
                         ["ALERTE_ADMIN Quota d'e-mails du jour atteint", "ALERTE_ADMIN Conversions publicitaires en échec",
                          "ALERTE_REDIS_PLEIN", "ALERTE_JOURNAL"])

    def test_memoire_certificat_et_age(self):
        self.assertEqual(S.memoire_disponible("MemTotal:  8000 kB\nMemFree: 1 kB\nMemAvailable:  400 kB\n"), 5)
        fin = S.ssl.cert_time_to_seconds("Dec 17 12:00:00 2026 GMT")
        self.assertAlmostEqual(S.jours_restants("notAfter=Dec 17 12:00:00 2026 GMT\n", fin - 10 * 86400), 10)
        self.assertAlmostEqual(S.age_heures("2026-12-07T10:00:00Z\n", S.ssl.cert_time_to_seconds(
            "Dec  7 18:00:00 2026 GMT")), 8)


class CloudinaryTest(unittest.TestCase):
    def test_lecture_des_credits(self):
        self.assertEqual(S.credits_cloudinary({"credits": {"usage": 21.0, "limit": 25, "used_percent": 84.0}}), (21.0, 25.0, 84.0))
        self.assertAlmostEqual(S.credits_cloudinary({"credits": {"usage": 5, "limit": 25}})[2], 20.0)
        self.assertIsNone(S.credits_cloudinary({}))
        self.assertIsNone(S.credits_cloudinary({"credits": {"usage": "x", "limit": 25}}))
        self.assertIsNone(S.credits_cloudinary({"credits": {"usage": 1, "limit": 0}}))

    def surveillance(self, racine, maintenant, reponse):
        (racine / "config").mkdir(parents=True, exist_ok=True)
        (racine / "config" / "prod.env").write_text("CLOUDINARY_URL=cloudinary://cle:secret@compte\n", encoding="utf-8")
        s = S.Surveillance(racine, maintenant)
        s.interroger_cloudinary = reponse
        return s

    def test_alerte_a_80_pour_cent_une_lecture_toutes_les_6_heures(self):
        import tempfile
        appels = []
        with tempfile.TemporaryDirectory() as dossier:
            racine = Path(dossier)

            def haut(url):
                appels.append(url)
                return {"credits": {"usage": 21, "limit": 25, "used_percent": 84}}

            problemes = self.surveillance(racine, 1_000_000, haut).controler_credits_cloudinary()
            self.assertEqual([p.cle for p in problemes], ["cloudinary:credits"])
            self.assertIn("PARTAGÉ", problemes[0].detail)
            # Deux heures plus tard : la valeur gardée sert, sans nouvel appel
            self.surveillance(racine, 1_000_000 + 2 * HEURE, haut).controler_credits_cloudinary()
            self.assertEqual(len(appels), 1)
            # Sous le seuil : rien
            bas = lambda url: {"credits": {"usage": 5, "limit": 25, "used_percent": 20}}
            self.assertEqual(self.surveillance(racine, 1_000_000 + 7 * HEURE, bas).controler_credits_cloudinary(), [])

    def test_une_panne_de_l_api_ne_declenche_rien_avant_48_heures(self):
        import tempfile

        def panne(url):
            raise OSError("réseau")

        with tempfile.TemporaryDirectory() as dossier:
            racine = Path(dossier)
            self.assertEqual(self.surveillance(racine, 1_000_000, panne).controler_credits_cloudinary(), [])
            self.assertEqual(self.surveillance(racine, 1_000_000 + 40 * HEURE, panne).controler_credits_cloudinary(), [])
            # Plus de 48 h sans pouvoir lire : le problème est signalé
            self.assertEqual(self.surveillance(racine, 1_000_000 + 50 * HEURE, panne).controler_credits_cloudinary()[0].cle,
                             "cloudinary:lecture")

    def test_sans_url_cloudinary_rien_n_est_controle(self):
        import tempfile
        with tempfile.TemporaryDirectory() as dossier:
            self.assertEqual(S.Surveillance(Path(dossier), 1_000_000).controler_credits_cloudinary(), [])


if __name__ == "__main__":
    unittest.main()
