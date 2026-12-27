package sn.boutique.catalogue.dto;

import java.util.List;

import sn.boutique.catalogue.modele.Produit;
import sn.boutique.catalogue.modele.TypeMedia;
import sn.boutique.catalogue.validation.TexteAlternatifValidateur;
import sn.boutique.media.ProprietesMedias;

/**
 * Médias d'un produit dans le back-office, avec ce qu'il faut pour le formulaire d'envoi : limites et textes
 * alternatifs suggérés (produit seul, puis par variante). {@code avertissements} : remarques non bloquantes du
 * dernier envoi (vide sinon), par exemple une photo de moins de 800 px.
 */
public record MediasProduitAdminReponse(Long produitId, String slug, String nom, boolean actif, int nombreImages,
                                        int maxImages, int nombreVideos, int maxVideos, String texteAlternatifSuggere,
                                        List<SuggestionVariante> suggestionsParVariante,
                                        List<MediaAdminReponse> medias, List<String> avertissements) {

    /** Même réponse, avec les avertissements non bloquants de l'envoi (photo un peu petite…). */
    public MediasProduitAdminReponse avecAvertissements(List<String> liste) {
        return new MediasProduitAdminReponse(produitId, slug, nom, actif, nombreImages, maxImages, nombreVideos,
                maxVideos, texteAlternatifSuggere, suggestionsParVariante, medias, List.copyOf(liste));
    }

    public record SuggestionVariante(Long varianteId, String libelle, String texteAlternatifSuggere) {
    }

    public static MediasProduitAdminReponse depuis(Produit produit, ProprietesMedias proprietes) {
        List<MediaAdminReponse> medias = produit.getMedias().stream().map(MediaAdminReponse::depuis).toList();
        int images = (int) produit.getMedias().stream().filter(media -> media.getType() == TypeMedia.IMAGE).count();
        int videos = produit.getMedias().size() - images;
        List<SuggestionVariante> suggestions = produit.getVariantes().stream()
                .map(variante -> new SuggestionVariante(variante.getId(), variante.getLibelle(),
                        TexteAlternatifValidateur.suggestion(produit.getNom(), variante.getLibelle())))
                .toList();
        return new MediasProduitAdminReponse(produit.getId(), produit.getSlug(), produit.getNom(), produit.isActif(),
                images, proprietes.images().maxParProduit(), videos, proprietes.videos().maxParProduit(),
                TexteAlternatifValidateur.suggestion(produit.getNom(), null), suggestions, medias, List.of());
    }
}
