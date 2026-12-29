package sn.boutique.noyau.erreur;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Renommer un élément déjà utilisé (marque portée par des produits, catégorie qui en contient, collection garnie,
 * caractéristique renseignée) demande une confirmation explicite : {@code ?confirmerRenommage=true}. Sans elle, le
 * serveur refuse (409 {@code RENOMMAGE_A_CONFIRMER}) avec le message à montrer ; aucun écran, script ou import ne peut
 * donc renommer par mégarde. Un élément inutilisé se renomme librement.
 */
public final class ConfirmationRenommage {

    public static final String CODE = "RENOMMAGE_A_CONFIRMER";

    private ConfirmationRenommage() {
    }

    /**
     * @param utilisations nombre d'éléments touchés (0 : rien à confirmer)
     * @param consequence  phrase décrivant l'effet, par exemple « 41 produits passeront de « Elactron » à « Roch » »
     */
    public static void verifier(boolean confirme, String ancienNom, String nouveauNom, String ancienSlug, String nouveauSlug,
                                long utilisations, String consequence, String effetAdresse) {
        boolean nomChange = !Objects.equals(ancienNom, nouveauNom);
        boolean slugChange = !Objects.equals(ancienSlug, nouveauSlug);
        if (confirme || utilisations == 0 || (!nomChange && !slugChange)) {
            return;
        }
        StringBuilder message = new StringBuilder(consequence).append('.');
        if (slugChange) {
            message.append(' ').append(effetAdresse);
        }
        message.append(" Confirmez pour continuer.");
        Map<String, Object> proprietes = new LinkedHashMap<>();
        proprietes.put("utilisations", utilisations);
        proprietes.put("ancienNom", ancienNom);
        proprietes.put("nouveauNom", nouveauNom);
        proprietes.put("adresseChangee", slugChange);
        throw new ConflitException(CODE, message.toString(), proprietes);
    }

    /** « 1 produit », « 41 produits ». */
    public static String nombre(long n, String singulier, String pluriel) {
        return n + " " + (n > 1 ? pluriel : singulier);
    }
}
