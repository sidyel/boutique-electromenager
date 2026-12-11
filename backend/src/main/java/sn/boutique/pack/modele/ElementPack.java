package sn.boutique.pack.modele;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.installation.modele.Prestation;
import sn.boutique.noyau.audit.EntiteAuditee;

/** Un élément d'un pack : une variante <em>ou</em> une prestation, en quantité (contrainte en base). */
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ElementPack extends EntiteAuditee {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "pack_id", nullable = false)
    private Pack pack;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "variante_id")
    private VarianteProduit variante;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "prestation_id")
    private Prestation prestation;

    @Column(nullable = false)
    private int quantite;

    @Column(nullable = false)
    private int position;

    ElementPack(Pack pack, VarianteProduit variante, Prestation prestation, int quantite, int position) {
        this.pack = pack;
        this.variante = variante;
        this.prestation = prestation;
        this.quantite = quantite;
        this.position = position;
    }

    public boolean estProduit() {
        return variante != null;
    }

    /** Prix unitaire <em>courant</em> de l'élément acheté séparément. */
    public long prixUnitaire() {
        return estProduit() ? variante.getPrix() : prestation.getPrix();
    }

    /** Vendable aujourd'hui, sans regarder le stock. */
    public boolean actif() {
        if (!estProduit()) {
            return prestation.isActif();
        }
        return variante.isActif() && variante.getProduit().isActif() && !variante.getProduit().estRetire()
                && !variante.getProduit().isSurDevis();
    }
}
