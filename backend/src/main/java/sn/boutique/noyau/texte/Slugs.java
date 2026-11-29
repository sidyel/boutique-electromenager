package sn.boutique.noyau.texte;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/** Fabrique de slugs d'URL lisibles : « Sacoche Prélude 15,6″ » devient « sacoche-prelude-15-6 ». */
public final class Slugs {

    /** Forme valide d'un slug : minuscules, chiffres, tirets simples, sans tiret au début ni à la fin. */
    public static final Pattern FORME = Pattern.compile("^[a-z0-9]+(-[a-z0-9]+)*$");

    private static final Pattern DIACRITIQUES = Pattern.compile("\\p{M}+");
    private static final Pattern NON_ALPHANUMERIQUE = Pattern.compile("[^a-z0-9]+");

    private Slugs() {
    }

    /** Slug de {@code texte}, au plus {@code longueurMax} caractères ; vide si le texte n'a aucun caractère exploitable. */
    public static String depuis(String texte, int longueurMax) {
        if (texte == null) {
            return "";
        }
        String sansAccents = DIACRITIQUES.matcher(Normalizer.normalize(texte, Normalizer.Form.NFD)).replaceAll("");
        String slug = NON_ALPHANUMERIQUE.matcher(sansAccents.toLowerCase(Locale.ROOT)).replaceAll("-");
        slug = slug.replaceAll("^-+|-+$", "");
        if (slug.length() > longueurMax) {
            slug = slug.substring(0, longueurMax).replaceAll("-+$", "");
        }
        return slug;
    }

    public static boolean valide(String slug) {
        return slug != null && FORME.matcher(slug).matches();
    }
}
