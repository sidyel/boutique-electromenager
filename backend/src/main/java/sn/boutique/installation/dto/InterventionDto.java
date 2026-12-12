package sn.boutique.installation.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import sn.boutique.commande.facture.EncaissementService.MotifEcart;
import sn.boutique.commande.facture.EncaissementService.MoyenEncaissement;
import sn.boutique.installation.modele.Creneau;

/** Ce que voit et envoie le technicien. Les coordonnées du client ne sortent que pour ses interventions. */
public final class InterventionDto {

    private InterventionDto() {
    }

    public enum TypeAction {
        EN_ROUTE, ARRIVE, TERMINER, IMPOSSIBLE
    }

    public enum Moment {
        AVANT, APRES
    }

    public record Appareil(String nom, String variante, int quantite) {
    }

    public record Prestation(String nom, String inclus, int quantite) {
    }

    public record Photo(UUID cle, Moment moment, String url) {
    }

    public record SupplementPose(String nom, String unite, int quantite, long prixUnitaire, long total) {
    }

    /**
     * @param aEncaisser     montant de la commande à encaisser sur place (paiement à la livraison), 0 sinon
     * @param confirmee      faux tant que la commande attend l'appel de confirmation : le technicien ne part pas
     * @param etape          null tant que rien n'a été fait
     */
    public record Intervention(long id, String numero, LocalDate date, Creneau creneau, int dureeCreneaux,
                               String client, String telephone, String adresse, String zone, List<Appareil> appareils,
                               List<Prestation> prestations, long aEncaisser, boolean confirmee, String etape,
                               String signataire, String motif, List<SupplementPose> supplements, List<Photo> photos,
                               boolean surDevis) {
    }

    public record SupplementCatalogue(long id, String nom, String unite, long prix) {
    }

    /** @param genereLe heure du serveur : l'écran dit de quand date ce qu'il affiche hors réseau */
    public record Tournee(Instant genereLe, List<Intervention> interventions, List<SupplementCatalogue> supplements,
                          Marchands marchands) {
    }

    /** Numéros marchands de la boutique ; null : ce moyen de paiement n'est pas proposé sur place. */
    public record Marchands(String wave, String orangeMoney) {
    }

    public record SupplementSaisi(@NotNull Long supplementId, @Min(1) @Max(999) int quantite) {
    }

    /**
     * Une action faite sur le téléphone, éventuellement hors réseau.
     *
     * @param cle                clé choisie par le téléphone : la même action renvoyée n'a qu'un effet
     * @param montantCommande    encaissé pour la commande (paiement à la livraison)
     * @param montantSupplements encaissé pour les suppléments
     */
    public record Action(@NotNull(message = "La clé de l'action est obligatoire") UUID cle,
                         @NotNull(message = "Le type d'action est obligatoire") TypeAction type,
                         Instant faiteLe,
                         @Size(max = 120) String signataire,
                         Boolean atteste,
                         @Size(max = 30) List<@Valid SupplementSaisi> supplements,
                         @PositiveOrZero Long montantCommande,
                         @PositiveOrZero Long montantSupplements,
                         MoyenEncaissement moyen,
                         @Size(max = 100) String moyenPrecision,
                         MotifEcart motifEcart,
                         @Size(max = 300) String motifEcartPrecision,
                         @Size(max = 500) String motif) {
    }

    public record DemandePhoto(@NotNull UUID cle, @NotNull Moment moment) {
    }
}
