package sn.boutique.marketing.flux;

import java.util.regex.Pattern;
import sn.boutique.noyau.email.HtmlVersTexte;

/** Mise en forme des textes des flux : texte brut, sans lien, borné, sans caractère interdit en XML. */
final class TexteFlux {

    private static final Pattern LIENS_HTML = Pattern.compile("(?is)</?a\\b[^>]*>");
    private static final Pattern ADRESSES = Pattern.compile("(?i)\\b(?:https?://|www\\.)\\S+");
    private static final Pattern ESPACES = Pattern.compile("[ \\t]{2,}");

    private TexteFlux() {
    }

    /** Description longue (HTML) en texte brut : les liens sont retirés (Meta les refuse), les listes gardées en lignes. */
    static String texteBrut(String html) {
        if (html == null || html.isBlank()) {
            return "";
        }
        String sansLiens = LIENS_HTML.matcher(html).replaceAll("");
        String texte = HtmlVersTexte.convertir(sansLiens);
        return ESPACES.matcher(ADRESSES.matcher(texte).replaceAll("")).replaceAll(" ").strip();
    }

    /** Caractères refusés par XML 1.0 (contrôles, demi-paires isolées) retirés : l'échappement ne les sauve pas. */
    static String valideXml(String texte) {
        if (texte == null) {
            return "";
        }
        StringBuilder propre = new StringBuilder(texte.length());
        texte.codePoints()
                .filter(c -> c == 0x9 || c == 0xA || c == 0xD || (c >= 0x20 && c <= 0xD7FF)
                        || (c >= 0xE000 && c <= 0xFFFD) || c >= 0x10000)
                .forEach(propre::appendCodePoint);
        return propre.toString();
    }

    /** Au plus {@code max} caractères, coupés à la fin d'un mot quand c'est possible. */
    static String borner(String texte, int max) {
        String propre = valideXml(texte).strip();
        if (propre.codePointCount(0, propre.length()) <= max) {
            return propre;
        }
        String coupe = propre.substring(0, propre.offsetByCodePoints(0, max));
        int espace = coupe.lastIndexOf(' ');
        return (espace > max / 2 ? coupe.substring(0, espace) : coupe).strip();
    }

    /** GTIN à 8, 12, 13 ou 14 chiffres dont la clé de contrôle est juste ; sinon null (une régie le refuserait). */
    static String gtinValide(String gtin) {
        if (gtin == null) {
            return null;
        }
        String chiffres = gtin.strip();
        if (!chiffres.matches("\\d{8}|\\d{12,14}")) {
            return null;
        }
        int somme = 0;
        for (int i = chiffres.length() - 2, poids = 3; i >= 0; i--, poids = 4 - poids) {
            somme += (chiffres.charAt(i) - '0') * poids;
        }
        return (10 - somme % 10) % 10 == chiffres.charAt(chiffres.length() - 1) - '0' ? chiffres : null;
    }
}
