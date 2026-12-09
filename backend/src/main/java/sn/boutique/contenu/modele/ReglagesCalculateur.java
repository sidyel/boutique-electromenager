package sn.boutique.contenu.modele;

import java.math.BigDecimal;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Coefficients du calculateur « Quelle puissance de climatiseur pour ma pièce ? » (ADR 0015), <strong>à valider par un
 * technicien</strong>. Le calcul se fait dans le navigateur : BTU = surface × hauteur × {@code btuParM3} × exposition ×
 * usage (× toiture) + {@code btuParPersonne} × personnes au-delà de {@code personnesIncluses}.
 *
 * @param puissances   paliers du commerce, du plus petit au plus grand ; {@code cv} est la valeur du filtre « puissance_cv »
 * @param articleGuide adresse de l'article affiché sous le calculateur ; vide : aucun
 */
public record ReglagesCalculateur(
        @Min(50) @Max(600) int btuParM3,
        @NotNull @DecimalMin("0.50") @DecimalMax("2.00") BigDecimal expositionFaible,
        @NotNull @DecimalMin("0.50") @DecimalMax("2.00") BigDecimal expositionMoyenne,
        @NotNull @DecimalMin("0.50") @DecimalMax("2.00") BigDecimal expositionForte,
        @NotNull @DecimalMin("0.50") @DecimalMax("2.00") BigDecimal usageChambre,
        @NotNull @DecimalMin("0.50") @DecimalMax("2.00") BigDecimal usageSalonBureau,
        @NotNull @DecimalMin("0.50") @DecimalMax("2.00") BigDecimal usageCommerce,
        @NotNull @DecimalMin("1.00") @DecimalMax("2.00") BigDecimal toiture,
        @Min(0) @Max(20) int personnesIncluses,
        @Min(0) @Max(3000) int btuParPersonne,
        @Min(0) @Max(20) int tolerancePourcent,
        @NotEmpty @Size(max = 12) List<@Valid @NotNull Palier> puissances,
        @Size(max = 200) @Pattern(regexp = "|[a-z0-9]+(-[a-z0-9]+)*", message = "Adresse d'article invalide.") String articleGuide) {

    public record Palier(@NotBlank @Size(max = 10) @Pattern(regexp = "[0-9]{1,2}(,[0-9])?") String cv,
                         @Min(1000) @Max(500000) int btu) {
    }

    public static final ReglagesCalculateur DEFAUT = new ReglagesCalculateur(200,
            new BigDecimal("0.90"), new BigDecimal("1.00"), new BigDecimal("1.15"),
            new BigDecimal("1.00"), new BigDecimal("1.10"), new BigDecimal("1.20"),
            new BigDecimal("1.25"), 2, 600, 5,
            List.of(new Palier("1", 9000), new Palier("1,5", 12000), new Palier("2", 18000), new Palier("2,5", 24000),
                    new Palier("3", 30000), new Palier("4", 36000), new Palier("5", 48000), new Palier("6", 60000)),
            "choisir-la-puissance-de-son-climatiseur");
}
