package sn.boutique.catalogue.service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import lombok.RequiredArgsConstructor;
import sn.boutique.administration.journal.JournalAdministration;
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
    private final JournalAdministration journal;

    /**
     * Comme {@link #verifierLibre}, pour les marques et les catégories : une adresse gardée comme <em>ancienne</em> adresse
     * d'une autre entité (son ancien nom) peut être récupérée. Sans {@code recuperer}, refus 409 {@code SLUG_DEJA_UTILISE}
     * qui nomme l'entité et porte {@code recuperable: true} ; avec, la redirection 301 de l'autre entité est supprimée et
     * l'action inscrite au journal ({@code ADRESSE_RECUPEREE}), dans la transaction de l'appelant (annulée avec elle).
     * L'adresse <em>actuelle</em> d'une autre entité n'est jamais récupérable.
     *
     * @param nommer  nom de l'entité qui détient l'adresse, par identifiant (« la marque « Roch » »)
     * @param prefixe chemin public de l'adresse, pour le message (« /marque/ »)
     */
    public void verifierLibreOuRecuperer(TypeEntiteSlug type, String slug, Long entiteId, Optional<Long> courant, String libelle,
                                         boolean recuperer, Function<Long, String> nommer, String prefixe) {
        if (courant.isPresent() && !courant.get().equals(entiteId)) {
            throw new ConflitException("SLUG_DEJA_UTILISE", "L'adresse « " + slug + " » est l'adresse actuelle de "
                    + nommer.apply(courant.get()) + " : elle ne peut pas être reprise. Choisissez-en une autre.",
                    Map.of("recuperable", false));
        }
        Optional<HistoriqueSlug> ancienne = historique.findByTypeEntiteAndAncienSlug(type, slug)
                .filter(h -> !h.getEntiteId().equals(entiteId));
        if (ancienne.isEmpty()) {
            return;
        }
        String detenteur = nommer.apply(ancienne.get().getEntiteId());
        if (!recuperer) {
            Map<String, Object> proprietes = new LinkedHashMap<>();
            proprietes.put("recuperable", true);
            proprietes.put("slug", slug);
            proprietes.put("detenteur", detenteur);
            throw new ConflitException("SLUG_DEJA_UTILISE", "L'adresse « " + slug + " » est une ancienne adresse de " + detenteur
                    + " : " + prefixe + slug + " redirige vers elle (301). Vous pouvez la récupérer.", proprietes);
        }
        historique.delete(ancienne.get());
        historique.flush();
        Map<String, Object> avant = new LinkedHashMap<>();
        avant.put("slug", slug);
        avant.put("redirigeaitVers", type.name() + " " + ancienne.get().getEntiteId());
        avant.put("detenteur", detenteur);
        journal.enregistrer("ADRESSE_RECUPEREE", type.name(), entiteId == null ? "nouvelle" : entiteId, avant,
                Map.of("slug", slug, "pour", entiteId == null ? (Object) "création" : entiteId));
    }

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
