package sn.boutique.panier.dto;

import java.util.List;
import sn.boutique.catalogue.dto.ImageReponse;

/**
 * Un pack dans le panier : un seul article, de composition non modifiable.
 *
 * @param prixUnitaire     prix actuel d'un pack
 * @param prixPrecedent    prix vu par le client, s'il a changé depuis ; sinon null
 * @param economie         « Vous économisez X F » pour un pack ; null si les éléments séparés ne coûtent pas plus
 * @param avecInstallation le pack comprend une installation (comprise dans son prix)
 * @param composition      « 2 × Climatiseur … », dans l'ordre de la facture
 * @param probleme         null si la ligne est commandable telle quelle
 */
public record LignePackReponse(
        long id,
        long packId,
        String sku,
        String nom,
        String slug,
        ImageReponse image,
        long prixUnitaire,
        Long prixPrecedent,
        int quantite,
        int quantiteMax,
        long totalLigne,
        Long economie,
        boolean avecInstallation,
        List<String> composition,
        LignePanierReponse.Probleme probleme) {
}
