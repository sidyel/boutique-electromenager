package sn.boutique.catalogue.dto;

import java.util.List;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Publier ou masquer une sélection de produits depuis la liste du back-office (aperçu, puis application). */
public final class PublicationGroupee {

    /** Nombre maximal de produits par lot. */
    public static final int LOT_MAX = 200;

    private PublicationGroupee() {
    }

    public enum Action {
        PUBLIER,
        MASQUER
    }

    public record Requete(@NotNull Action action, @NotEmpty @Size(max = LOT_MAX) List<@NotNull Long> ids) {
    }

    public record Element(Long id, String nom, String slug) {
    }

    /** Produit refusé avec ses motifs (ce qui manque pour le publier, produit retiré, modifié entre-temps…). */
    public record Refus(Long id, String nom, List<String> motifs) {
    }

    /**
     * {@code applique} faux : aperçu, rien n'a changé ({@code traites} = ce qui serait publié ou masqué). Vrai : résultat.
     * {@code dejaFaits} : déjà publiés (ou déjà hors ligne pour un masquage), laissés tels quels.
     */
    public record Rapport(Action action, boolean applique, List<Element> traites, List<Element> dejaFaits, List<Refus> refus,
                          List<Long> introuvables) {
    }
}
