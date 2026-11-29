package sn.boutique.catalogue.service;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import sn.boutique.noyau.erreur.RegleMetierException;

/**
 * Lecture d'un fichier CSV de tableur : séparateur « ; » (Excel français), « , » ou tabulation détecté sur la première
 * ligne, guillemets doublés, retours à la ligne dans les guillemets, BOM UTF-8 ignoré. Le texte est lu en UTF-8 strict ;
 * un fichier « CSV » enregistré par Excel en Windows-1252 est relu dans cet encodage, avec un avertissement.
 */
final class LecteurCsv {

    /** Ligne de données : numéro de la ligne du fichier (l'en-tête est la ligne 1) et cellules. */
    record Ligne(int numero, List<String> cellules) {
    }

    record Table(List<String> entetes, List<Ligne> lignes, List<String> avertissements) {
    }

    private LecteurCsv() {
    }

    static Table lire(byte[] contenu, int lignesMax) {
        List<String> avertissements = new ArrayList<>();
        String texte = decoder(contenu, avertissements);
        if (!texte.isEmpty() && texte.charAt(0) == '﻿') {
            texte = texte.substring(1);
        }
        char separateur = separateur(texte);
        List<Ligne> enregistrements = enregistrements(texte, separateur);
        if (enregistrements.isEmpty()) {
            throw new RegleMetierException("IMPORT_VIDE", "Le fichier est vide : il faut une ligne d'en-tête.");
        }
        List<String> entetes = enregistrements.get(0).cellules().stream().map(LecteurCsv::normaliserEntete).toList();
        List<Ligne> lignes = enregistrements.subList(1, enregistrements.size());
        if (lignes.size() > lignesMax) {
            throw new RegleMetierException("IMPORT_TROP_LONG", "Le fichier contient %d lignes : l'import en accepte %d au plus. "
                    .formatted(lignes.size(), lignesMax) + "Découpez-le en plusieurs fichiers.");
        }
        return new Table(entetes, lignes, avertissements);
    }

    /** « Prix barré », « prix_barre » et « PRIX-BARRE » désignent la même colonne. */
    static String normaliserEntete(String entete) {
        String sansAccents = Normalizer.normalize(entete == null ? "" : entete, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return sansAccents.strip().toLowerCase(Locale.ROOT).replaceAll("[\\s-]+", "_");
    }

    private static String decoder(byte[] contenu, List<String> avertissements) {
        for (byte octet : contenu) {
            if (octet == 0) {
                throw new RegleMetierException("IMPORT_PAS_DU_TEXTE", "Ce fichier n'est pas un fichier CSV (contenu binaire).");
            }
        }
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(contenu)).toString();
        } catch (CharacterCodingException e) {
            avertissements.add("Le fichier n'est pas en UTF-8 : il a été lu en Windows-1252 (Excel). Vérifiez les accents "
                    + "dans l'aperçu, ou enregistrez-le en « CSV UTF-8 ».");
            return new String(contenu, java.nio.charset.Charset.forName("windows-1252"));
        }
    }

    private static char separateur(String texte) {
        int fin = texte.indexOf('\n');
        String premiere = fin < 0 ? texte : texte.substring(0, fin);
        int pointsVirgules = 0;
        int virgules = 0;
        int tabulations = 0;
        boolean guillemets = false;
        for (char c : premiere.toCharArray()) {
            if (c == '"') {
                guillemets = !guillemets;
            } else if (!guillemets) {
                if (c == ';') {
                    pointsVirgules++;
                } else if (c == ',') {
                    virgules++;
                } else if (c == '\t') {
                    tabulations++;
                }
            }
        }
        if (pointsVirgules >= virgules && pointsVirgules >= tabulations) {
            return ';';
        }
        return virgules >= tabulations ? ',' : '\t';
    }

    private static List<Ligne> enregistrements(String texte, char separateur) {
        List<Ligne> resultat = new ArrayList<>();
        List<String> cellules = new ArrayList<>();
        StringBuilder cellule = new StringBuilder();
        boolean entreGuillemets = false;
        boolean cellulePresente = false;
        int ligne = 1;
        int debut = 1;
        for (int i = 0; i < texte.length(); i++) {
            char c = texte.charAt(i);
            if (entreGuillemets) {
                if (c == '"') {
                    if (i + 1 < texte.length() && texte.charAt(i + 1) == '"') {
                        cellule.append('"');
                        i++;
                    } else {
                        entreGuillemets = false;
                    }
                } else {
                    if (c == '\n') {
                        ligne++;
                    }
                    cellule.append(c);
                }
            } else if (c == '"') {
                entreGuillemets = true;
                cellulePresente = true;
            } else if (c == separateur) {
                cellules.add(cellule.toString());
                cellule.setLength(0);
                cellulePresente = true;
            } else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < texte.length() && texte.charAt(i + 1) == '\n') {
                    i++;
                }
                terminer(resultat, cellules, cellule, cellulePresente, debut);
                cellulePresente = false;
                ligne++;
                debut = ligne;
            } else {
                cellule.append(c);
                cellulePresente = true;
            }
        }
        if (entreGuillemets) {
            throw new RegleMetierException("IMPORT_GUILLEMET_OUVERT",
                    "Un guillemet n'est jamais fermé (à partir de la ligne " + debut + ") : fichier illisible.");
        }
        terminer(resultat, cellules, cellule, cellulePresente, debut);
        return resultat;
    }

    private static void terminer(List<Ligne> resultat, List<String> cellules, StringBuilder cellule, boolean presente,
                                 int debut) {
        if (presente || !cellules.isEmpty()) {
            cellules.add(cellule.toString());
        }
        boolean vide = cellules.stream().allMatch(String::isBlank);
        if (!cellules.isEmpty() && !vide) {
            resultat.add(new Ligne(debut, new ArrayList<>(cellules)));
        }
        cellules.clear();
        cellule.setLength(0);
    }
}
