package sn.boutique.catalogue.dto;

import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Catégories dans le back-office (6d) : requêtes et réponses. */
public final class CategorieAdmin {

    private CategorieAdmin() {
    }

    /** Une ligne de l'arbre (liste à plat, triée : le client reconstruit l'arbre avec {@code parentId}). */
    public record Noeud(Long id, long version, String nom, String slug, Long parentId, boolean actif, int position,
                        int produits, int produitsPublies) {
    }

    /**
     * Fiche d'une catégorie. {@code adresseSiDesactivee} : où redirigera (301) l'adresse de la catégorie si on la désactive
     * (la parente active la plus proche), ou null (410, aucune parente active).
     */
    public record Detail(Long id, long version, String nom, String slug, Long parentId, String description,
                         String imageUrl, String banniereUrl, boolean actif, int position, String metaTitre,
                         String metaDescription, String texteSeo, String categorieGoogle, int produits,
                         int sousCategories, int definitions, String adresseSiDesactivee) {
    }

    /**
     * Création et modification (formulaire complet). {@code slug} vide : tiré du nom. {@code version} : celle lue, obligatoire
     * à la modification (un écart donne un 409). {@code actif} vide : actif à la création, inchangé à la modification.
     */
    public record Requete(
            @NotBlank @Size(max = 120) String nom,
            @Size(max = 140) @Pattern(regexp = "^$|^[a-z0-9]+(-[a-z0-9]+)*$", message = "doit être en minuscules, chiffres et tirets") String slug,
            Long parentId,
            @Size(max = 2000) String description,
            @Size(max = 70) String metaTitre,
            @Size(max = 170) String metaDescription,
            @Size(max = 20000) String texteSeo,
            @Size(max = 255) String categorieGoogle,
            Boolean actif,
            Long version) {
    }

    /** Nouvel ordre des sous-catégories d'une catégorie (ou des catégories racines si {@code parentId} est null). */
    public record OrdreRequete(Long parentId, @NotEmpty List<Long> ids) {
    }
}
