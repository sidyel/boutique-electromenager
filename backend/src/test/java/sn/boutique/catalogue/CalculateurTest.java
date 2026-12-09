package sn.boutique.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.ResultActions;
import sn.boutique.support.JwtEquipe;

/** Réglages du calculateur de puissance (ADR 0015). La ligne des paramètres est restaurée après chaque test. */
class CalculateurTest extends CatalogueTestBase {

    private static final String ADMIN = "/api/admin/parametres/calculateur";

    @Autowired
    JdbcClient jdbc;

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
}
