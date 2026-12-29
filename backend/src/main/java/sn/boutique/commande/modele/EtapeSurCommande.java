package sn.boutique.commande.modele;

/**
 * Étape d'une commande qui contient au moins une ligne sur commande (V66) ; vide pour toutes les autres commandes. Le
 * statut reste celui des autres commandes (une valeur de statut nouvelle ne serait pas lue par la version précédente).
 */
public enum EtapeSurCommande {
    /** Commandée sans paiement : l'équipe vérifie le prix et la disponibilité chez le fournisseur. */
    A_VERIFIER,
    /** Disponible : le client a reçu la demande d'acompte, avec une heure limite. */
    ACOMPTE_DEMANDE,
    /** Acompte (ou paiement complet) reçu : le délai de livraison court, l'appareil est à acheter. */
    ACOMPTE_RECU
}
