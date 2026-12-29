package sn.boutique.marketing.flux;

import java.util.List;

/**
 * Une ligne de flux : une variante active. {@code id} = SKU, le même identifiant que dans les événements de suivi.
 *
 * @param prix        prix normal en FCFA (prix barré s'il existe, sinon prix de vente)
 * @param prixPromo   prix de vente en FCFA quand un prix barré existe, sinon null
 * @param images      adresses absolues, la principale d'abord
 * @param lot         un pack (« is_bundle » pour Google Merchant)
 * @param disponibleLe sans stock mais vendu sur commande : jour où l'appareil peut être livré (sinon null)
 */
record ArticleFlux(String id, String groupe, String titre, String description, String lien, List<String> images,
                   int stock, String etat, long prix, Long prixPromo, String marque, String gtin, String mpn,
                   String categorieGoogle, String typeProduit, boolean lot,
                   java.time.LocalDate disponibleLe) {
}
