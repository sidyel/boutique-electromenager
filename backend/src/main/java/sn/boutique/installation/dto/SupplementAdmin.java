package sn.boutique.installation.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import sn.boutique.installation.modele.Supplement;

/** Suppléments à prix fixe dans le back-office. */
public final class SupplementAdmin {

    private SupplementAdmin() {
    }

    public record Ligne(long id, String code, String nom, String description, String unite, long prix, boolean actif,
                        long version) {
        public static Ligne depuis(Supplement s) {
            return new Ligne(s.getId(), s.getCode(), s.getNom(), s.getDescription(), s.getUnite(), s.getPrix(),
                    s.isActif(), s.getVersion());
        }
    }

    /** {@code version} : obligatoire à la modification, ignorée à la création. */
    public record Requete(
            @NotBlank @Size(max = 40) @Pattern(regexp = "^[A-Z0-9][A-Z0-9-]*$",
                    message = "Le code ne contient que des majuscules, des chiffres et des tirets") String code,
            @NotBlank @Size(max = 150) String nom,
            @Size(max = 1000) String description,
            @NotBlank @Size(max = 30) String unite,
            @Min(0) @Max(100_000_000) long prix,
            boolean actif,
            Long version) {
    }
}
