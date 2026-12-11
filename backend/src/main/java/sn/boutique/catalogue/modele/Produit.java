package sn.boutique.catalogue.modele;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Version;
import jakarta.persistence.OrderBy;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import sn.boutique.installation.modele.Prestation;
import sn.boutique.noyau.audit.EntiteAuditee;
import sn.boutique.noyau.html.NettoyeurHtml;

/**
 * Produit du catalogue. Le prix et le stock sont portés par ses variantes.
 * <p>
 * {@code prixMinimum} et {@code stockTotal} sont des agrégats des variantes actives,
 * recalculés par un trigger PostgreSQL à chaque modification de variante (voir V2) :
 * ils servent aux tris et filtres sans jointure, et JPA ne les écrit jamais.
 */
@Entity
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Produit extends EntiteAuditee {

    @Column(nullable = false, length = 200)
    private String nom;

    @Column(nullable = false, unique = true, length = 220)
    private String slug;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "marque_id", nullable = false)
    private Marque marque;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "categorie_id", nullable = false)
    private Categorie categorie;

    @Column(length = 500)
    private String descriptionCourte;

    /** HTML nettoyé à l'écriture par liste blanche ({@link NettoyeurHtml}). */
    @Setter(AccessLevel.NONE)
    @Column(columnDefinition = "text")
    private String descriptionLongue;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private EtatProduit etat = EtatProduit.NEUF;

    @Column(nullable = false)
    private int garantieMois;

    /** Code EAN/UPC. */
    @Column(length = 14)
    private String gtin;

    /** Référence fabricant. */
    @Column(length = 70)
    private String mpn;

    /** Encombrement à la livraison ; exigée pour publier (V43). Une variante peut la remplacer. */
    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private ClasseLivraison classeLivraison;

    /** Prestation d'installation proposée avec ce produit (prix fixe par type d'appareil) ; null = aucune. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "prestation_id")
    private Prestation prestation;

    /** Installation obligatoire : la case est cochée d'office et ne se décoche pas (cassette, chambre froide…). */
    @Column(nullable = false)
    private boolean installationObligatoire;

    /** « Sur devis » : ni prix affiché ni ajout au panier, le client demande un devis (E4). */
    @Column(name = "sur_devis", nullable = false)
    private boolean surDevis;

    @Column(nullable = false)
    private boolean actif = true;

    @Column(nullable = false)
    private boolean misEnAvant;

    /** Verrou optimiste (V28) : le formulaire du back-office renvoie la version lue, un écart donne un 409. */
    @Version
    @Setter(AccessLevel.NONE)
    @Column(nullable = false)
    private long version;

    /**
     * Retrait définitif (ADR 0007) : renseignée, le produit n'est plus vendu (301 vers le remplaçant publié,
     * sinon 410) ; null avec {@code actif = false} : simplement masqué (404). Modifiée par {@link #retirer}.
     */
    @Setter(AccessLevel.NONE)
    private Instant dateRetrait;

    /** Produit qui le remplace (successeur) : redirection 301 tant qu'il est publié. */
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "produit_remplacant_id")
    private Produit produitRemplacant;

    @Column(length = 70)
    private String metaTitre;

    @Column(length = 170)
    private String metaDescription;

    @Column(nullable = false, precision = 3, scale = 2, updatable = false)
    private BigDecimal noteMoyenne = BigDecimal.ZERO;

    /** Comme la note : recalculés par les avis, jamais réécrits par une modification de la fiche. */
    @Column(nullable = false, updatable = false)
    private int nombreAvis;

    /**
     * Unités vendues (tri « popularité »), incrémenté à l'émission de la facture et diminué par les avoirs
     * ({@code VentesProduitService}, UPDATE relatif en SQL). {@code updatable = false} : une modification du produit
     * par l'admin ne réécrit jamais ce compteur avec une valeur périmée.
     */
    @Column(nullable = false, updatable = false)
    private int nombreVentes;

    /*
     * ATTENTION — valeurs périmées dans la transaction (prixMinimum, stockTotal).
     * Ces deux champs sont calculés par le trigger PostgreSQL, jamais par Hibernate. Un Produit déjà
     * chargé garde donc les anciennes valeurs après la modification d'une de ses variantes, même
     * après un flush. Tout service qui modifie des variantes puis renvoie le produit (phase 2 :
     * catalogue, phase 6 : admin, stock) doit le relire avant de répondre :
     *     produitDepot.saveAndFlush(produit); entityManager.refresh(produit);
     * ou une nouvelle requête après flush. Un test de service vérifie ce cas (voir ADR 0004).
     */

    /** Prix de la variante active la moins chère (null si aucune). Maintenu par trigger : voir ci-dessus. */
    @Setter(AccessLevel.NONE)
    @Column(insertable = false, updatable = false)
    private Long prixMinimum;

    /** Somme des stocks des variantes actives. Maintenu par trigger : voir ci-dessus. */
    @Setter(AccessLevel.NONE)
    @Column(insertable = false, updatable = false)
    private Integer stockTotal;

    /**
     * Retirer une variante de cette liste la supprime (orphanRemoval). Une variante déjà commandée
     * ne peut pas l'être (clé étrangère ligne_commande en ON DELETE RESTRICT) : on la désactive.
     */
    @OneToMany(mappedBy = "produit", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("prix ASC")
    private List<VarianteProduit> variantes = new ArrayList<>();

    @OneToMany(mappedBy = "produit", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("position ASC")
    private List<MediaProduit> medias = new ArrayList<>();

    @OneToMany(mappedBy = "produit", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<ValeurCaracteristique> caracteristiques = new ArrayList<>();

    public Produit(String nom, String slug, Marque marque, Categorie categorie) {
        this.nom = nom;
        this.slug = slug;
        this.marque = marque;
        this.categorie = categorie;
    }

    /**
     * Retire définitivement le produit du catalogue (il n'est plus publié).
     *
     * @param date        instant du retrait ({@code horloge.instant()})
     * @param remplacant  successeur, ou null
     */
    public void retirer(Instant date, Produit remplacant) {
        if (remplacant == this) {
            throw new IllegalArgumentException("Un produit ne peut pas se remplacer lui-même");
        }
        this.actif = false;
        this.dateRetrait = date;
        this.produitRemplacant = remplacant;
    }

    /** Remet en vente : publié, sans date de retrait ni remplaçant. */
    public void remettreEnVente() {
        this.actif = true;
        this.dateRetrait = null;
        this.produitRemplacant = null;
    }

    public boolean estRetire() {
        return dateRetrait != null;
    }

    public VarianteProduit ajouterVariante(String sku, String libelle, long prix, int stock) {
        VarianteProduit variante = new VarianteProduit(this, sku, libelle, prix, stock);
        variantes.add(variante);
        return variante;
    }

    public MediaProduit ajouterMedia(TypeMedia type, String url, String texteAlternatif) {
        MediaProduit media = new MediaProduit(this, type, url, texteAlternatif, medias.size());
        if (medias.isEmpty() && type == TypeMedia.IMAGE) {
            media.setPrincipal(true);
        }
        medias.add(media);
        return media;
    }

    /**
     * Ajoute une valeur de caractéristique au produit.
     * <p>
     * ATTENTION pour une valeur propre à une variante ({@code valeur.setVariante(…)}) : la variante doit
     * déjà être en base. Hibernate propage l'enregistrement aux collections dans l'ordre alphabétique
     * (caracteristiques avant variantes) : une variante nouvelle serait référencée par NULL au moment de
     * l'INSERT, et deux valeurs de variantes différentes entreraient en collision sur
     * {@code uk_valeur_caracteristique}. Enregistrer d'abord le produit et ses variantes.
     */
    public ValeurCaracteristique ajouterCaracteristique(DefinitionCaracteristique definition) {
        ValeurCaracteristique valeur = new ValeurCaracteristique(this, definition);
        caracteristiques.add(valeur);
        return valeur;
    }

    /** Description longue nettoyée par liste blanche : aucun script ni attribut d'événement en base. */
    public void setDescriptionLongue(String descriptionLongue) {
        this.descriptionLongue = NettoyeurHtml.descriptionProduit(descriptionLongue);
    }
}
