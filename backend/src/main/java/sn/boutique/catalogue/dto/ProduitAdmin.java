package sn.boutique.catalogue.dto;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import sn.boutique.catalogue.modele.ClasseLivraison;
import sn.boutique.catalogue.modele.EtatProduit;
import sn.boutique.catalogue.modele.TypeCaracteristique;

/** Produits dans le back-office (6c) : requêtes de création, de modification et de duplication, et leurs réponses. */
public final class ProduitAdmin {

    private ProduitAdmin() {
    }

    /** Valeur d'une caractéristique saisie : identifiant de la définition et texte brut (validé selon le type). */
    public record ValeurRequete(@NotNull Long definitionId, @Size(max = 255) String valeur) {
    }

    /**
     * Création et modification (remplacement complet des champs de la fiche). {@code version} est la version lue au
     * chargement du formulaire : obligatoire à la modification, ignorée à la création.
     * <p>
     * Ni la publication, ni le prix, ni le stock ne passent par ici : publication par {@code /publier},
     * prix par les variantes, stock par les mouvements de stock.
     */
    public record Requete(
            @NotBlank(message = "Le nom est obligatoire") @Size(max = 200, message = "Le nom ne doit pas dépasser 200 caractères") String nom,
            @Size(max = 220, message = "Le slug ne doit pas dépasser 220 caractères")
            @Pattern(regexp = "^[a-z0-9]+(-[a-z0-9]+)*$", message = "Le slug ne contient que des minuscules, des chiffres et des tirets") String slug,
            @NotNull(message = "La marque est obligatoire") Long marqueId,
            @NotNull(message = "La catégorie est obligatoire") Long categorieId,
            @Size(max = 500, message = "La description courte ne doit pas dépasser 500 caractères") String descriptionCourte,
            @Size(max = 60_000, message = "La description longue est trop longue") String descriptionLongue,
            @NotNull(message = "L'état est obligatoire") EtatProduit etat,
            @PositiveOrZero(message = "La garantie ne peut pas être négative") @Max(value = 120, message = "La garantie dépasse 120 mois") Integer garantieMois,
            @Pattern(regexp = "^[0-9]{8,14}$", message = "Le GTIN compte de 8 à 14 chiffres") String gtin,
            @Size(max = 70, message = "Le MPN ne doit pas dépasser 70 caractères") String mpn,
            Boolean misEnAvant,
            @Size(max = 70, message = "Le titre SEO ne doit pas dépasser 70 caractères") String metaTitre,
            @Size(max = 170, message = "La méta-description ne doit pas dépasser 170 caractères") String metaDescription,
            @Valid List<ValeurRequete> caracteristiques,
            Long version,
            ClasseLivraison classeLivraison,
            Long prestationId,
            Boolean installationObligatoire,
            Boolean surDevis) {
    }

    /** Variante à dupliquer : son nouveau SKU (obligatoire, jamais repris de l'original). */
    public record SkuDuplique(@NotNull Long varianteId, @NotBlank @Size(max = 64) String sku) {
    }

    public record DuplicationRequete(
            @Size(max = 200) String nom,
            @Size(max = 220) @Pattern(regexp = "^[a-z0-9]+(-[a-z0-9]+)*$") String slug,
            @NotNull @Valid List<SkuDuplique> variantes) {
    }

    public record RetraitRequete(Long remplacantId) {
    }

    /** Produit publié proposé comme remplaçant lors d'un retrait. */
    public record Remplacant(Long id, String slug, String nom, String marque, Long prixMinimum, String vignette) {
    }

    /**
     * Ce que le retrait donnera sur le site, avant de le confirmer : réponse HTTP de l'ancienne adresse
     * (301 vers le remplaçant ou 410), nombre d'anciennes adresses qui suivent, produits déjà redirigés vers celui-ci.
     */
    public record ApercuRetrait(String ancienneAdresse, int autresAdresses, int statutHttp, String adresseCible,
                                Remplacant remplacant, int produitsRedirigesVersCeluiCi, String explication) {
    }

    // ------------------------------------------------------------------------------------------ réponses

    public record VarianteDetail(Long id, String sku, String libelle, Map<String, String> attributs, long prix,
                                 Long prixBarre, int stock, int seuilAlerte, Integer poidsGrammes, Integer quantiteMax,
                                 boolean actif, boolean skuFige, String raisonSkuFige, String gtin, String mpn,
                                 List<ValeurDetail> caracteristiques, ClasseLivraison classeLivraison,
                                 InstallationVariante installation, boolean surCommande, Integer delaiSurCommandeJours) {
    }

    /**
     * Réglage d'installation d'une variante (V63).
     *
     * @param mode         PRODUIT (celle du produit), PRESTATION (la sienne) ou AUCUNE
     * @param prestationId la prestation propre, si mode = PRESTATION
     * @param active       une installation active est proposée en ligne pour cette variante
     */
    public record InstallationVariante(String mode, Long prestationId, boolean active) {
    }

    public record ValeurDetail(Long definitionId, String valeur) {
    }

    /** Fiche complète pour le formulaire. {@code manques} : ce qui empêche la publication (vide = publiable). */
    public record Detail(Long id, long version, String slug, String nom, boolean actif, boolean retire,
                         Instant dateRetrait, Long remplacantId, Long marqueId, Long categorieId,
                         String descriptionCourte, String descriptionLongue, EtatProduit etat, int garantieMois,
                         String gtin, String mpn, boolean misEnAvant, String metaTitre, String metaDescription,
                         Long prixMinimum, Integer stockTotal, List<VarianteDetail> variantes,
                         List<ValeurDetail> caracteristiques, int nombreImages, List<String> manques,
                         boolean dejaCommande, ClasseLivraison classeLivraison, Long prestationId,
                         boolean installationObligatoire, boolean surDevis) {
    }

    /** Ligne de la liste des produits. */
    public record Ligne(Long id, long version, String slug, String nom, String marque, String categorie, boolean actif,
                        boolean retire, Long prixMinimum, Integer stockTotal, int nombreVariantes, String vignette) {
    }

    public record Page(List<Ligne> elements, long total, int page, int taille) {
    }

    public record Definition(Long id, String cle, String libelle, String unite, TypeCaracteristique type, String groupe,
                             List<String> options, boolean herite, String categorie, List<String> suggestions) {
    }

    public record CategorieRef(Long id, String nom, Long parentId, boolean actif, String chemin) {
    }

    public record MarqueRef(Long id, String nom) {
    }

    public record Referentiel(List<CategorieRef> categories, List<MarqueRef> marques) {
    }
}
