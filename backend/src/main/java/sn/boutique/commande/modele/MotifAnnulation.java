package sn.boutique.commande.modele;

/**
 * Motif d'annulation d'une commande, choisi par le service client dans une liste (statistiques : faux numéros,
 * clients injoignables, ruptures…). {@link #DELAI_DEPASSE} est réservé à l'annulation automatique.
 */
public enum MotifAnnulation {
    CLIENT_INJOIGNABLE("Client injoignable"),
    FAUX_NUMERO("Faux numéro"),
    CLIENT_A_ANNULE("Le client a annulé"),
    RUPTURE("Rupture de stock"),
    DELAI_DEPASSE("Délai de confirmation ou de paiement dépassé"),
    AUTRE("Autre");

    private final String libelle;

    MotifAnnulation(String libelle) {
        this.libelle = libelle;
    }

    public String libelle() {
        return libelle;
    }

    /** Choisissable par le service client (pas le motif automatique). */
    public boolean manuel() {
        return this != DELAI_DEPASSE;
    }
}
