package sn.boutique.marketing.dto;

import java.time.Instant;
import java.util.List;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import sn.boutique.marketing.modele.TypeCodePromo;

/** Codes promo dans le back-office (6f-1) : requêtes et réponses. */
public final class CodePromoAdmin {

    private CodePromoAdmin() {
    }

    /**
     * {@code etat} : ACTIF (utilisable maintenant), PROGRAMME (date de début à venir), EXPIRE (date de fin passée),
     * EPUISE (plafond d'utilisations atteint) ou INACTIF (désactivé à la main).
     */
    public record Ligne(Long id, String code, TypeCodePromo type, long valeur, Instant dateDebut, Instant dateFin,
                        Integer utilisationsMax, int nombreUtilisations, boolean actif, String etat) {
    }

    /** Commandes non annulées passées avec ce code : nombre, remises accordées et chiffre d'affaires (FCFA). */
    public record Statistiques(long commandes, long remiseTotale, long chiffreAffaires) {
    }

    public record CategorieCiblee(Long id, String nom) {
    }

    public record Detail(Long id, long version, String code, TypeCodePromo type, long valeur, long montantMinimum,
                         Instant dateDebut, Instant dateFin, Integer utilisationsMax, Integer utilisationsParClient,
                         int nombreUtilisations, boolean actif, String etat, List<CategorieCiblee> categories,
                         Statistiques statistiques, boolean autorisePacks) {
    }

    /**
     * {@code valeur} : pourcentage (1 à 100) ou montant en FCFA ; ignorée (0) pour la livraison offerte.
     * {@code categorieIds} vide : tout le catalogue. {@code version} : celle lue, obligatoire à la modification.
     */
    public record Requete(
            @NotBlank @Size(min = 3, max = 40) String code,
            @NotNull TypeCodePromo type,
            @Min(0) @Max(100_000_000) long valeur,
            @Min(0) @Max(1_000_000_000) long montantMinimum,
            Instant dateDebut,
            Instant dateFin,
            @Min(1) @Max(1_000_000) Integer utilisationsMax,
            @Min(1) @Max(1_000) Integer utilisationsParClient,
            @Size(max = 200) List<Long> categorieIds,
            boolean actif,
            // absent : le code ne s'applique pas aux packs
            Boolean autorisePacks,
            Long version) {
    }
}
