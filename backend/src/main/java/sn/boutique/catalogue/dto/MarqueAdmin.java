package sn.boutique.catalogue.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Marques dans le back-office (6d) : requêtes et réponses. */
public final class MarqueAdmin {

    private MarqueAdmin() {
    }

    /** Une ligne de la liste, avec le nombre de produits (tous statuts) qui portent la marque. */
    public record Ligne(Long id, long version, String nom, String slug, String logoUrl, int produits) {
    }

    public record Detail(Long id, long version, String nom, String slug, String logoUrl, String description,
                         String metaTitre, String metaDescription, int produits) {
    }

    /** {@code slug} vide : tiré du nom. {@code version} : celle lue, obligatoire à la modification (un écart donne un 409). */
    public record Requete(
            @NotBlank @Size(max = 80) String nom,
            @Size(max = 100) @Pattern(regexp = "^$|^[a-z0-9]+(-[a-z0-9]+)*$", message = "doit être en minuscules, chiffres et tirets") String slug,
            @Size(max = 5000) String description,
            @Size(max = 70) String metaTitre,
            @Size(max = 170) String metaDescription,
            Long version) {
    }
}
