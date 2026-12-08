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


if __name__ == "__main__":
    unittest.main()
