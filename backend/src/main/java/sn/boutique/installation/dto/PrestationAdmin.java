package sn.boutique.installation.dto;

import java.util.List;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import sn.boutique.installation.modele.Prestation;

/** Prestations d'installation dans le back-office. */
public final class PrestationAdmin {

    private PrestationAdmin() {
    }

    /**
     * @param produits  nombre de produits qui la proposent
     * @param commandes nombre de lignes de commande issues de cette prestation : au-delà de zéro, elle ne se supprime plus
     */
    public record Ligne(long id, String code, String nom, String description, String inclus, long prix,
                        int dureeCreneaux, int garantieMois, boolean actif, List<Long> categorieIds, long produits,
                        long commandes, long version, java.math.BigDecimal puissanceCvMin,
                        java.math.BigDecimal puissanceCvMax) {
        /** @param produits produits et variantes qui la proposent */
        public static Ligne depuis(Prestation p, long produits, long commandes) {
            return new Ligne(p.getId(), p.getCode(), p.getNom(), p.getDescription(), p.getInclus(), p.getPrix(),
                    p.getDureeCreneaux(), p.getGarantieMois(), p.isActif(), p.getCategorieIds().stream().sorted().toList(),
                    produits, commandes, p.getVersion(), p.getPuissanceCvMin(), p.getPuissanceCvMax());
        }
    }

    /** {@code version} : obligatoire à la modification, ignorée à la création. */
    public record Requete(
            @NotBlank @Size(max = 40) @Pattern(regexp = "^[A-Z0-9][A-Z0-9-]*$",
                    message = "Le code ne contient que des majuscules, des chiffres et des tirets") String code,
            @NotBlank @Size(max = 150) String nom,
            @Size(max = 1000) String description,
            @Size(max = 1000) String inclus,
            @Min(0) @Max(100_000_000) long prix,
            @Min(1) @Max(2) int dureeCreneaux,
            @Min(0) @Max(120) int garantieMois,
            boolean actif,
            List<Long> categorieIds,
            Long version,
            /* Plage de puissance couverte, en CV (facultative) : avertissement dans la fiche produit si une variante en sort */
            @jakarta.validation.constraints.DecimalMin(value = "0.1", message = "La puissance minimale doit être positive.")
            @jakarta.validation.constraints.DecimalMax(value = "999.9", message = "La puissance minimale est trop grande.")
            @jakarta.validation.constraints.Digits(integer = 3, fraction = 1, message = "Une décimale au plus (ex. 1,5).")
            java.math.BigDecimal puissanceCvMin,
            @jakarta.validation.constraints.DecimalMin(value = "0.1", message = "La puissance maximale doit être positive.")
            @jakarta.validation.constraints.DecimalMax(value = "999.9", message = "La puissance maximale est trop grande.")
            @jakarta.validation.constraints.Digits(integer = 3, fraction = 1, message = "Une décimale au plus (ex. 2,5).")
            java.math.BigDecimal puissanceCvMax) {
    }
}
