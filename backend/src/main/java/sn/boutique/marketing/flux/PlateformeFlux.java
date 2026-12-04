package sn.boutique.marketing.flux;

/** Les deux flux, qui ne diffèrent que par quelques valeurs imposées par chaque spécification (ADR 0011). */
public enum PlateformeFlux {
    GOOGLE("google-merchant.xml", "in_stock", "out_of_stock", 50),
    META("meta-catalogue.xml", "in stock", "out of stock", 100);

    private final String fichier;
    private final String enStock;
    private final String enRupture;
    private final int longueurMaxId;

    PlateformeFlux(String fichier, String enStock, String enRupture, int longueurMaxId) {
        this.fichier = fichier;
        this.enStock = enStock;
        this.enRupture = enRupture;
        this.longueurMaxId = longueurMaxId;
    }

    public String fichier() {
        return fichier;
    }

    String disponibilite(int stock) {
        return stock > 0 ? enStock : enRupture;
    }

    int longueurMaxId() {
        return longueurMaxId;
    }
}
