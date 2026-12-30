package sn.boutique.marketing.flux;

/** Les deux flux, qui ne diffèrent que par quelques valeurs imposées par chaque spécification (ADR 0011). */
public enum PlateformeFlux {
    GOOGLE("google-merchant.xml", "in_stock", "out_of_stock", "backorder", 50),
    // Meta : jamais « in stock » pour un appareil sur commande (il n'est pas livrable tout de suite)
    META("meta-catalogue.xml", "in stock", "out of stock", "out of stock", 100);

    private final String fichier;
    private final String enStock;
    private final String enRupture;
    private final String surCommande;
    private final int longueurMaxId;

    PlateformeFlux(String fichier, String enStock, String enRupture, String surCommande, int longueurMaxId) {
        this.fichier = fichier;
        this.enStock = enStock;
        this.enRupture = enRupture;
        this.surCommande = surCommande;
        this.longueurMaxId = longueurMaxId;
    }

    public String fichier() {
        return fichier;
    }

    String disponibilite(int stock) {
        return stock > 0 ? enStock : enRupture;
    }

    /** Disponibilité d'un article : sans stock mais vendu sur commande, « backorder » chez Google. */
    String disponibilite(ArticleFlux article) {
        return article.stock() <= 0 && article.disponibleLe() != null ? surCommande : disponibilite(article.stock());
    }

    /** Google seul accepte une date de disponibilité (« availability_date », obligatoire avec « backorder »). */
    boolean dateDeDisponibilite() {
        return this == GOOGLE;
    }

    int longueurMaxId() {
        return longueurMaxId;
    }
}
