package sn.boutique.relationclient.dto;

import java.time.Instant;
import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import sn.boutique.apresvente.modele.MotifSav;
import sn.boutique.apresvente.modele.StatutSav;

/** Écrans de relation client du back-office (6f-3) : clients, blocages, avis, SAV, journal des conversions. */
public final class RelationClient {

    private RelationClient() {
    }

    // ------------------------------------------------------------------------------------------------ blocages

    public record Blocage(Long id, String telephone, String motif, String bloquePar, Instant dateBlocage, boolean leve,
                          String motifLevee, String levePar, Instant dateLevee) {
    }

    /** {@code telephone} est normalisé côté serveur (+221…). Le motif est obligatoire : il sera relu par l'équipe. */
    public record BlocageRequete(@NotBlank @Size(max = 30) String telephone, @NotBlank @Size(min = 5, max = 500) String motif) {
    }

    public record LeveeRequete(@NotBlank @Size(min = 5, max = 500) String motif) {
    }

    // ------------------------------------------------------------------------------------------------ clients

    public record ClientLigne(Long id, String prenom, String nom, String email, String telephone, Instant dateInscription,
                              boolean actif, long nombreCommandes, long totalCommandes, boolean consentementMarketing,
                              boolean paiementLivraisonBloque) {
    }

    public record CommandeClient(String numero, String statut, long total, String modePaiement, Instant dateCreation) {
    }

    public record AvisClient(Long id, String produitNom, int note, String statut, Instant dateCreation) {
    }

    public record SavClient(Long id, String commandeNumero, MotifSav motif, StatutSav statut, Instant dateCreation) {
    }

    public record DecisionConsentement(boolean consentement, String source, Instant date) {
    }

    public record ClientFiche(Long id, String prenom, String nom, String email, boolean emailVerifie, String telephone,
                              Instant dateInscription, boolean actif, boolean consentementMarketing, Instant dateConsentement,
                              String sourceConsentement, List<DecisionConsentement> historiqueConsentement,
                              long nombreCommandes, long totalCommandes, List<CommandeClient> commandes, List<AvisClient> avis,
                              List<SavClient> sav, Blocage blocageActif, List<Blocage> historiqueBlocages) {
    }

    // ------------------------------------------------------------------------------------------------ avis

    /**
     * Avis à modérer. {@code signature} est le nom <strong>tel qu'il apparaîtra au public</strong> (ADR 0004 §3 : « Prénom I. »,
     * « Client vérifié » ou « Client »).
     */
    public record AvisAdmin(Long id, long version, Long produitId, String produitNom, String produitSlug, Long clientId,
                            String signature, int note, String titre, String commentaire, List<String> photos,
                            boolean achatVerifie, String statut, String motifRejet, String reponseBoutique, Instant dateReponse,
                            Instant dateCreation, Instant dateModeration) {
    }

    public record DecisionAvisRequete(@NotNull Long version) {
    }

    public record RejetAvisRequete(@NotNull Long version, @NotBlank @Size(min = 5, max = 500) String motif) {
    }

    /** {@code reponse} vide : la réponse est retirée. */
    public record ReponseAvisRequete(@NotNull Long version, @Size(max = 1000) String reponse) {
    }

    // ------------------------------------------------------------------------------------------------ SAV

    public record SavLigne(Long id, String commandeNumero, String clientNom, MotifSav motif, StatutSav statut, long nombreMessages,
                           boolean creeeParEquipe, Instant dateCreation, Instant dateModification, sn.boutique.apresvente.modele.ObjetSav objet,
                           boolean payante, String garantie) {
    }

    public record MessageSavAdmin(Long id, String nomAuteur, boolean deLaBoutique, boolean noteInterne, String contenu,
                                  Instant date) {
    }

    public record LigneSav(Long id, String nomProduit, String sku, int quantite) {
    }

    public record SavDetail(Long id, long version, Long commandeId, String commandeNumero, String commandeStatut, Long clientId,
                            String clientNom, String clientEmail, String clientTelephone, LigneSav ligne, MotifSav motif,
                            String description, List<String> photos, StatutSav statut, boolean creeeParEquipe,
                            List<MessageSavAdmin> messages, Instant dateCreation, Instant dateModification,
                            sn.boutique.apresvente.modele.ObjetSav objet, String garantie, java.time.LocalDate garantieJusquAu,
                            boolean payante, long montantEstime, String motifRefus, List<String> photosClient, PassageSav passage) {
    }

    public record CreationSavRequete(@NotNull Long commandeId, Long ligneCommandeId, @NotNull MotifSav motif,
                                     @NotBlank @Size(max = 4000) String description) {
    }

    public record MessageSavRequete(@NotNull Long version, @NotBlank @Size(max = 4000) String contenu, boolean noteInterne) {
    }

    /** @param motif obligatoire pour refuser une demande : il est communiqué au client */
    public record StatutSavRequete(@NotNull Long version, @NotNull StatutSav statut, @Size(max = 1000) String motif) {
    }

    /** Intervention prévue pour la demande. */
    public record PassageSav(Long rendezVousId, java.time.LocalDate date, String creneau, Long technicienId, String technicien,
                             String etape) {
    }

    public record InterventionSavRequete(@NotNull java.time.LocalDate date, @NotNull sn.boutique.installation.modele.Creneau creneau,
                                         @NotNull Long technicienId) {
    }

    /** Commande proposée à la saisie d'une demande : {@code eligible} faux si elle n'est pas expédiée ni livrée. */
    public record CommandeSav(Long id, String numero, String statut, String nomClient, String telephone,
                              java.time.Instant dateCreation, boolean eligible, List<LigneSav> lignes) {
    }

    public record PhotoSav(String url, int total) {
    }

    // ------------------------------------------------------------------------------------------------ conversions

    public record ConversionLigne(Long id, String commandeNumero, String plateforme, String evenement, String idEvenement,
                                  String statut, int nombreTentatives, Instant prochaineTentative, String reponse,
                                  Instant dateCreation, Instant dateModification) {
    }

    /** Nombre d'envois par état : lecture rapide de la santé du suivi publicitaire. */
    public record ResumeConversions(long enAttente, long envoyees, long echouees, long abandonnees) {
    }

    public record PageConversions(List<ConversionLigne> elements, int page, int taille, long totalElements, int totalPages,
                                  ResumeConversions resume) {
    }
}
