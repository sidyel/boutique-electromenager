package sn.boutique.contenu.service;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import sn.boutique.contenu.dto.ParametresSiteAdmin.ModesPaiementActifs;

/**
 * Détecte, dans un texte libre (barre supérieure, bandeau de confiance, délai de livraison…), la mention d'un moyen de
 * paiement qui n'est pas actif : le site ne doit rien promettre qu'il ne propose pas. Avertissement non bloquant.
 */
final class AvertissementsPaiement {

    private static final Pattern MOBILE_MONEY = Pattern.compile("\\b(wave|orange money|free money|mobile money|e-money)\\b");
    private static final Pattern CARTE = Pattern.compile("\\b(carte bancaire|cartes bancaires|visa|mastercard|par carte)\\b");
    private static final Pattern LIVRAISON = Pattern.compile("(paiement|payer|payez|reglement|cash|especes).{0,25}livraison|a la livraison");
    private static final Pattern ACCENTS = Pattern.compile("\\p{M}");

    private AvertissementsPaiement() {
    }

    /** @param textes libellé du champ (« La barre supérieure ») → texte saisi */
    static List<String> detecter(Map<String, String> textes, ModesPaiementActifs modes) {
        List<String> avertissements = new ArrayList<>();
        textes.forEach((champ, texte) -> {
            if (texte == null || texte.isBlank()) {
                return;
            }
            String t = normaliser(texte);
            if (!modes.mobileMoney() && MOBILE_MONEY.matcher(t).find()) {
                avertissements.add(champ + " cite le paiement mobile (Wave, Orange Money…), qui n'est pas actif.");
            }
            if (!modes.carte() && CARTE.matcher(t).find()) {
                avertissements.add(champ + " cite le paiement par carte, qui n'est pas actif.");
            }
            if (!modes.livraison() && LIVRAISON.matcher(t).find()) {
                avertissements.add(champ + " cite le paiement à la livraison, qui n'est pas actif.");
            }
        });
        return avertissements;
    }

    private static String normaliser(String texte) {
        return ACCENTS.matcher(Normalizer.normalize(texte, Normalizer.Form.NFD)).replaceAll("").toLowerCase(Locale.ROOT);
    }
}
