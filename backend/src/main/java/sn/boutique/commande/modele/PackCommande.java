package sn.boutique.commande.modele;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import sn.boutique.noyau.audit.EntiteAuditee;
import sn.boutique.pack.modele.Pack;

/**
 * Pack commandé, figé (nom, SKU, prix, quantité). Ses composants sont des lignes ordinaires de la commande qui le
 * désignent : leurs prix ventilés somment exactement à {@code total} (docs/decisions/0018).
 */
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PackCommande extends EntiteAuditee {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "commande_id", nullable = false)
    private Commande commande;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "pack_id", nullable = false)
    private Pack pack;

    @Column(nullable = false, length = 200)
    private String nom;

    @Column(nullable = false, length = 64)
    private String sku;

    @Column(nullable = false, length = 220)
    private String slug;

    @Column(length = 500)
    private String imageUrl;

    @Column(nullable = false)
    private long prixUnitaire;

    @Column(nullable = false)
    private int quantite;

    @Column(nullable = false)
    private long total;

    /** Le code promo de la commande autorise ce pack : la facture peut y répartir une part de la remise. */
    @Column(nullable = false)
    private boolean remiseAutorisee;

    @Column(nullable = false)
    private int dureeCreneaux;

    PackCommande(Commande commande, Pack pack, String imageUrl, int quantite, boolean remiseAutorisee) {
        this.commande = commande;
        this.pack = pack;
        this.nom = pack.getNom();
        this.sku = pack.getSku();
        this.slug = pack.getSlug();
        this.imageUrl = imageUrl;
        this.prixUnitaire = pack.getPrix();
        this.quantite = quantite;
        this.total = Math.multiplyExact(prixUnitaire, (long) quantite);
        this.remiseAutorisee = remiseAutorisee;
        this.dureeCreneaux = pack.getDureeCreneaux();
    }

    /** En-tête de groupe des factures, e-mails et pages de commande. */
    public String intitule() {
        String intitule = "Pack : " + nom;
        return quantite > 1 ? intitule + " (× " + quantite + ")" : intitule;
    }
}
