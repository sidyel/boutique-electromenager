package sn.boutique.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.boutique.catalogue.modele.Categorie;
import sn.boutique.catalogue.modele.Marque;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.support.JwtEquipe;
import tools.jackson.databind.JsonNode;

/**
 * Collections dans le back-office (6d) : produits ordonnés, période de visibilité, indexation, verrou optimiste, rôles, journal.
 */
class CollectionAdminTest extends CatalogueTestBase {

    private static final String URL = "/api/admin/collections";

    @Autowired
    JdbcClient jdbc;

    private Marque marque;
    private Categorie categorie;
    private Produit a;
    private Produit b;
    private Produit c;

    @BeforeEach
    void preparer() {
        marque = marque("Marque collection");
        categorie = categorie("Rayon collection", null, 0, true);
        a = produit("Alpha collection", marque, categorie, true);
        b = produit("Bravo collection", marque, categorie, true);
        c = produit("Charlie collection", marque, categorie, true);
    }

    // ------------------------------------------------------------------------------------------ aides

    private ResultActions appel(MockHttpServletRequestBuilder requete, Object corps, String role) throws Exception {
        requete.with(JwtEquipe.pour(jdbc, role));
        if (corps != null) {
            requete.contentType(MediaType.APPLICATION_JSON).content(jsonMapper.writeValueAsString(corps));
        }
        return mockMvc.perform(requete);
    }

