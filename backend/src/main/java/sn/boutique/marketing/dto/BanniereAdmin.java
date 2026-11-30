package sn.boutique.marketing.dto;

import java.time.Instant;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import sn.boutique.marketing.modele.EmplacementBanniere;

/** Bannières dans le back-office (6f-1) : requêtes et réponses. Les images s'envoient avant, par {@code POST /images}. */
public final class BanniereAdmin {

    private BanniereAdmin() {
    }

    /**
     * {@code etat} : ACTIVE (affichée maintenant), PROGRAMMEE (date de début à venir), TERMINEE (date de fin passée) ou
     * INACTIVE (désactivée à la main).
     */
    public record Ligne(Long id, EmplacementBanniere emplacement, Long categorieId, String categorieNom,
                        String imageOrdinateurUrl, String imageMobileUrl, String titre, int position, boolean actif,
                        Instant dateDebut, Instant dateFin, String etat) {
    }

    public record Detail(Long id, long version, EmplacementBanniere emplacement, Long categorieId, String categorieNom,
                         String imageOrdinateurUrl, String imageMobileUrl, String imageOrdinateurIdPublic,
                         String imageMobileIdPublic, String texteAlternatif, String titre, String sousTitre,
                         String texteBouton, String lien, int position, boolean actif, Instant dateDebut,
                         Instant dateFin, String etat) {
    }

    /**
     * {@code categorieId} : obligatoire pour l'emplacement ENTETE_CATEGORIE, interdit sinon. {@code lien} : chemin interne
     * (« /categorie/pc-portables ») ou adresse https. {@code version} : celle lue, obligatoire à la modification.
     */
    public record Requete(
            @NotNull EmplacementBanniere emplacement,
            Long categorieId,
            @NotBlank @Size(max = 500) @Pattern(regexp = "^https://\\S+$", message = "doit être une adresse https") String imageOrdinateurUrl,
            @NotBlank @Size(max = 500) @Pattern(regexp = "^https://\\S+$", message = "doit être une adresse https") String imageMobileUrl,
            @Size(max = 255) String imageOrdinateurIdPublic,
            @Size(max = 255) String imageMobileIdPublic,
            @NotBlank @Size(max = 255) String texteAlternatif,
            @Size(max = 120) String titre,
            @Size(max = 255) String sousTitre,
            @Size(max = 40) String texteBouton,
            @Size(max = 500) @Pattern(regexp = "^$|^/(?!/)\\S*$|^https://\\S+$",
                    message = "doit être un chemin interne (/categorie/...) ou une adresse https") String lien,
            @Min(0) @Max(99) int position,
            boolean actif,
            Instant dateDebut,
            Instant dateFin,
            Long version) {
    }
}
