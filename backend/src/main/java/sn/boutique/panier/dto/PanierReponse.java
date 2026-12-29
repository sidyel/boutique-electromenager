package sn.boutique.panier.dto;

import java.util.List;

/**
 * Panier tel que le client le voit. Tous les montants (FCFA) sont recalculés par le serveur à chaque lecture.
 *
 * @param packs          les packs du panier (un pack compte comme un article)
 * @param nombreArticles somme des quantités (icône du panier)
 * @param sousTotal      somme des lignes et des packs commandables
 * @param remise         remise du code promo (0 si aucun code ou code invalide)
 * @param fraisLivraison frais de la zone demandée ; null si aucune zone n'est choisie
 * @param installation   total des installations choisies (jamais remisé : les codes promo ne portent que sur les produits)
 * @param deplacement    supplément de déplacement du technicien, une fois par visite ; null si aucune zone n'est choisie
 * @param installationIndisponible une installation est choisie mais la zone demandée ne la propose pas
 * @param total          sous-total − remise + installation + déplacement + frais de livraison connus
 * @param prixModifies   au moins une ligne a changé de prix depuis que le client l'a vue : à accepter avant de payer
 * @param commandable    aucune ligne indisponible, en quantité excessive ou au prix non accepté
 * @param avertissements messages ponctuels de la dernière action (quantité plafonnée, lignes fusionnées…)
 * @param surCommande    au moins une ligne est sur commande : commande sans paiement, puis acompte après vérification
 * @param delaiSurCommandeJours le plus long délai des lignes sur commande (livraison en une fois, quand tout est arrivé)
 */
public record PanierReponse(
        List<LignePanierReponse> lignes,
        List<LignePackReponse> packs,
        int nombreArticles,
        long sousTotal,
        CodePromoReponse codePromo,
        long remise,
        Long fraisLivraison,
        boolean livraisonOfferte,
        long installation,
        Long deplacement,
        boolean installationIndisponible,
        long total,
        boolean prixModifies,
        boolean commandable,
        List<String> avertissements,
        boolean surCommande,
        Integer delaiSurCommandeJours) {

    /**
     * @param valide  le code s'applique au panier actuel (sinon {@code message} explique pourquoi)
     * @param message raison du refus (« À partir de 50 000 FCFA d'achat »), ou description de l'avantage
     */
    public record CodePromoReponse(String code, boolean valide, String erreur, String message) {
    }

    public static PanierReponse vide() {
        return new PanierReponse(List.of(), List.of(), 0, 0, null, 0, null, false, 0, null, false, 0, false, false, List.of(),
                false, null);
    }

    public PanierReponse avecAvertissements(List<String> messages) {
        return new PanierReponse(lignes, packs, nombreArticles, sousTotal, codePromo, remise, fraisLivraison,
                livraisonOfferte, installation, deplacement, installationIndisponible, total, prixModifies, commandable,
                List.copyOf(messages), surCommande, delaiSurCommandeJours);
    }
}