    private Map<String, Object> requete(String titre, List<Produit> produits) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("titre", titre);
        m.put("actif", true);
        m.put("indexable", true);
        m.put("produitIds", produits.stream().map(Produit::getId).toList());
        return m;
    }

    private JsonNode creer(Map<String, Object> corps) throws Exception {
        return corps(appel(post(URL), corps, "ADMIN").andExpect(status().isCreated()));
    }

    private Map<String, Object> pourModifier(JsonNode fiche, List<Produit> produits) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("titre", fiche.get("titre").asString());
        m.put("slug", fiche.get("slug").asString());
        m.put("actif", fiche.get("actif").asBoolean());
        m.put("indexable", fiche.get("indexable").asBoolean());
        m.put("produitIds", produits.stream().map(Produit::getId).toList());
        m.put("version", fiche.get("version").asLong());
        return m;
    }

    private static List<Long> idsProduits(JsonNode fiche) {
        List<Long> ids = new ArrayList<>();
        fiche.get("produits").forEach(p -> ids.add(p.get("id").asLong()));
        return ids;
    }

    private String titre(String base) {
        return base + " " + unique("t").replace("-", "");
    }

    // ------------------------------------------------------------------------------------------ tests

    @Test
    void uneCollectionGardeSesProduitsDansLOrdreChoisi() throws Exception {
        JsonNode creee = creer(requete(titre("Black Friday"), List.of(c, a, b)));
        assertThat(creee.get("slug").asString()).startsWith("black-friday-");
        assertThat(idsProduits(creee)).containsExactly(c.getId(), a.getId(), b.getId());
        assertThat(creee.get("etat").asString()).isEqualTo("ACTIVE");

        // Réordonner et retirer un produit
        JsonNode modifiee = corps(appel(put(URL + "/{id}", creee.get("id").asLong()), pourModifier(creee, List.of(b, c)), "ADMIN")
                .andExpect(status().isOk()));
        assertThat(idsProduits(modifiee)).containsExactly(b.getId(), c.getId());
        assertThat(jdbc.sql("select produit_id from collection_produit where collection_id = :c order by position")
                .param("c", creee.get("id").asLong()).query(Long.class).list()).containsExactly(b.getId(), c.getId());

        // Lecture seule du détail et de la liste
        assertThat(idsProduits(corps(appel(get(URL + "/{id}", creee.get("id").asLong()), null, "ADMIN").andExpect(status().isOk()))))
                .containsExactly(b.getId(), c.getId());
        JsonNode liste = corps(appel(get(URL), null, "ADMIN").andExpect(status().isOk()));
        boolean trouvee = false;
        for (JsonNode ligne : liste) {
            if (ligne.get("id").asLong() == creee.get("id").asLong()) {
                trouvee = true;
                assertThat(ligne.get("produits").asInt()).isEqualTo(2);
            }
        }
        assertThat(trouvee).isTrue();
        assertThat(jdbc.sql("select count(*) from journal_administration where action in ('COLLECTION_CREEE','COLLECTION_MODIFIEE') and entite_id = :i")
                .param("i", String.valueOf(creee.get("id").asLong())).query(Long.class).single()).isEqualTo(2);
    }

    @Test
    void laPeriodeDeVisibiliteDonneLEtatDeLaCollection() throws Exception {
        Instant maintenant = horloge.instant();
        Map<String, Object> programmee = requete(titre("Soldes à venir"), List.of(a));
        programmee.put("dateDebut", maintenant.plus(Duration.ofDays(2)).toString());
        programmee.put("dateFin", maintenant.plus(Duration.ofDays(9)).toString());
        assertThat(creer(programmee).get("etat").asString()).isEqualTo("PROGRAMMEE");

        Map<String, Object> terminee = requete(titre("Soldes finies"), List.of(a));
        terminee.put("dateDebut", maintenant.minus(Duration.ofDays(9)).toString());
        terminee.put("dateFin", maintenant.minus(Duration.ofDays(2)).toString());
        assertThat(creer(terminee).get("etat").asString()).isEqualTo("TERMINEE");

        Map<String, Object> eteinte = requete(titre("Soldes éteintes"), List.of(a));
        eteinte.put("actif", false);
        assertThat(creer(eteinte).get("etat").asString()).isEqualTo("INACTIVE");

        // Une fin qui ne suit pas le début est refusée
        Map<String, Object> inversee = requete(titre("Soldes inversées"), List.of(a));
        inversee.put("dateDebut", maintenant.plus(Duration.ofDays(3)).toString());
        inversee.put("dateFin", maintenant.plus(Duration.ofDays(3)).toString());
        appel(post(URL), inversee, "ADMIN").andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("PERIODE_INVALIDE"));
    }

    @Test
    void lIndexationSeChoisitEtSeJournalise() throws Exception {
        Map<String, Object> corps = requete(titre("Page publicité"), List.of(a));
        corps.put("indexable", false);
        corps.put("metaTitre", "Offre spéciale");
        JsonNode creee = creer(corps);
        assertThat(creee.get("indexable").asBoolean()).isFalse();
        assertThat(creee.get("metaTitre").asString()).isEqualTo("Offre spéciale");

        Map<String, Object> modif = pourModifier(creee, List.of(a));
        modif.put("indexable", true);
        appel(put(URL + "/{id}", creee.get("id").asLong()), modif, "ADMIN").andExpect(status().isOk()).andExpect(jsonPath("$.indexable").value(true));
        assertThat(jdbc.sql("select avant::text || apres::text from journal_administration where action = 'COLLECTION_MODIFIEE' and entite_id = :i")
                .param("i", String.valueOf(creee.get("id").asLong())).query(String.class).single()).contains("indexable");
    }

    @Test
    void desProduitsInvalidesOuEnDoubleSontRefuses() throws Exception {
        appel(post(URL), requete(titre("Doublon"), List.of(a, a)), "ADMIN").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PRODUIT_EN_DOUBLE"));
        Map<String, Object> inconnu = requete(titre("Inconnu"), List.of());
        inconnu.put("produitIds", List.of(a.getId(), 999_999_999L));
        appel(post(URL), inconnu, "ADMIN").andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("PRODUIT_INCONNU"));

        // Un produit retiré du catalogue ne s'ajoute plus
        jdbc.sql("update produit set actif = false, date_retrait = :d where id = :i").param("d", java.sql.Timestamp.from(horloge.instant()))
                .param("i", c.getId()).update();
        appel(post(URL), requete(titre("Retiré"), List.of(a, c)), "ADMIN").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PRODUIT_RETIRE"));
        appel(post(URL), requete(" ", List.of(a)), "ADMIN").andExpect(status().isBadRequest());
    }

    @Test
    void uneAdresseDejaPriseEtUneModificationConcurrenteSontRefusees() throws Exception {
        JsonNode premiere = creer(requete(titre("Première"), List.of(a)));
        JsonNode seconde = creer(requete(titre("Seconde"), List.of(b)));

        Map<String, Object> reprise = pourModifier(seconde, List.of(b));
        reprise.put("slug", premiere.get("slug").asString());
        appel(put(URL + "/{id}", seconde.get("id").asLong()), reprise, "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SLUG_DEJA_UTILISE"));

        Map<String, Object> bonne = pourModifier(seconde, List.of(b, c));
        appel(put(URL + "/{id}", seconde.get("id").asLong()), bonne, "ADMIN").andExpect(status().isOk());
        // Même version lue au départ : la seconde sauvegarde est refusée, sans écraser la première
        Map<String, Object> perimee = pourModifier(seconde, List.of(b));
        appel(put(URL + "/{id}", seconde.get("id").asLong()), perimee, "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MODIFICATION_CONCURRENTE"));
        assertThat(jdbc.sql("select count(*) from collection_produit where collection_id = :c").param("c", seconde.get("id").asLong())
                .query(Long.class).single()).isEqualTo(2);
    }

    @Test
    void supprimerUneCollectionGardeLesProduits() throws Exception {
        JsonNode creee = creer(requete(titre("À supprimer"), List.of(a, b)));
        appel(delete(URL + "/{id}", creee.get("id").asLong()), null, "ADMIN").andExpect(status().isNoContent());
        appel(get(URL + "/{id}", creee.get("id").asLong()), null, "ADMIN").andExpect(status().isNotFound());
        assertThat(jdbc.sql("select count(*) from produit where id in (:a, :b)").param("a", a.getId()).param("b", b.getId())
                .query(Long.class).single()).isEqualTo(2);
        assertThat(jdbc.sql("select count(*) from journal_administration where action = 'COLLECTION_SUPPRIMEE' and entite_id = :i")
                .param("i", String.valueOf(creee.get("id").asLong())).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void laRechercheDeProduitsEcarteLesProduitsMasquesOuRetires() throws Exception {
        Produit masque = produit("Zeta recherche masqué", marque, categorie, false);
        Produit visible = produit("Zeta recherche visible", marque, categorie, true);

        JsonNode trouves = corps(appel(get(URL + "/produits").param("q", "zeta recherche"), null, "ADMIN").andExpect(status().isOk()));
        List<Long> ids = new ArrayList<>();
        trouves.forEach(p -> ids.add(p.get("id").asLong()));
        assertThat(ids).contains(visible.getId()).doesNotContain(masque.getId());
        appel(get(URL + "/produits"), null, "ADMIN").andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void lesCollectionsSontReserveesALAdministration() throws Exception {
        for (String role : List.of("GESTIONNAIRE_STOCK", "SERVICE_CLIENT")) {
            appel(get(URL), null, role).andExpect(status().isForbidden());
            appel(post(URL), requete("Refusée", List.of(a)), role).andExpect(status().isForbidden());
        }
        mockMvc.perform(get(URL)).andExpect(status().isUnauthorized());
    }

    @Test
    void renommerUneCollectionGarnieExigeUneConfirmationEtPreventQueLAncienneAdresseNeRepondraPlus() throws Exception {
        JsonNode creee = creer(requete(titre("Soldes"), List.of(a, b)));
        Map<String, Object> corps = pourModifier(creee, List.of(a, b));
        String nouveauTitre = titre("Soldes d'hiver");
        corps.put("titre", nouveauTitre);
        corps.put("slug", "soldes-hiver-" + unique("s"));

        appel(put(URL + "/{id}", creee.get("id").asLong()), corps, "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RENOMMAGE_A_CONFIRMER"))
                .andExpect(jsonPath("$.detail").value(containsString("Cette collection contient 2 produits")))
                .andExpect(jsonPath("$.detail").value(containsString("ne répondra plus")));
        appel(put(URL + "/{id}?confirmerRenommage=true", creee.get("id").asLong()), corps, "ADMIN").andExpect(status().isOk())
                .andExpect(jsonPath("$.titre").value(nouveauTitre));

        // Une collection vide se renomme librement
        JsonNode vide = creer(requete(titre("Vide"), List.of()));
        Map<String, Object> libre = pourModifier(vide, List.of());
        libre.put("titre", titre("Vide renommée"));
        appel(put(URL + "/{id}", vide.get("id").asLong()), libre, "ADMIN").andExpect(status().isOk());
    }
}
