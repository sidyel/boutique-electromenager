package sn.boutique.panier.dto;

import sn.boutique.catalogue.dto.Disponibilite;
import sn.boutique.catalogue.dto.ImageReponse;

/**
 * Ligne du panier. Le stock exact n'est jamais exposé : {@code quantiteMax} est plafonnée par la limite par
 * ligne (5 par défaut) et par {@code StockInsuffisantException.QUANTITE_MAX_AFFICHEE}.
 *
 * @param prixUnitaire   prix actuel de la variante
 * @param prixPrecedent  prix vu par le client, s'il a changé depuis (« passé de X à Y ») ; sinon null
 * @param quantiteMax    quantité commandable (0 si indisponible)
 * @param probleme       null si la ligne est commandable telle quelle
 * @param installationRetiree le client avait choisi l'installation, qui n'est plus proposée pour cette variante : il
 *                       doit l'accepter avant de commander
 * @param surCommande    la quantité dépasse le stock d'une variante vendue sur commande : toute la ligne est sur commande
 * @param delaiSurCommandeJours délai annoncé après l'acompte (lignes sur commande seulement)
 */
public record LignePanierReponse(
        long id,
        long varianteId,
        String sku,
        String nomProduit,
        String slugProduit,
        String marque,
        String categorie,
        String libelleVariante,
        ImageReponse image,
        long prixUnitaire,
        Long prixPrecedent,
        int quantite,
        int quantiteMax,
        Disponibilite disponibilite,
        long totalLigne,
        Probleme probleme,
        Installation installation,
        boolean installationRetiree,
        boolean surCommande,
        Integer delaiSurCommandeJours) {

    /**
     * Installation proposée avec ce produit (null si le produit n'en a pas). Le prix unitaire est celui de la
     * prestation aujourd'hui ; la quantité suit celle du produit.
     *
     * @param choisie               comptée dans le total
     * @param obligatoire           cochée d'office, impossible à retirer
     * @param prixModifie           choisie à un autre prix que celui d'aujourd'hui : le client doit l'accepter
     * @param prixUnitairePrecedent prix vu par le client s'il est connu et a changé ; sinon null
     */
    public record Installation(long prestationId, String nom, String inclus, int garantieMois, long prixUnitaire,
                               long total, boolean choisie, boolean obligatoire, boolean prixModifie,
                               Long prixUnitairePrecedent) {
    }

    public enum Probleme {
        /** Produit retiré, masqué ou en rupture : la ligne ne compte pas dans le total. */
        INDISPONIBLE,
        /** Quantité supérieure à ce qui est commandable aujourd'hui (stock ou limite par ligne). */
        QUANTITE_TROP_ELEVEE
    }
}
