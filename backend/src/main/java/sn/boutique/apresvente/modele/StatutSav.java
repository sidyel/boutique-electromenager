package sn.boutique.apresvente.modele;

/**
 * Avancement d'une demande d'après-vente.
 */
public enum StatutSav {
    /** Reçue : pas encore traitée. */
    OUVERTE,
    /** Une intervention est prévue (créneau et technicien). */
    PLANIFIEE,
    EN_COURS,
    EN_ATTENTE_CLIENT,
    RESOLUE,
    REFUSEE
}
