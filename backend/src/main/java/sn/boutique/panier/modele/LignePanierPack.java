package sn.boutique.panier.modele;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import sn.boutique.noyau.audit.EntiteAuditee;
import sn.boutique.pack.modele.Pack;

/** Un pack dans le panier : un seul article, de composition non modifiable. */
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LignePanierPack extends EntiteAuditee {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "panier_id", nullable = false)
    private Panier panier;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "pack_id", nullable = false)
    private Pack pack;

    @Setter
    @Column(nullable = false)
    private int quantite;

    @Column(nullable = false)
    private long prixVu;

    LignePanierPack(Panier panier, Pack pack, int quantite) {
        this.panier = panier;
        this.pack = pack;
        this.quantite = quantite;
        this.prixVu = pack.getPrix();
    }

    public void accepterPrixActuel() {
        this.prixVu = pack.getPrix();
    }

    public void restaurerPrixVu(long prix) {
        this.prixVu = prix;
    }

    public boolean prixModifie() {
        return prixVu != pack.getPrix();
    }
}
