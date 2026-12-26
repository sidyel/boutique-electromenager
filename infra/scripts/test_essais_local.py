#!/usr/bin/env python3
"""L'interrupteur des contrôles de connexion (boutique.second-facteur.actif) ne vit que dans
infra/docker-compose.essais-local.yml : jamais dans les fichiers de base, de développement ni de serveur (ADR 0009 § 9)."""
import re
import unittest
from pathlib import Path

INFRA = Path(__file__).resolve().parent.parent
INTERRUPTEUR = re.compile(r"SECONDFACTEUR_ACTIF|SECOND_FACTEUR_ACTIF|second-facteur\.actif", re.IGNORECASE)


class EssaisLocalTest(unittest.TestCase):
    def test_le_fichier_d_essais_coupe_les_trois_reglages(self):
        texte = (INFRA / "docker-compose.essais-local.yml").read_text(encoding="utf-8")
        for variable in ("BOUTIQUE_SECONDFACTEUR_ACTIF", "BOUTIQUE_LIMITATION_ACTIF", "INDEXATION_AUTORISEE"):
            self.assertRegex(texte, rf'\n\s+{variable}: "false"\n')

    def test_l_interrupteur_n_apparait_nulle_part_ailleurs_dans_l_infra(self):
        fichiers = [INFRA / "docker-compose.yml", INFRA / "docker-compose.dev.yml"]
        fichiers += [f for f in (INFRA / "serveur").rglob("*") if f.is_file()]
        for fichier in fichiers:
            try:
                texte = fichier.read_text(encoding="utf-8")
            except UnicodeDecodeError:
                continue
            with self.subTest(fichier=str(fichier.relative_to(INFRA))):
                self.assertIsNone(INTERRUPTEUR.search(texte))


if __name__ == "__main__":
    unittest.main(verbosity=1)
