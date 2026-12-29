package sn.boutique.contenu.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import sn.boutique.contenu.modele.BoutonPrincipalFiche;
import sn.boutique.contenu.modele.ElementConfiance;
import sn.boutique.contenu.modele.FraisRetour;
import sn.boutique.contenu.modele.HoraireOuverture;
import sn.boutique.marketing.modele.DevisePublicite;

/**
 * Paramètres du site tels que les voit l'écran d'administration, rangés par section. Chaque section sert aussi de
 * corps de requête à son {@code PUT} ; la {@code version} (verrou optimiste) et la confirmation d'un avertissement
 * voyagent en paramètres de requête.
 * <p>
 * Les mentions légales de facture et les messages de l'équipe ont leurs propres routes
 * ({@code /facturation}, {@code /commandes}).
 */
public record ParametresSiteAdmin(
        long version,
        Instant dateModification,
        Identite identite,
        Coordonnees coordonnees,
        BoutiquePhysique boutiquePhysique,
        Retours retours,
        Livraison livraison,
        PaiementLivraison paiementLivraison,
        Promesses promesses,
        FicheProduit ficheProduit,
        Suivi suivi,
        SurCommande surCommande,
        ModesPaiementActifs modesPaiement,
        List<Point> preparation) {

    /** Les adresses d'images sont en lecture seule : elles changent par envoi de fichier. */
    public record Identite(@NotBlank @Size(max = 80) String nomSite, String logoUrl, String logoSombreUrl,
                           String faviconUrl, String imagePartageUrl) {
    }

    /** Téléphone et WhatsApp en saisie libre (06 / +221 / espaces) : le serveur les met au format international. */
    public record Coordonnees(
            @Size(max = 20) String telephone,
            @Size(max = 20) String whatsapp,
            @Size(max = 254) @jakarta.validation.constraints.Email String email,
            @Size(max = 255) String adresse,
            @Size(max = 255) String horaires,
            @NotNull @Size(max = 8) Map<String, @Size(max = 300) String> reseauxSociaux) {
    }

    public record BoutiquePhysique(
            boolean active,
            @Size(max = 200) String rue,
            @Size(max = 100) String ville,
            @Size(max = 100) String region,
            @Size(max = 10) String codePostal,
            BigDecimal latitude,
            BigDecimal longitude,
            @NotNull @Size(max = 14) List<@Valid HoraireOuverture> horaires) {
    }

    public record Retours(boolean acceptes, @Min(1) @Max(365) Integer delaiJours, @NotNull FraisRetour frais,
                          boolean enBoutique, boolean parLivreur) {
    }

    /** Délai affiché près du bouton d'achat. Les zones et tarifs ont leur écran ({@code /zones-livraison}). */
    public record Livraison(@Size(max = 120) String delaiAffiche) {
    }

    /** Réglages sensibles : modification réauthentifiée (TOTP). */
    public record PaiementLivraison(boolean actif, @Min(0) long montantMax,
                                    @Min(1) @Max(20) int maxNonConfirmees,
                                    @Min(1) @Max(168) int delaiAnnulationHeures,
                                    @Min(5) @Max(1440) int delaiPaiementMobileMinutes) {
    }

    /**
     * Vente sur commande (sensible : réauthentification). Coupée, rien ne change sur le site.
     *
     * @param acompteEncaissable lecture seule : paiement en ligne configuré, ou un numéro marchand Wave ou Orange Money
     *                           (section « Interventions ») ; sans lui, les produits cochés proposent un devis
     */
    public record SurCommande(boolean active, @Min(1) @Max(100) int acomptePourcent, @Min(1) @Max(99) int quantiteMax,
                              @Min(1) @Max(168) int delaiVerificationHeures, @Min(1) @Max(240) int delaiAcompteHeures,
                              @Min(1) @Max(168) int delaiAnnulationHeures, boolean acompteEncaissable) {
    }

    public record Promesses(@Size(max = 120) String messageBarreSuperieure,
                            @NotNull @Size(max = 6) List<@Valid ElementConfianceSaisi> elementsConfiance) {
    }

    public record ElementConfianceSaisi(ElementConfiance.IconeConfiance icone, @Size(max = 80) String titre,
                                        @Size(max = 160) String texte) {
    }

    /** {@code seuilMeilleuresVentes} null : valeur par défaut ({@code seuilParDefaut}) de la configuration. */
    public record FicheProduit(@NotNull BoutonPrincipalFiche boutonPrincipal, @Min(1) @Max(99) int quantiteMaxParLigne,
                               boolean avisReservesAuxAcheteurs, @Min(1) @Max(1000) Integer seuilMeilleuresVentes,
                               Integer seuilParDefaut) {
    }

    /**
     * Suivi publicitaire : identifiants publics, nom de la conversion Google Ads importée hors ligne, devise des envois
     * et délai d'alerte des conversions en échec. Devise ou délai absents : valeur actuelle conservée.
     */
    public record Suivi(
            @Pattern(regexp = "^$|^GTM-[A-Z0-9]{4,12}$", message = "Format attendu : GTM-XXXXXXX") String idGoogleTagManager,
            @Pattern(regexp = "^$|^G-[A-Z0-9]{4,15}$", message = "Format attendu : G-XXXXXXXXXX") String idGa4,
            @Pattern(regexp = "^$|^AW-[0-9]{6,15}$", message = "Format attendu : AW-123456789") String idGoogleAds,
            @Size(max = 100) String libelleConversionAchat,
            @Pattern(regexp = "^$|^[0-9]{10,20}$", message = "Le pixel Meta est un nombre de 10 à 20 chiffres") String idPixelMeta,
            @Size(max = 100) @Pattern(regexp = "^[A-Za-z0-9_=-]*$", message = "Caractères autorisés : lettres, chiffres, - _ =") String codeVerificationGoogle,
            @Size(max = 100) @Pattern(regexp = "^[A-Za-z0-9_=-]*$", message = "Caractères autorisés : lettres, chiffres, - _ =") String codeVerificationMeta,
            @Size(max = 100) @Pattern(regexp = "^$|^[^=+@\\-\\r\\n][^\\r\\n]*$", message = "Le nom ne doit pas commencer par = + - ou @") String nomConversionHorsLigne,
            DevisePublicite deviseMeta,
            DevisePublicite deviseGoogle,
            @Min(1) @Max(168) Integer delaiAlerteConversionsHeures) {
    }

    /** Moyens de paiement réellement proposés aux clients en ce moment. */
    public record ModesPaiementActifs(boolean mobileMoney, boolean carte, boolean livraison) {
    }

    /**
     * Ce qui manque encore pour démarrer en production.
     *
     * @param gravite BLOQUANT (le site ne peut pas ouvrir), RECOMMANDE (à faire vite), INFO
     * @param section section de l'écran où corriger
     */
    public record Point(String code, String section, Gravite gravite, String message) {
        public enum Gravite { BLOQUANT, RECOMMANDE, INFO }
    }
}
