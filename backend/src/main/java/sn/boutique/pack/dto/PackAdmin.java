package sn.boutique.pack.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

/** Échanges de l'administration des packs. */
public final class PackAdmin {

    private PackAdmin() {
    }

    /** Une variante <em>ou</em> une prestation. */
    public record ElementRequete(
            Long varianteId,
            Long prestationId,
            @Min(value = 1, message = "La quantité est d'au moins 1")
            @Max(value = 99, message = "La quantité ne dépasse pas 99") int quantite) {
    }

    public record Requete(
            @NotBlank(message = "Le nom est obligatoire")
            @Size(max = 200, message = "Le nom ne dépasse pas 200 caractères") String nom,
            @Size(max = 220, message = "L'adresse ne dépasse pas 220 caractères") String slug,
            @NotBlank(message = "La référence (SKU) est obligatoire")
            @Size(max = 64, message = "La référence ne dépasse pas 64 caractères") String sku,
            @Size(max = 500, message = "Le résumé ne dépasse pas 500 caractères") String descriptionCourte,
            @Size(max = 10000, message = "La description ne dépasse pas 10 000 caractères") String description,
            @Min(value = 1, message = "Le prix du pack est obligatoire")
            @Max(value = 1_000_000_000, message = "Le prix est trop élevé") long prix,
            boolean actif,
            Instant dateDebut,
            Instant dateFin,
            @Min(value = 1, message = "La visite dure 1 ou 2 créneaux")
            @Max(value = 2, message = "La visite dure 1 ou 2 créneaux") int dureeCreneaux,
            @Size(max = 70, message = "Le titre pour Google ne dépasse pas 70 caractères") String metaTitre,
            @Size(max = 170, message = "La description pour Google ne dépasse pas 170 caractères") String metaDescription,
            @NotEmpty(message = "Ajoutez au moins un produit au pack")
            @Size(max = 20, message = "Un pack a au plus 20 éléments") List<@Valid ElementRequete> elements,
            Long version) {
    }

    /** Pour l'aperçu de la ventilation avant l'enregistrement. */
    public record ApercuRequete(
            @Min(value = 1, message = "Le prix du pack est obligatoire")
            @Max(value = 1_000_000_000, message = "Le prix est trop élevé") long prix,
            @NotEmpty(message = "Ajoutez au moins un élément")
            @Size(max = 20, message = "Un pack a au plus 20 éléments") List<@Valid ElementRequete> elements) {
    }

    public record LigneApercu(String nom, int quantite, long prixSepare, long prixVentile, long total,
                              boolean prestation) {
    }

    /**
     * @param lignes     lignes telles qu'elles figureront sur la facture d'un pack
     * @param prixSepare somme des prix courants achetés séparément
     * @param economie   {@code prixSepare − prix} ; nulle ou négative, elle ne s'affiche pas sur le site
     */
    public record Apercu(List<LigneApercu> lignes, long prixSepare, long economie, int stock) {
    }

    public record Ligne(long id, String nom, String slug, String sku, long prix, long prixSepare, long economie,
                        int stock, boolean actif, boolean visible, boolean disponible, boolean avecInstallation,
                        long vendus, Instant dateDebut, Instant dateFin, String vignette) {
    }

    public record Element(Long varianteId, Long prestationId, int quantite, String nom, String sku, long prixUnitaire,
                          Integer stock, boolean actif) {
    }

    public record Photo(long id, String url, String texteAlternatif) {
    }

    /** {@code commandes} : au-delà de 0, la suppression est refusée et la référence ne change plus. */
    public record Detail(long id, long version, String nom, String slug, String sku, String descriptionCourte,
                         String description, long prix, boolean actif, Instant dateDebut, Instant dateFin,
                         int dureeCreneaux, String metaTitre, String metaDescription, List<Element> elements,
                         List<Photo> photos, Apercu apercu, long commandes) {
    }

    /** Variante ou prestation que l'on peut mettre dans un pack. */
    public record Choix(Long varianteId, Long prestationId, String nom, String sku, long prix, Integer stock) {
    }
}
