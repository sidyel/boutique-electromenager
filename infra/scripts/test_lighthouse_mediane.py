#!/usr/bin/env python3
"""Reprise d'un passage Lighthouse : une seule fois, et seulement quand l'outil plante."""
import contextlib
import importlib.util
import io
import subprocess
import unittest
from pathlib import Path
from unittest import mock

SPEC = importlib.util.spec_from_file_location("lighthouse_mediane", Path(__file__).with_name("lighthouse_mediane.py"))
MODULE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MODULE)


def resultat(code, erreur=""):
    return subprocess.CompletedProcess([], code, stdout="", stderr=erreur)


class SeoHorsIndexationTest(unittest.TestCase):
    @staticmethod
    def rapport(**notes):
        ids = ["is-crawlable", "meta-description", "canonical", "hreflang"]
        return {
            "categories": {"seo": {"auditRefs": [{"id": i, "weight": 1} for i in ids]}},
            "audits": {i: {"score": notes.get(i.replace("-", "_"), 1)} for i in ids},
        }

    def test_le_noindex_de_la_ci_n_abaisse_pas_le_score(self):
        self.assertEqual(MODULE.seo_hors_indexation(self.rapport(is_crawlable=0)), 100)

    def test_un_autre_defaut_est_vu(self):
        self.assertEqual(MODULE.seo_hors_indexation(self.rapport(is_crawlable=0, meta_description=0)), 67)

    def test_un_audit_non_applicable_est_ignore(self):
        self.assertEqual(MODULE.seo_hors_indexation(self.rapport(hreflang=None)), 100)


class RepriseTest(unittest.TestCase):
    def lancer(self, *resultats):
        with mock.patch.object(MODULE.subprocess, "run", side_effect=resultats) as execution,                 contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
            try:
                MODULE.executer_avec_reprise(["lighthouse"])
                reussi = True
            except subprocess.CalledProcessError:
                reussi = False
        return reussi, execution.call_count

    def test_passage_reussi_jamais_relance(self):
        self.assertEqual(self.lancer(resultat(0)), (True, 1))

    def test_chrome_qui_ne_demarre_pas_relance_une_fois(self):
        panne = resultat(1, "Error: waiting for dynamic debugging port in chrome-err.log")
        self.assertEqual(self.lancer(panne, resultat(0)), (True, 2))

    def test_trace_absente_relancee_une_fois(self):
        panne = resultat(1, "Something went wrong with recording the trace over your page load. (NO_NAVSTART)")
        self.assertEqual(self.lancer(panne, resultat(0)), (True, 2))

    def test_deux_plantages_de_suite_font_echouer(self):
        panne = resultat(1, "NO_NAVSTART")
        self.assertEqual(self.lancer(panne, panne, resultat(0)), (False, 2))

    def test_probleme_du_site_jamais_relance(self):
        for message in ("The page did not paint any content (NO_FCP)",
                        "Lighthouse was unable to reliably load the page (ERRORED_DOCUMENT_REQUEST)"):
            self.assertEqual(self.lancer(resultat(1, message), resultat(0)), (False, 1), message)

    def test_seuil_depasse_sans_aucun_nouveau_passage(self):
        page = {"nom": "accueil", "mediane": {"lcp_ms": 9000, "cls": 0, "poids_octets": 1, "performance": 100,
                                              "tbt_ms": 0, "machine": 1}}
        with mock.patch.object(MODULE.subprocess, "run") as execution:
            echecs, _ = MODULE.verdicts(page)
        self.assertEqual(len(echecs), 1)
        execution.assert_not_called()


if __name__ == "__main__":
    unittest.main()
