package sn.boutique.catalogue.service;

import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import sn.boutique.catalogue.depot.HistoriqueSlugDepot;
import sn.boutique.catalogue.modele.HistoriqueSlug;
import sn.boutique.catalogue.modele.TypeEntiteSlug;
import sn.boutique.noyau.erreur.ConflitException;

/**
 * Changement d'adresse (slug) d'une catégorie ou d'une marque : l'ancienne adresse est gardée dans l'historique et répond
 * par une redirection 301 vers l'entité (ADR 0007, {@code RedirectionService}). L'historique pointe vers l'entité, jamais vers
 * le slug suivant : pas de chaîne de redirections.
 */
@Component
@RequiredArgsConstructor
public class GestionSlugs {

    private final HistoriqueSlugDepot historique;

    /**
     * Refuse une adresse déjà prise : par une autre entité (adresse courante, {@code courant}) ou comme ancienne adresse d'une
     * autre entité (sa redirection serait perdue).
     */
    public void verifierLibre(TypeEntiteSlug type, String slug, Long entiteId, Optional<Long> courant, String libelle) {
        if (courant.isPresent() && !courant.get().equals(entiteId)) {
            throw new ConflitException("SLUG_DEJA_UTILISE", "L'adresse « " + slug + " » est déjà celle d'" + libelle + ".");
        }
        historique.findByTypeEntiteAndAncienSlug(type, slug).ifPresent(h -> {
            if (!h.getEntiteId().equals(entiteId)) {
                throw new ConflitException("SLUG_DEJA_UTILISE",
                        "L'adresse « " + slug + " » redirige déjà vers " + libelle + " (ancien nom).");
            }
        });
    }

    /** Garde l'ancienne adresse (301) ; le nouveau slug redevient l'adresse courante, il ne sert plus d'ancienne adresse. */
    public void enregistrerChangement(TypeEntiteSlug type, Long entiteId, String ancien, String nouveau) {
        if (historique.findByTypeEntiteAndAncienSlug(type, ancien).isEmpty()) {
            historique.save(new HistoriqueSlug(type, ancien, entiteId));
        }
        historique.findByTypeEntiteAndAncienSlug(type, nouveau).ifPresent(historique::delete);
    }
}
