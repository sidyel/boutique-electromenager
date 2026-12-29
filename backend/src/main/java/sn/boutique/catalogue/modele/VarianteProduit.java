package sn.boutique.catalogue.modele;

import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import sn.boutique.installation.modele.Prestation;
import sn.boutique.noyau.audit.EntiteAuditee;

/**
 * Déclinaison vendable d'un produit (« 16 Go / 512 Go / Gris »).
 * Le SKU est l'identifiant utilisé dans les flux produits et le suivi publicitaire.
 * Le verrou optimiste ({@code version}) protège le stock contre les écritures concurrentes.
 */
@Entity
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class VarianteProduit extends EntiteAuditee {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "produit_id", nullable = false)
    private Produit produit;

    @Column(nullable = false, unique = true, length = 64)
    private String sku;

    @Column(nullable = false, length = 150)
    private String libelle;

    /** Attributs de déclinaison : {"couleur": "Gris", "puissance": "1,5 CV"}. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private Map<String, String> attributs = new LinkedHashMap<>();

    /** Prix en FCFA. */
    @Column(nullable = false)
    private long prix;

    /** Prix habituel en FCFA, affiché barré (facultatif). */
    private Long prixBarre;

    @Column(nullable = false)
    private int stock;

    @Column(nullable = false)
    private int seuilAlerte = 2;

    private Integer poidsGrammes;

    /** Quantité maximale par commande pour cette variante (V16) ; absente : réglage du site. */
    private Integer quantiteMax;

    /**
     * Vendue « sur commande » quand le stock ne suffit pas (V66) : seulement si la vente sur commande est activée sur le
     * site. En stock, la variante se vend toujours normalement.
     */
    @Column(nullable = false)
    private boolean surCommande;

    /** Délai d'approvisionnement annoncé, en jours calendaires après l'acompte (1 à 90) ; obligatoire si sur commande. */
    private Integer delaiSurCommandeJours;

    /** Code-barres propre à cette configuration (V39) ; absent : celui du produit. */
    @Column(length = 14)
    private String gtin;

    /** Référence fabricant propre à cette configuration (V39) ; absente : celle du produit. */
    @Column(length = 70)
    private String mpn;

    /** Remplace la classe de livraison du produit quand elle est renseignée. */
    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    @Column(length = 20)
    private ClasseLivraison classeLivraison;

    /** La sienne, sinon celle du produit ; {@code null} si aucune n'est renseignée. */
    public ClasseLivraison classeLivraisonEffective() {
        return classeLivraison != null ? classeLivraison : produit.getClasseLivraison();
    }

    /**
     * Prestation d'installation propre à cette variante (V63) ; absente : celle du produit, sauf si
     * {@link #sansInstallation}. Renseignée, elle s'applique seule, même désactivée (plus d'installation alors).
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "prestation_id")
    private Prestation prestation;

    /** Aucune installation proposée en ligne pour cette variante (V63 ; exclusif d'une prestation propre). */
    @Column(nullable = false)
    private boolean sansInstallation;

    @Column(nullable = false)
    private boolean actif = true;

    /** Active au moins une fois dans un produit actif (V28, tenu par déclencheur) : le SKU est alors figé. */
    @Setter(AccessLevel.NONE)
    @Column(name = "deja_publiee", insertable = false, updatable = false)
    private boolean dejaPubliee;

    @Version
    @Setter(AccessLevel.NONE)
    @Column(nullable = false)
    private long version;

    /**
     * Prestation qui s'applique à cette variante : aucune si « sans installation », sinon la sienne, sinon celle du
     * produit. Une prestation propre ne retombe jamais sur celle du produit, même désactivée.
     */
    public Prestation prestationEffective() {
        if (sansInstallation) {
            return null;
        }
        return prestation != null ? prestation : produit.getPrestation();
    }

    /** {@link #prestationEffective()} si elle est active : l'installation proposée en ligne pour cette variante. */
    public Prestation prestationActive() {
        Prestation effective = prestationEffective();
        return effective != null && effective.isActif() ? effective : null;
    }

    /** Réglage d'installation propre : « PRODUIT », « AUCUNE » ou le code de la prestation (import, export, journal). */
    public String reglageInstallation() {
        return sansInstallation ? "AUCUNE" : prestation == null ? "PRODUIT" : prestation.getCode();
    }

    /** GTIN à publier : celui de la variante, sinon celui du produit. */
    public String gtinEffectif() {
        return gtin != null ? gtin : produit.getGtin();
    }

    /** MPN à publier : celui de la variante, sinon celui du produit. */
    public String mpnEffectif() {
        return mpn != null ? mpn : produit.getMpn();
    }

    VarianteProduit(Produit produit, String sku, String libelle, long prix, int stock) {
        this.produit = produit;
        this.sku = sku;
        this.libelle = libelle;
        this.prix = prix;
        this.stock = stock;
    }
}
