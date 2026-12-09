package sn.boutique.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.ResultActions;
import sn.boutique.contenu.depot.ArticleDepot;
import sn.boutique.contenu.modele.Article;
import sn.boutique.support.JwtEquipe;

/** Réglages du calculateur de puissance (ADR 0015). La ligne des paramètres est restaurée après chaque test. */
class CalculateurTest extends CatalogueTestBase {

    private static final String ADMIN = "/api/admin/parametres/calculateur";

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ArticleDepot articles;

    private long version() {
        return jdbc.sql("select version from parametres_site where id = 1").query(Long.class).single();
    }

    private ResultActions modifier(long version, String corps, String role) throws Exception {
        return mockMvc.perform(put(ADMIN).param("version", String.valueOf(version)).contentType(MediaType.APPLICATION_JSON)
                .content(corps).with(JwtEquipe.pour(jdbc, role)));
    }

    private static String reglages(String toiture, String paliers) {
        return """
                {"btuParM3": 210, "expositionFaible": 0.9, "expositionMoyenne": 1, "expositionForte": 1.15,
                 "usageChambre": 1, "usageSalonBureau": 1.1, "usageCommerce": 1.2, "toiture": %s,
                 "personnesIncluses": 2, "btuParPersonne": 600, "tolerancePourcent": 5,
                 "puissances": %s, "articleGuide": ""}""".formatted(toiture, paliers);
    }

    private static final String PALIERS = "[{\"cv\": \"1\", \"btu\": 9000}, {\"cv\": \"1,5\", \"btu\": 12000}]";

    @Test
    void lesValeursParDefautSontPubliquesPuisRemplaceesParCellesDeLEquipe() throws Exception {
        jdbc.sql("update parametres_site set calculateur_climatisation = null where id = 1").update();
        mockMvc.perform(get("/api/calculateur-climatisation")).andExpect(status().isOk())
                .andExpect(jsonPath("$.btuParM3").value(200))
                .andExpect(jsonPath("$.toiture").value(1.25))
                .andExpect(jsonPath("$.puissances[1].cv").value("1,5"))
                .andExpect(jsonPath("$.puissances[1].btu").value(12000));

        modifier(version(), reglages("1.3", PALIERS), "ADMIN").andExpect(status().isOk())
                .andExpect(jsonPath("$.personnalise").value(true))
                .andExpect(jsonPath("$.parDefaut.toiture").value(1.25));
        mockMvc.perform(get("/api/calculateur-climatisation"))
                .andExpect(jsonPath("$.btuParM3").value(210))
                .andExpect(jsonPath("$.toiture").value(1.3))
                .andExpect(jsonPath("$.puissances.length()").value(2));
        assertThat(jdbc.sql("select count(*) from journal_administration where action = 'PARAMETRES_CALCULATEUR_MODIFIES'")
                .query(Long.class).single()).isPositive();
    }

    @Test
    void lesSaisiesIncoherentesLaVersionPerimeeEtLesAutresRolesSontRefuses() throws Exception {
        modifier(version(), reglages("0.5", PALIERS), "ADMIN").andExpect(status().isBadRequest());
        modifier(version(), reglages("1.25", "[]"), "ADMIN").andExpect(status().isBadRequest());
        modifier(version(), reglages("1.25", "[{\"cv\": \"2\", \"btu\": 18000}, {\"cv\": \"1\", \"btu\": 9000}]"), "ADMIN")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PALIERS_NON_CROISSANTS"));
        modifier(version() + 7, reglages("1.25", PALIERS), "ADMIN").andExpect(status().isConflict());
        modifier(version(), reglages("1.25", PALIERS), "GESTIONNAIRE_STOCK").andExpect(status().isForbidden());
    }

    @Test
    void laPageDuCalculateurEstDansLeSitemap() throws Exception {
        assertThat(mockMvc.perform(get("/sitemap-pages.xml")).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString()).contains("/quelle-puissance-climatiseur</loc>");
    }

    @Test
    void leGuideDuCalculateurPointeVersLaPageAIndexerEtSortDuSitemap() throws Exception {
        Article guide = new Article("Guide de la puissance", unique("guide-puissance"), "La rédaction");
        guide.publier(Instant.now());
        Article autre = new Article("Un autre article", unique("autre-article"), "La rédaction");
        autre.publier(Instant.now());
        articles.saveAndFlush(guide);
        articles.saveAndFlush(autre);
        try {
            String reglagesAvecGuide = reglages("1.25", PALIERS).replace("\"articleGuide\": \"\"",
                    "\"articleGuide\": \"" + guide.getSlug() + "\"");
            modifier(version(), reglagesAvecGuide, "ADMIN").andExpect(status().isOk());

            // Le guide garde son adresse (200) mais sa canonique est le calculateur ; un autre article garde la sienne
            mockMvc.perform(get("/api/articles/{slug}", guide.getSlug())).andExpect(status().isOk())
                    .andExpect(jsonPath("$.canonique").value("/quelle-puissance-climatiseur"));
            mockMvc.perform(get("/api/articles/{slug}", autre.getSlug())).andExpect(status().isOk())
                    .andExpect(jsonPath("$.canonique").doesNotExist());

            // Aucun article n'est dans le sitemap : le calculateur est la seule adresse à indexer
            String pages = mockMvc.perform(get("/sitemap-pages.xml")).andReturn().getResponse().getContentAsString();
            assertThat(pages).contains("/quelle-puissance-climatiseur</loc>").doesNotContain("/blog/");
        } finally {
            articles.delete(guide);
            articles.delete(autre);
        }
    }
}
