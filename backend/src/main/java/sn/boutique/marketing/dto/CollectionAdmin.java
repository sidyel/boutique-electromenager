package sn.boutique.marketing.dto;

import java.time.Instant;
import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Collections (pages de campagne) dans le back-office (6d) : requêtes et réponses. */
public final class CollectionAdmin {

    /** Au-delà, la page de campagne devient illisible et lourde sur mobile. */
    public static final int PRODUITS_MAX = 120;

    private CollectionAdmin() {
    }

    /**
     * {@code etat} : ACTIVE (visible maintenant), PROGRAMMEE (date de début à venir), TERMINEE (date de fin passée) ou
     * INACTIVE (désactivée à la main).
     */
    public record Ligne(Long id, String titre, String slug, boolean actif, boolean indexable, Instant dateDebut, Instant dateFin,
                        String etat, int produits) {
    }

    public record ProduitCollection(Long id, String slug, String nom, String marque, Long prixMinimum, boolean actif, boolean enStock) {
    }

    public record Detail(Long id, long version, String titre, String slug, String description, boolean actif, boolean indexable,
                         Instant dateDebut, Instant dateFin, String metaTitre, String metaDescription, String etat,
                         List<ProduitCollection> produits) {
    }

    /**
     * {@code produitIds} : l'ordre de la liste est l'ordre d'affichage. {@code slug} vide : tiré du titre. Début et fin sont
     * facultatifs ; si les deux sont donnés, la fin suit le début. {@code version} : celle lue, obligatoire à la modification.
     */
    public record Requete(
            @NotBlank @Size(max = 150) String titre,
            @Size(max = 120) @Pattern(regexp = "^$|^[a-z0-9]+(-[a-z0-9]+)*$", message = "doit être en minuscules, chiffres et tirets") String slug,
            @Size(max = 5000) String description,
            boolean actif,
            boolean indexable,
            Instant dateDebut,
            Instant dateFin,
            @Size(max = 70) String metaTitre,
            @Size(max = 170) String metaDescription,
            @Size(max = PRODUITS_MAX) List<Long> produitIds,
            Long version) {
    }

    /** Produit proposé à l'ajout : actif et non retiré. */
    public record ProduitRecherche(Long id, String slug, String nom, String marque, Long prixMinimum, boolean enStock) {
    }
}
