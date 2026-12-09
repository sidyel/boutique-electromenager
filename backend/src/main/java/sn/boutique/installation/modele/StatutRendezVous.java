package sn.boutique.installation.modele;

public enum StatutRendezVous {
    /** Installation vendue, créneau pas encore choisi. */
    A_FIXER,
    /** Créneau réservé : il compte dans la capacité. */
    PREVU,
    /** Commande annulée : la place est libérée. */
    ANNULE
}
