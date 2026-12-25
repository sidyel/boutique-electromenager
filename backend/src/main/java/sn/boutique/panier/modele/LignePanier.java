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
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.installation.modele.Prestation;
import sn.boutique.noyau.audit.EntiteAuditee;

/**
 * Ligne de panier. Le prix facturé est toujours relu sur la variante ; {@code prixVu} est seulement le prix
 * que le client a vu (à l'ajout ou à sa dernière acceptation) : s'il diffère, le client est prévenu avant de
 * payer (V16).
 */
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LignePanier extends EntiteAuditee {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "panier_id", nullable = false)
    private Panier panier;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "variante_id", nullable = false)
    private VarianteProduit variante;

    @Setter
    @Column(nullable = false)
    private int quantite;

    @Column(nullable = false)
    private long prixVu;

    /** Le client veut l'installation de ce produit (prestation de la variante, en même quantité). */
    @Column(nullable = false)
    private boolean avecInstallation;

    /**
     * Prix unitaire de l'installation que le client a vu en la choisissant (V63). Vide sur une ligne écrite par une
     * version antérieure : le prix de la prestation du produit fait alors foi ({@link #prixInstallationVuEffectif()}).
     */
    private Long prixInstallationVu;

    LignePanier(Panier panier, VarianteProduit variante, int quantite) {
        this.panier = panier;
        this.variante = variante;
        this.quantite = quantite;
        this.prixVu = variante.getPrix();
    }

    /** Le client a vu (ou accepté) le prix actuel de la variante. */
    public void accepterPrixActuel() {
        this.prixVu = variante.getPrix();
    }

    /** Fusion d'un panier invité : la ligne garde le prix que le client avait vu. */
    public void restaurerPrixVu(long prix) {
        this.prixVu = prix;
    }

    public boolean prixModifie() {
        return prixVu != variante.getPrix();
    }

    /** Le client choisit l'installation en voyant ce prix unitaire. */
    public void choisirInstallation(long prixVuParLeClient) {
        this.avecInstallation = true;
        this.prixInstallationVu = prixVuParLeClient;
    }

    public void retirerInstallation() {
        this.avecInstallation = false;
        this.prixInstallationVu = null;
    }

    /** Fusion d'un panier invité : l'installation choisie garde le prix que le client avait vu (même vide). */
    public void restaurerInstallation(Long prixVuParLeClient) {
        this.avecInstallation = true;
        this.prixInstallationVu = prixVuParLeClient;
    }

    /**
     * Le client accepte l'installation telle qu'elle est aujourd'hui : son nouveau prix, ou son retrait si elle n'est
     * plus proposée pour cette variante.
     */
    public void accepterInstallationActuelle() {
        if (!avecInstallation) {
            return;
        }
        Prestation actuelle = variante.prestationActive();
        if (actuelle == null) {
            retirerInstallation();
        } else {
            this.prixInstallationVu = actuelle.getPrix();
        }
    }

    /**
     * Prix unitaire d'installation que le client a vu : celui enregistré, sinon (ligne écrite par une version antérieure)
     * celui de la prestation du produit, seul prix qu'elle affichait ; {@code null} si aucun n'est connu.
     */
    public Long prixInstallationVuEffectif() {
        if (prixInstallationVu != null) {
            return prixInstallationVu;
        }
        Prestation duProduit = variante.getProduit().getPrestation();
        return duProduit == null ? null : duProduit.getPrix();
    }
}
