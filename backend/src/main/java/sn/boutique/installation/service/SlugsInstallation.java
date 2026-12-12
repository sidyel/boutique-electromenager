package sn.boutique.installation.service;

import java.text.Normalizer;
import java.util.Locale;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import sn.boutique.catalogue.depot.HistoriqueSlugDepot;
import sn.boutique.catalogue.modele.TypeEntiteSlug;
import sn.boutique.catalogue.service.GestionSlugs;

/**
 * Adresses des pages d'installation, enregistrées en base (colonne {@code slug} des prestations et des zones). À la
 * création, la base les attribue (déclencheur de V61) ; à un renommage, le nouveau nom donne une nouvelle adresse et
 * l'ancienne est gardée dans l'historique : elle répond par une redirection 301 ({@code RedirectionService}).
 */
@Component
@RequiredArgsConstructor
public class SlugsInstallation {

    private final JdbcClient jdbc;
    private final HistoriqueSlugDepot historique;
    private final GestionSlugs gestion;

    /** « Installation split 1,5 CV » → {@code installation-split-1-5-cv} (sans accent, en minuscules). */
    public static String depuisNom(String texte) {
        String sansAccent = Normalizer.normalize(texte, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return sansAccent.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
    }

    /**
     * Nouvelle adresse d'une entité renommée ; l'ancienne est gardée pour la redirection. Inchangée si le nom donne la même
     * adresse. Si l'adresse voulue est prise par une autre entité (ou en est l'ancienne adresse), l'identifiant est ajouté.
     */
    public String renommer(TypeEntiteSlug type, long id, String slugActuel, String nouveauNom) {
        String base = depuisNom(nouveauNom);
        if (base.isEmpty()) {
            base = type == TypeEntiteSlug.PRESTATION ? "service" : "zone";
        }
        String candidat = estPris(type, base, id) ? base + "-" + id : base;
        if (candidat.equals(slugActuel)) {
            return slugActuel;
        }
        if (slugActuel != null) {
            gestion.enregistrerChangement(type, id, slugActuel, candidat);
        }
        return candidat;
    }

    private boolean estPris(TypeEntiteSlug type, String slug, long id) {
        String table = type == TypeEntiteSlug.PRESTATION ? "prestation" : "zone_livraison";
        boolean courant = jdbc.sql("select count(*) from " + table + " where slug = :s and id <> :id")
                .param("s", slug).param("id", id).query(Long.class).single() > 0;
        return courant || historique.findByTypeEntiteAndAncienSlug(type, slug)
                .filter(h -> !h.getEntiteId().equals(id)).isPresent();
    }
}
