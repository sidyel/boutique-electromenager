#!/usr/bin/env python3
"""Compatibilité des migrations Flyway avec la version PRÉCÉDENTE de l'application (CLAUDE.md, règle 12).

Le retour arrière d'un déploiement relance l'ancienne application sur la base déjà migrée. Ce contrôle refuse donc :
  - la modification ou la suppression d'une migration déjà publiée (somme de contrôle Flyway) ;
  - dans une migration nouvelle, tout ce qui peut casser l'ancienne version : suppression ou renommage de table ou de
    colonne, changement de type, colonne obligatoire sans valeur par défaut, nouvelle contrainte sur une table existante.

Un retrait fait en DEUX TEMPS (le code a cessé d'utiliser l'objet dans une version précédente) se justifie par un
commentaire placé juste avant l'instruction :
    -- compatibilite-ok: colonne inutilisée depuis la version du 2027-01-10
Ce contrôle lit le texte SQL : il aide à ne pas oublier, il ne prouve pas la compatibilité.

Usage : verifier_migrations.py [--base <référence git>]    (défaut : origin/main)
        verifier_migrations.py --auto-test
"""
import re
import subprocess
import sys
from pathlib import Path

DOSSIER = "backend/src/main/resources/db/migration"
# Migrations antérieures à la règle, déjà appliquées : leur contenu n'est pas analysé
DERNIERE_EXEMPTEE = 41
MARQUE = re.compile(r"--\s*compatibilite-ok\s*:\s*(\S.{9,})", re.IGNORECASE)
NOM = r'(?:if\s+(?:not\s+)?exists\s+)?(?:only\s+)?(?:public\.)?"?(\w+)"?'

REGLES = [
    (r"\bdrop\s+table\b", "suppression de table"),
    (r"\bdrop\s+column\b", "suppression de colonne"),
    (r"\balter\s+table\b.*\bdrop\s+(?!column|constraint|not\s+null|default|identity|expression)\"?\w", "suppression de colonne"),
    (r"\brename\b", "renommage"),
    (r"\balter\s+column\b[^,;]*\btype\b", "changement de type"),
    (r"\bset\s+not\s+null\b", "colonne rendue obligatoire"),
    (r"\badd\s+(?:column\s+)?(?!constraint|primary|unique|check|foreign|exclude)(?:(?!\bdefault\b|\bgenerated\b|,).)*\bnot\s+null\b"
     r"(?:(?!\bdefault\b|\bgenerated\b|,).)*(?:,|$)", "colonne obligatoire sans valeur par défaut"),
    (r"\balter\s+table\b.*\badd\s+(?:constraint|primary\s+key|unique|check|foreign\s+key|exclude)\b",
     "nouvelle contrainte sur une table existante"),
    (r"\bcreate\s+unique\s+index\b", "index unique sur une table existante"),
    (r"^truncate\b", "vidage de table"),
]


def instructions(sql):
    """Découpe en (instruction normalisée, justifiée) : sans commentaires ni textes entre apostrophes."""
    sql = re.sub(r"/\*.*?\*/", " ", sql, flags=re.S)
    courant, justifiee = [], False
    for ligne in sql.splitlines():
        if not courant and MARQUE.search(ligne):
            justifiee = True
        code = re.sub(r"'(?:[^']|'')*'", "''", ligne).split("--")[0]
        morceaux = code.split(";")
        for i, morceau in enumerate(morceaux):
            if morceau.strip():
                courant.append(morceau.strip())
            if i < len(morceaux) - 1 and courant:
                yield " ".join(courant).lower(), justifiee
                courant, justifiee = [], False
    if courant:
        yield " ".join(courant).lower(), justifiee


def analyser(sql):
    """Liste des motifs d'incompatibilité non justifiés."""
    nouvelles, defauts = set(), []
    for instruction, justifiee in instructions(sql):
        creation = re.search(r"\bcreate\s+(?:unlogged\s+)?table\s+" + NOM, instruction)
        if creation:
            nouvelles.add(creation.group(1))
            continue
        cible = re.search(r"\b(?:alter\s+table|truncate(?:\s+table)?|drop\s+table|\son)\s+" + NOM, instruction)
        # Une table créée par cette migration n'est connue d'aucune version précédente
        if justifiee or (cible and cible.group(1) in nouvelles):
            continue
        for motif, libelle in REGLES:
            if re.search(motif, instruction):
                defauts.append(f"{libelle} : {instruction[:110]}")
                break
    return defauts


