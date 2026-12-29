package sn.boutique.commande.modele;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.EnumType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.installation.modele.Prestation;
import sn.boutique.installation.modele.Supplement;
import sn.boutique.noyau.audit.EntiteAuditee;

/**
 * Ligne de commande : copie figée du produit au moment de l'achat (nom, SKU, libellé, image, prix).
 * <p>
 * La variante reste référencée avec {@code ON DELETE RESTRICT} : un produit déjà commandé
 * n'est jamais supprimé physiquement, il est désactivé (voir docs/decisions/0004).
 */
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LigneCommande extends EntiteAuditee {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "commande_id", nullable = false)
    private Commande commande;

    /** Nature de la ligne ; la variante n'existe que pour un PRODUIT (contrainte en base). */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private TypeLigneCommande type = TypeLigneCommande.PRODUIT;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "variante_id")
    private VarianteProduit variante;

    /** Ligne de produit concernée par une prestation ou un supplément (même commande, imposé en base). */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "ligne_liee_id")
    private LigneCommande ligneLiee;

    /** Pack commandé dont la ligne est un composant ; son prix unitaire est alors le prix ventilé. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "pack_commande_id")
    private PackCommande packCommande;

    /** Prestation du catalogue d'où vient la ligne (statistiques) ; libellé, prix et quantité restent figés ici. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "prestation_id")
    private Prestation prestation;

    /** Supplément du catalogue d'où vient la ligne (statistiques, suppression refusée si vendu). */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "supplement_id")
    private Supplement supplement;

    /** Taux de TVA (points de base) figé à la commande ; absent des lignes antérieures. */
    @Column
    private Integer tauxTvaBp;

    /** Stock insuffisant à l'acceptation du devis : à réserver avant l'expédition (E4). */
    @Column(name = "stock_a_reserver", nullable = false)
    private boolean stockAReserver;

    /** Ligne vendue sur commande (V66) : le stock manquait à la commande ; délai promis figé à ce moment. */
    @Column(nullable = false)
    private boolean surCommande;

    private Integer delaiSurCommandeJours;

    /** Prix d'achat chez le fournisseur : administration seulement, jamais montré au client ni exporté. */
    private Long prixAchat;

    /** Fournisseur : administration seulement, jamais montré au client ni exporté. */
    @Column(length = 120)
    private String fournisseur;

    /** Ligne vendue sur commande, avec le délai promis au client (figé). */
    public void marquerSurCommande(int delaiJours) {
        this.surCommande = true;
        this.delaiSurCommandeJours = delaiJours;
    }

    /** Achat chez le fournisseur, saisi par l'administration. */
    public void renseignerAchat(Long prixAchat, String fournisseur) {
        this.prixAchat = prixAchat;
        this.fournisseur = fournisseur;
    }

    @Column(nullable = false, length = 200)
    private String nomProduit;

    @Column(nullable = false, length = 64)
    private String sku;

    @Column(nullable = false, length = 150)
    private String libelleVariante;

    @Column(length = 500)
    private String imageUrl;

    @Column(nullable = false)
    private long prixUnitaire;

    @Column(nullable = false)
    private int quantite;

    @Column(nullable = false)
    private long totalLigne;

    LigneCommande(Commande commande, VarianteProduit variante, String imageUrl, int quantite) {
        this.commande = commande;
        this.type = TypeLigneCommande.PRODUIT;
        this.variante = variante;
        this.nomProduit = variante.getProduit().getNom();
        this.sku = variante.getSku();
        this.libelleVariante = variante.getLibelle();
        this.imageUrl = imageUrl;
        this.prixUnitaire = variante.getPrix();
        this.quantite = quantite;
        this.totalLigne = Math.multiplyExact(prixUnitaire, (long) quantite);
    }

    /**
     * Ligne de service : libellé, code, prix et quantité figés ici, quelle que soit l'évolution du catalogue de prestations.
     * Le code est conservé dans {@code sku} ; le libellé de variante reste vide.
     */
    LigneCommande(Commande commande, TypeLigneCommande type, LigneCommande ligneLiee, String code, String designation,
                  long prixUnitaire, int quantite) {
        if (type.estProduit()) {
            throw new IllegalArgumentException("Une ligne de produit se crée avec sa variante");
        }
        if (quantite < 1) {
            throw new IllegalArgumentException("La quantité d'une ligne est d'au moins 1");
        }
        if (prixUnitaire < 0) {
            throw new IllegalArgumentException("Le prix d'une ligne n'est jamais négatif");
        }
        if (ligneLiee != null && (ligneLiee.getCommande() != commande || !ligneLiee.getType().estProduit())) {
            throw new IllegalArgumentException("La ligne liée doit être une ligne de produit de la même commande");
        }
        this.commande = commande;
        this.type = type;
        this.ligneLiee = ligneLiee;
        this.nomProduit = designation;
        this.sku = code;
        this.libelleVariante = "";
        this.prixUnitaire = prixUnitaire;
        this.quantite = quantite;
        this.totalLigne = Math.multiplyExact(prixUnitaire, (long) quantite);
    }

    /** À la création de la commande seulement : le prix du produit seul est remplacé par la part du pack. */
    /** Ligne issue d'un devis : libellé et prix acceptés par le client, et non ceux du catalogue du jour. */
    public void figerDepuisDevis(String designation, String libelle, long prix) {
        this.nomProduit = designation;
        this.libelleVariante = libelle;
        this.prixUnitaire = prix;
        this.totalLigne = Math.multiplyExact(prix, (long) quantite);
    }

    public void marquerStockAReserver(boolean aReserver) {
        this.stockAReserver = aReserver;
    }

    void rattacherAuPack(PackCommande pack, long prixVentile) {
        if (pack.getCommande() != commande || prixVentile < 0) {
            throw new IllegalArgumentException("Composant de pack invalide");
        }
        this.packCommande = pack;
        this.prixUnitaire = prixVentile;
        this.totalLigne = Math.multiplyExact(prixVentile, (long) quantite);
    }

    /** Prestation d'un pack : le prix reçu à la création est déjà le prix ventilé. */
    public void rattacherServiceAuPack(PackCommande pack) {
        rattacherAuPack(pack, prixUnitaire);
    }

    public void setSupplement(Supplement supplement) {
        this.supplement = supplement;
    }

    public void setPrestation(Prestation prestation) {
        this.prestation = prestation;
    }

    public boolean estProduit() {
        return type.estProduit();
    }

    /** Fige le taux de TVA appliqué à cette ligne au moment de la commande. */
    public void figerTauxTva(int tauxBp) {
        this.tauxTvaBp = tauxBp;
    }
}
