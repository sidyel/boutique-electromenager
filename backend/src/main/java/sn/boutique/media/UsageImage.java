package sn.boutique.media;

/** Usage d'une image envoyée : fixe la taille minimale et le dossier Cloudinary. */
public enum UsageImage {

    /** Photo de produit : zoom de la fiche, flux Google Merchant et Meta. */
    PRODUIT("produits", false, true),
    /** Bannière d'accueil ou d'en-tête de catégorie. */
    BANNIERE("bannieres", false, false),
    /** Image de couverture d'un article de blog ou d'un guide d'achat. */
    ARTICLE("articles", false, false),
    /** Photo jointe à une demande d'après-vente (panne, produit abîmé). */
    SAV("sav", false, true),
    /** Image de partage par défaut (Open Graph) : au moins 600 × 315 px, format conseillé 1200 × 630. */
    PARTAGE("site", false, false),
    /** Favicon : image carrée d'au moins 512 px, déclinée en 32, 180, 192 et 512 px par Cloudinary. */
    FAVICON("site", false, false),
    /** Logo et logo sombre : seul usage où le SVG est accepté (nettoyé). */
    LOGO("site", true, false);

    /** Open Graph : en dessous, Facebook et WhatsApp affichent une petite vignette au lieu de la grande image. */
    public static final int PARTAGE_LARGEUR_MIN = 600;
    public static final int PARTAGE_HAUTEUR_MIN = 315;

    private final String dossier;
    private final boolean svgAccepte;
    private final boolean heicAccepte;

    UsageImage(String dossier, boolean svgAccepte, boolean heicAccepte) {
        this.dossier = dossier;
        this.svgAccepte = svgAccepte;
        this.heicAccepte = heicAccepte;
    }

    public String dossier() {
        return dossier;
    }

    public boolean svgAccepte() {
        return svgAccepte;
    }

    /** Photos prises au téléphone (produit, après-vente) : le HEIC d'iPhone est converti en JPEG à l'envoi. */
    public boolean heicAccepte() {
        return heicAccepte;
    }
}
