package sn.boutique.commande.modele;

/**
 * Moyen de paiement choisi par le client.
 */
public enum ModePaiement {
    /** Wave, Orange Money ou Free Money : le client choisit sur la page du prestataire de paiement. */
    MOBILE_MONEY,
    CARTE_BANCAIRE,
    /** Payé en espèces ou en mobile money au livreur (ou en boutique) ; confirmé par téléphone d'abord. */
    A_LA_LIVRAISON,
    /** Commande issue d'un devis accepté : acompte puis solde, enregistrés par l'équipe (E4). */
    SUR_DEVIS,
    /** Un acompte payé à la commande, le solde à la livraison ou à l'installation (E5). */
    ACOMPTE_SOLDE,
    /** Deux à quatre versements avant la livraison, qui n'a lieu qu'une fois tout payé (E5). */
    ECHELONNE,
    /** Anciens modes, gardés pour les commandes déjà enregistrées : le tunnel ne les propose plus. */
    WAVE,
    ORANGE_MONEY,
    FREE_MONEY;

    /**
     * Le client verse par morceaux, enregistrés dans {@code echeance_commande} : l'achat publicitaire part de la
     * confirmation (premier versement), la facture est émise à la livraison pour le total.
     */
    public boolean parVersements() {
        return this == SUR_DEVIS || this == ACOMPTE_SOLDE || this == ECHELONNE;
    }

    /** Un plan de versements décidé à la commande (échéancier), par opposition au devis où les versements sont saisis. */
    public boolean avecEcheancier() {
        return this == ACOMPTE_SOLDE || this == ECHELONNE;
    }

    /** Paiement en ligne : redirection vers la page du prestataire. */
    public boolean enLigne() {
        return this == MOBILE_MONEY || this == CARTE_BANCAIRE;
    }
}
