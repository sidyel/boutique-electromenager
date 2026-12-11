package sn.boutique.pack.dto;

import java.time.Instant;
import java.util.List;
import sn.boutique.catalogue.dto.ImageReponse;

/** Ce que les visiteurs voient des packs. Le stock exact n'est jamais exposé. */
public final class PackPublic {

    private PackPublic() {
    }

    /** {@code economie} : null si les éléments achetés séparément ne coûtent pas plus que le pack. */
    public record Resume(long id, String slug, String sku, String nom, String descriptionCourte, ImageReponse image,
                         long prix, Long economie, boolean disponible, boolean avecInstallation, List<String> composition) {
    }

    /** Un élément de la composition ; {@code slugProduit} null pour une prestation. */
    public record Element(String nom, String libelle, int quantite, String slugProduit, ImageReponse image,
                          boolean prestation, String inclus) {
    }

    /**
     * @param prixSepare  somme des prix achetés séparément, seulement quand il y a une économie
     * @param quantiteMax quantité commandable (0 si indisponible)
     */
    public record Fiche(long id, String slug, String sku, String nom, String descriptionCourte, String description,
                        List<ImageReponse> images, long prix, Long economie, Long prixSepare, boolean disponible,
                        int quantiteMax, boolean avecInstallation, int dureeCreneaux, List<Element> composition,
                        String metaTitre, String metaDescription, Instant dateFin) {
    }
}
