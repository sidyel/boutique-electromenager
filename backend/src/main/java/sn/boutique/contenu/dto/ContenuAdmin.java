package sn.boutique.contenu.dto;

import java.time.Instant;
import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Pages et articles dans le back-office (6f-2) : requêtes et réponses. Le HTML est nettoyé côté serveur. */
public final class ContenuAdmin {

    /** Adresse : minuscules, chiffres et tirets. */
    public static final String FORMAT_SLUG = "^$|^[a-z0-9]+(-[a-z0-9]+)*$";

    private ContenuAdmin() {
    }

    // ------------------------------------------------------------------------------------------------ pages

    /** {@code etat} : PUBLIEE ou BROUILLON. {@code aRelire} : modèle de départ pas encore relu par un juriste. */
    public record PageLigne(Long id, String slug, String titre, boolean publiee, boolean aRelire, String etat, Instant dateModification) {
    }

    public record PageDetail(Long id, long version, String slug, String titre, String contenu, String metaTitre,
                             String metaDescription, boolean publiee, boolean aRelire, String etat, Instant dateModification) {
    }

    /** {@code slug} vide : tiré du titre. {@code version} : celle lue, obligatoire à la modification. */
    public record PageRequete(
            @Size(max = 100) @Pattern(regexp = FORMAT_SLUG, message = "doit être en minuscules, chiffres et tirets") String slug,
            @NotBlank @Size(max = 150) String titre,
            @NotBlank @Size(max = 200_000) String contenu,
            @Size(max = 70) String metaTitre,
            @Size(max = 170) String metaDescription,
            boolean publiee,
            boolean aRelire,
            Long version) {
    }

    /** Modèle de page légale proposé au démarrage ; {@code existe} : une page porte déjà cette adresse. */
    public record ModelePage(String slug, String titre, boolean existe) {
    }

    // ------------------------------------------------------------------------------------------------ articles

    public record ArticleLigne(Long id, String slug, String titre, boolean publie, Instant datePublication, String nomAuteur,
                               String categorieNom, String etat, Instant dateModification) {
    }

    public record ProduitLie(Long id, String slug, String nom) {
    }

    public record ArticleDetail(Long id, long version, String slug, String titre, String extrait, String contenu,
                                String imageCouverture, String imageCouvertureIdPublic, Long categorieId, String categorieNom,
                                List<ProduitLie> produits, String nomAuteur, boolean publie, Instant datePublication,
                                String metaTitre, String metaDescription, String etat, Instant dateModification) {
    }

    public record ArticleRequete(
            @Size(max = 220) @Pattern(regexp = FORMAT_SLUG, message = "doit être en minuscules, chiffres et tirets") String slug,
            @NotBlank @Size(max = 200) String titre,
            @Size(max = 500) String extrait,
            @Size(max = 200_000) String contenu,
            @Size(max = 500) @Pattern(regexp = "^$|^https://\\S+$", message = "doit être une adresse https") String imageCouverture,
            @Size(max = 255) String imageCouvertureIdPublic,
            Long categorieId,
            @Size(max = 12) List<Long> produitIds,
            @Size(max = 120) String nomAuteur,
            boolean publie,
            @Size(max = 70) String metaTitre,
            @Size(max = 170) String metaDescription,
            Long version) {
    }

    public record ImageArticle(String idPublic, String url, int largeur, int hauteur) {
    }

    // ------------------------------------------------------------------------------------------------ aperçu

    public record ApercuRequete(@Size(max = 200_000) String html) {
    }

    /** HTML tel qu'il sera enregistré et servi, une fois nettoyé. */
    public record ApercuReponse(String html, int caracteres) {
    }
}
