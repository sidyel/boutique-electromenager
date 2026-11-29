package sn.boutique.catalogue.dto;

import java.util.List;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import sn.boutique.catalogue.modele.TypeCaracteristique;

/** Définitions de caractéristiques techniques dans le back-office (6d) : requêtes et réponses. */
public final class DefinitionAdmin {

    private DefinitionAdmin() {
    }

    /**
     * Une définition d'une catégorie. {@code herite} : définie sur une catégorie parente (affichée pour information, à modifier
     * là-bas). {@code valeurs} : nombre de valeurs saisies sur les produits ; {@code produits} : nombre de produits concernés.
     */
    public record Ligne(Long id, long version, Long categorieId, String categorie, boolean herite, String cle, String libelle,
                        String unite, TypeCaracteristique type, String groupe, boolean filtrable, boolean cleRecherche,
                        int ordre, Short ordreCarte, String libelleCourt, List<String> options, int valeurs, int produits) {
    }

    /**
     * Création et modification. {@code categorieId} et {@code cle} ne servent qu'à la création (la clé est un identifiant
     * technique stable, utilisé par l'import CSV : {@code car_<cle>}). {@code version} : celle lue, obligatoire à la modification.
     * {@code options} : valeurs permises d'une caractéristique de type LISTE (vide : texte libre).
     */
    public record Requete(
            Long categorieId,
            @Size(max = 60) @Pattern(regexp = "^$|^[a-z][a-z0-9_]*$", message = "doit commencer par une lettre minuscule, puis lettres minuscules, chiffres ou _") String cle,
            @NotBlank @Size(max = 100) String libelle,
            @Size(max = 20) String unite,
            @NotNull TypeCaracteristique type,
            @NotBlank @Size(max = 60) String groupe,
            boolean filtrable,
            boolean cleRecherche,
            Integer ordre,
            @Min(1) @Max(4) Short ordreCarte,
            @Size(max = 20) String libelleCourt,
            List<@NotBlank @Size(max = 100) String> options,
            Long version) {
    }

    /** Nouvel ordre des définitions propres d'une catégorie. */
    public record OrdreRequete(@NotNull Long categorieId, @NotEmpty List<Long> ids) {
    }
}
