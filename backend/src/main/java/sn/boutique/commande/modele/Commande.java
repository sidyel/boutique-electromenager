package sn.boutique.commande.modele;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.pack.modele.Pack;
import sn.boutique.compte.modele.Utilisateur;
import sn.boutique.authentification.securite.GenerateurJetons;
import sn.boutique.noyau.audit.EntiteAuditee;
import sn.boutique.noyau.telephone.TelephoneSenegal;

/**
 * Commande d'un client connecté ou invité. Les montants sont recalculés côté serveur
 * (le frontend n'envoie jamais de prix) ; la base vérifie que total = sousTotal + frais − remise.
 */
@Entity
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Commande extends EntiteAuditee {

    /** Numéro lisible : CMD-2026-000123 (voir {@link NumeroCommande}). */
    @Setter(AccessLevel.NONE)
    @Column(nullable = false, unique = true, length = 20)
    private String numero;

    /** Null pour une commande passée en invité. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "utilisateur_id")
    private Utilisateur utilisateur;

    /** Facultatif pour un invité (le téléphone est obligatoire). */
    @Column(length = 254)
    private String emailClient;

    /** Nom de la personne qui commande (et qui retire la commande en boutique). */
    @Column(length = 120)
    private String nomClient;

    /** Format E.164 : +221XXXXXXXXX. */
    @Setter(AccessLevel.NONE)
    @Column(nullable = false, length = 13)
    private String telephoneClient;

    /** Copie figée ; absente pour un retrait en magasin. */
    @Embedded
    private AdresseLivraison adresseLivraison;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "zone_livraison_id")
    private ZoneLivraison zoneLivraison;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ModeLivraison modeLivraison;

    @Column(nullable = false)
    private long sousTotal;

    @Column(nullable = false)
    private long fraisLivraison;

    @Column(nullable = false)
    private long remise;

    @Column(nullable = false)
    private long total;

    @Column(length = 40)
    private String codePromo;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ModePaiement modePaiement;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private StatutCommande statut = StatutCommande.EN_ATTENTE_PAIEMENT;

    @Embedded
    private AttributionMarketing attribution = new AttributionMarketing();

    /** Fin de la réservation du stock tant que la commande attend un paiement ou une confirmation. */
    private Instant expireLe;

    /**
     * Depuis quand une échéance reste impayée après le délai de grâce alors que le client avait déjà versé (V56) : la
     * commande est « en retard à traiter », l'équipe décide (prolonger, ou annuler et rembourser).
     */
    @Column(name = "retard_depuis")
    private Instant retardDepuis;

    /** Parcours sur commande (V66) : vide pour une commande ordinaire. */
    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    @Column(name = "sur_commande_etape", length = 20)
    private EtapeSurCommande surCommandeEtape;

    /** Le client a choisi de tout payer d'avance au lieu de l'acompte. */
    @Column(name = "sur_commande_paiement_complet", nullable = false)
    private boolean surCommandePaiementComplet;

    /** L'équipe a été alertée d'une vérification en retard (une seule alerte). */
    @Column(name = "sur_commande_alerte_le")
    private Instant surCommandeAlerteLe;

    @Column(name = "sur_commande_verifiee_le")
    private Instant surCommandeVerifieeLe;

    @Column(name = "acompte_demande_le")
    private Instant acompteDemandeLe;

    /** Heure limite de l'acompte annoncée au client. */
    @Column(name = "acompte_limite_le")
    private Instant acompteLimiteLe;

    /** Le client et l'équipe ont été prévenus que l'heure limite est passée. */
    @Column(name = "acompte_limite_prevenu_le")
    private Instant acompteLimitePrevenuLe;

    /** « Paiement à vérifier » (le client dit avoir payé, ou l'équipe) : bloque l'annulation automatique. */
    @Column(name = "paiement_a_verifier_le")
    private Instant paiementAVerifierLe;

    @Column(name = "paiement_a_verifier_par", length = 120)
    private String paiementAVerifierPar;

    @Column(name = "paiement_declare_reference", length = 80)
    private String paiementDeclareReference;

    /** Après l'annonce d'une nouvelle date, le client a demandé l'annulation (remboursement de ce qu'il a versé). */
    @Column(name = "annulation_demandee_le")
    private Instant annulationDemandeeLe;

    /**
     * Une facture est en cours de création chez le prestataire, jusqu'à cette date : une autre requête attend ou
     * réutilise le résultat au lieu d'en créer une seconde. Null hors création.
     */
    private Instant paiementEnCoursJusqua;

    /**
     * Empreinte SHA-256 du jeton du lien de suivi sans compte ({@code /suivi/{jeton}}). Le jeton lui-même n'est
     * jamais stocké : il n'existe qu'au moment où il est généré, puis dans le lien envoyé au client.
     */
    @Setter(AccessLevel.NONE)
    @Column(length = 64)
    private String empreinteJetonSuivi;

    /**
     * Écart d'encaissement à régulariser (FCFA) : total de la commande moins le montant réellement encaissé à la
     * livraison. 0 : rien à régulariser. Régularisé plus tard par un avoir ou un encaissement complémentaire.
     */
    private long ecartEncaissement;

    /** Motif structuré de l'annulation (statistiques), null si la commande n'est pas annulée. */
    @Enumerated(EnumType.STRING)
    @Column(length = 30)
    private MotifAnnulation motifAnnulation;

    /** Précision libre du service client (obligatoire pour le motif « Autre »). */
    @Column(length = 500)
    private String precisionAnnulation;

    /** Date de la régularisation de l'écart (phase 6). */
    private Instant ecartRegulariseLe;

    /** Écart clôturé en perte (V27) : montant perdu, motif, auteur et date. Null si l'écart n'a pas été clôturé ainsi. */
    private Long ecartPerteMontant;

    @Column(length = 500)
    private String ecartPerteMotif;

    @Column(length = 120)
    private String ecartPertePar;

    private Instant ecartPerteLe;

    /** Événement « achat » des régies publicitaires déjà émis. */
    private Instant achatSuiviLe;

    @OneToMany(mappedBy = "commande", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id ASC")
    private List<LigneCommande> lignes = new ArrayList<>();

    /** Packs commandés ; leurs composants sont dans {@link #lignes}. */
    @OneToMany(mappedBy = "commande", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id ASC")
    private List<PackCommande> packs = new ArrayList<>();

    @OneToMany(mappedBy = "commande", cascade = CascadeType.ALL)
    @OrderBy("dateCreation ASC")
    private List<HistoriqueStatutCommande> historique = new ArrayList<>();

    @OneToMany(mappedBy = "commande", cascade = CascadeType.ALL)
    @OrderBy("dateCreation ASC")
    private List<Paiement> paiements = new ArrayList<>();

    public Commande(String numero, String emailClient, String telephoneClient,
                    ModeLivraison modeLivraison, ModePaiement modePaiement) {
        this.numero = numero;
        this.emailClient = emailClient;
        setTelephoneClient(telephoneClient);
        this.modeLivraison = modeLivraison;
        this.modePaiement = modePaiement;
    }

    public void setTelephoneClient(String telephone) {
        this.telephoneClient = TelephoneSenegal.normaliserOuEchouer(telephone);
    }

    /**
     * Ajoute une ligne avec une copie figée du produit (nom, SKU, libellé, image, prix).
     * La variante reste référencée : une variante commandée ne peut plus être supprimée.
     */
    public LigneCommande ajouterLigne(VarianteProduit variante, String imageUrl, int quantite) {
        LigneCommande ligne = new LigneCommande(this, variante, imageUrl, quantite);
        lignes.add(ligne);
        return ligne;
    }

    /** Composant d'un pack : même copie figée du produit, au prix <em>ventilé</em>. */
    public LigneCommande ajouterLigneDePack(PackCommande pack, VarianteProduit variante, String imageUrl,
                                            long prixVentile, int quantite) {
        LigneCommande ligne = ajouterLigne(variante, imageUrl, quantite);
        ligne.rattacherAuPack(pack, prixVentile);
        return ligne;
    }

    public PackCommande ajouterPack(Pack pack, String imageUrl, int quantite, boolean remiseAutorisee) {
        PackCommande commande = new PackCommande(this, pack, imageUrl, quantite, remiseAutorisee);
        packs.add(commande);
        return commande;
    }

    /**
     * Ajoute une ligne de service (prestation, supplément, déplacement, ligne libre). La ligne de produit concernée,
     * si elle est donnée, doit appartenir à cette commande (vérifié ici et par une clé étrangère composite en base).
     */
    public LigneCommande ajouterLigneService(TypeLigneCommande type, LigneCommande ligneLiee, String code,
                                             String designation, long prixUnitaire, int quantite) {
        LigneCommande ligne = new LigneCommande(this, type, ligneLiee, code, designation, prixUnitaire, quantite);
        lignes.add(ligne);
        return ligne;
    }

    /** Les lignes de produit seulement : stock, flux, retours et statistiques par produit ne voient que celles-là. */
    public List<LigneCommande> lignesProduit() {
        return lignes.stream().filter(LigneCommande::estProduit).toList();
    }

    /** Recalcule sous-total et total à partir des lignes, des frais et de la remise. */
    /** Un produit du devis attend encore son stock : la commande ne peut ni partir ni être livrée. */
    public boolean estSurCommande() {
        return surCommandeEtape != null;
    }

    public boolean stockAReserver() {
        return lignesProduit().stream().anyMatch(LigneCommande::isStockAReserver);
    }

    public void recalculerTotaux() {
        this.sousTotal = lignes.stream().mapToLong(LigneCommande::getTotalLigne).sum();
        this.total = Math.max(0, sousTotal + fraisLivraison - remise);
    }

    /** Statut de départ à la création : première entrée de l'historique (sans ancien statut). */
    public void initialiserStatut(StatutCommande statutInitial, String auteur, String commentaire) {
        this.statut = statutInitial;
        historique.add(new HistoriqueStatutCommande(this, null, statutInitial, auteur, commentaire));
    }

    /** Génère un nouveau jeton de suivi, remplace l'ancien (son lien cesse de fonctionner) et le renvoie. */
    public String renouvelerJetonSuivi() {
        String jeton = GenerateurJetons.generer();
        this.empreinteJetonSuivi = GenerateurJetons.empreinte(jeton);
        return jeton;
    }

    /** Vrai tant que la commande réserve du stock sans être réglée ni confirmée. */
    public boolean enAttente() {
        return statut == StatutCommande.EN_ATTENTE_PAIEMENT || statut == StatutCommande.EN_ATTENTE_CONFIRMATION;
    }

    /** Change le statut et garde la trace du changement. */
    public HistoriqueStatutCommande changerStatut(StatutCommande nouveau, String auteur, String commentaire) {
        HistoriqueStatutCommande entree = new HistoriqueStatutCommande(this, statut, nouveau, auteur, commentaire);
        historique.add(entree);
        this.statut = nouveau;
        return entree;
    }
}