def version(chemin):
    trouve = re.match(r"V(\d+)__", Path(chemin).name)
    return int(trouve.group(1)) if trouve else None


def git(*arguments):
    return subprocess.run(["git", *arguments], capture_output=True, text=True, encoding="utf-8", check=True).stdout


def controler(base):
    racine = Path(git("rev-parse", "--show-toplevel").strip())
    defauts = []
    for ligne in git("diff", "--name-status", "--no-renames", base, "HEAD", "--", DOSSIER).splitlines():
        etat, chemin = ligne.split("\t", 1)
        if etat != "A":
            defauts.append(f"{chemin} : une migration publiée ne se modifie ni ne se supprime ; en écrire une nouvelle.")
    for fichier in sorted((racine / DOSSIER).glob("V*.sql"), key=lambda f: version(f)):
        if version(fichier) > DERNIERE_EXEMPTEE:
            defauts += [f"{fichier.name} : {d}" for d in analyser(fichier.read_text(encoding="utf-8"))]
    return defauts


def auto_test():
    refuses = [
        "ALTER TABLE produit DROP COLUMN ancien;",
        "alter table produit drop ancien;",
        "DROP TABLE vieux;",
        "ALTER TABLE produit RENAME COLUMN nom TO libelle;",
        "ALTER TABLE produit RENAME TO article;",
        "ALTER TABLE produit ALTER COLUMN prix TYPE integer;",
        "ALTER TABLE produit ALTER COLUMN nom SET NOT NULL;",
        "ALTER TABLE produit ADD COLUMN code varchar(10) NOT NULL;",
        "ALTER TABLE produit\n  ADD COLUMN a integer DEFAULT 0 NOT NULL,\n  ADD COLUMN b integer NOT NULL;",
        "ALTER TABLE produit ADD CONSTRAINT ck CHECK (prix > 0);",
        "CREATE UNIQUE INDEX ux ON produit (nom);",
        "-- compatibilite-ok: court\nDROP TABLE vieux;",
    ]
    acceptes = [
        "ALTER TABLE produit ADD COLUMN code varchar(10);",
        "ALTER TABLE produit ADD COLUMN actif boolean NOT NULL DEFAULT true;",
        "CREATE TABLE neuf (id bigint PRIMARY KEY, nom text NOT NULL);\nALTER TABLE neuf ADD CONSTRAINT u UNIQUE (nom);\n"
        "CREATE UNIQUE INDEX ux ON neuf (nom);",
        "CREATE INDEX ix ON produit (nom);",
        "CREATE TRIGGER t BEFORE TRUNCATE ON journal FOR EACH STATEMENT EXECUTE FUNCTION refuser();",
        "ALTER TABLE produit DROP CONSTRAINT ck;",
        "ALTER TABLE produit ALTER COLUMN nom DROP NOT NULL;",
        "-- DROP TABLE dans un commentaire\nINSERT INTO journal VALUES ('rename; drop table');",
        "-- compatibilite-ok: colonne inutilisée depuis la version précédente\nALTER TABLE produit DROP COLUMN ancien;",
    ]
    erreurs = [f"aurait dû être refusé : {s}" for s in refuses if not analyser(s)]
    erreurs += [f"aurait dû être accepté : {s} -> {analyser(s)}" for s in acceptes if analyser(s)]
    return erreurs


def principal(arguments):
    sys.stdout.reconfigure(encoding="utf-8")
    if arguments[:1] == ["--auto-test"]:
        defauts, succes = auto_test(), "Contrôle des migrations : auto-test réussi."
    else:
        base = arguments[1] if arguments[:1] == ["--base"] else "origin/main"
        defauts, succes = controler(base), "Migrations compatibles avec la version précédente (d'après leur texte)."
    for defaut in defauts:
        print(f"ERREUR  {defaut}")
    if not defauts:
        print(succes)
    return 1 if defauts else 0


if __name__ == "__main__":
    sys.exit(principal(sys.argv[1:]))
