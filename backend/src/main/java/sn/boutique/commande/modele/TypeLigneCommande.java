package sn.boutique.commande.modele;

/**
 * Nature d'une ligne de commande.
 * <p>
 * Seules les lignes {@link #PRODUIT} touchent au stock, aux réservations, aux flux publicitaires, aux retours de
 * produits et aux statistiques de ventes par produit. Factures, avoirs, totaux et chiffre d'affaires les traitent toutes.
 * Les codes promo et les remises ne s'appliquent qu'aux lignes {@link #PRODUIT}, sauf mention explicite sur le code.
 */
public enum TypeLigneCommande {
    /** Article du catalogue : variante obligatoire. */
    PRODUIT,
    /** Prestation à prix fixe (installation, mise en service). */
    PRESTATION,
    /** Supplément sur place (tirage de tuyauterie, support mural…). */
    SUPPLEMENT,
    /** Frais de déplacement du technicien (la livraison n'en fait pas partie). */
    FRAIS,
    /** Ligne libre (devis). */
    LIBRE;

    /**
     * Fragment SQL à ajouter à toute requête qui lit {@code ligne_commande} pour ne retenir que les produits.
     * Le test de couverture {@code CouvertureTypeLigneTest} exige que chaque requête déclare son choix.
     */
    public static final String FILTRE_PRODUIT = "type = 'PRODUIT'";

    public boolean estProduit() {
        return this == PRODUIT;
    }
}
