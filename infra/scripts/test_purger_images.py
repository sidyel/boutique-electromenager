#!/usr/bin/env python3
"""Choix des versions d'images à supprimer. Aucun réseau."""
import importlib.util
import unittest
from pathlib import Path

SPEC = importlib.util.spec_from_file_location("purger_images", Path(__file__).with_name("purger_images.py"))
P = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(P)


def commit(n: int) -> str:
    return f"{n:040x}"


def version(n: int, *etiquettes: str) -> dict:
    return {"id": n, "creee": f"2026-12-{n:02d}T10:00:00Z", "etiquettes": [commit(n), *etiquettes]}


def ids(supprimees: list[dict]) -> set[int]:
    return {v["id"] for v in supprimees}


class ChoixTest(unittest.TestCase):
    def test_seules_les_plus_recentes_restent(self):
        conservees, supprimees = P.choisir([version(n) for n in range(1, 11)], set(), 5)
        self.assertEqual(ids(supprimees), {1, 2, 3, 4, 5})
        self.assertEqual([v["id"] for v, _ in conservees], [10, 9, 8, 7, 6])

    def test_les_versions_deployees_restent_meme_anciennes(self):
        versions = [version(1, "en-prod"), version(2, "en-preprod")] + [version(n) for n in range(3, 11)]
        _, supprimees = P.choisir(versions, set(), 2)
        self.assertEqual(ids(supprimees), {3, 4, 5, 6, 7, 8})

    def test_les_commits_des_dernieres_etiquettes_prod_restent(self):
        _, supprimees = P.choisir([version(n) for n in range(1, 8)], {commit(1), commit(3)}, 2)
        self.assertEqual(ids(supprimees), {2, 4, 5})

    def test_une_version_sans_commit_n_est_jamais_supprimee_ni_comptee(self):
        inconnues = [{"id": 90, "creee": "2026-12-30T00:00:00Z", "etiquettes": []},
                     {"id": 91, "creee": "2025-01-01T00:00:00Z", "etiquettes": ["essai"]}]
        _, supprimees = P.choisir(inconnues + [version(1), version(2), version(3)], set(), 2)
        self.assertEqual(ids(supprimees), {1})

    def test_rien_a_supprimer_avec_peu_de_versions(self):
        self.assertEqual(P.choisir([version(1)], set(), 5)[1], [])
        self.assertEqual(P.choisir([], set(), 5), ([], []))


if __name__ == "__main__":
    unittest.main()
