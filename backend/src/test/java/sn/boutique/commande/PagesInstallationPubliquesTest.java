package sn.boutique.commande;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import sn.boutique.installation.service.InstallationPublicService;
import tools.jackson.databind.JsonNode;

/**
 * Pages « installation par service et par zone » (E7) : une page par paire, au contenu tiré des réglages, 404 hors
 * des zones couvertes ; le sitemap les liste, avec la FAQ, et ne contient aucune page à jeton ni privée.
 */
class PagesInstallationPubliquesTest extends CommandeTestBase {

    private static final AtomicLong COMPTEUR = new AtomicLong(System.nanoTime() % 1_000_000);

    @org.springframework.beans.factory.annotation.Autowired
    org.springframework.cache.CacheManager caches;

    private boolean installationAvant;
    private String nomZone;
    private String nomService;
    private long prestationId;

    @BeforeEach
    void preparer() {
        installationAvant = jdbc.sql("select installation_disponible from zone_livraison where id = :z").param("z", zoneId)
                .query(Boolean.class).single();
        jdbc.sql("update zone_livraison set installation_disponible = true, delai_installation_jours = 3, supplement_deplacement = 5000 where id = :z")
                .param("z", zoneId).update();
        nomZone = jdbc.sql("select nom from zone_livraison where id = :z").param("z", zoneId).query(String.class).single();
        nomService = "Installation test " + COMPTEUR.incrementAndGet();
        prestationId = jdbc.sql("""
                        insert into prestation (code, nom, description, inclus, prix, duree_creneaux, garantie_mois, actif)
                        values (:c, :n, 'Pose complète du split', '3 m de liaison', 35000, 1, 18, true) returning id
                        """).param("c", "T-" + COMPTEUR.get()).param("n", nomService).query(Long.class).single();
    }

    @AfterEach
    void nettoyer() {
        jdbc.sql("delete from prestation where id = :p").param("p", prestationId).update();
        jdbc.sql("update zone_livraison set installation_disponible = :i where id = :z").param("i", installationAvant)
                .param("z", zoneId).update();
        caches.getCache(sn.boutique.noyau.cache.CachesPublics.SITEMAP).clear();
    }

    @Test
    void laPageDUnServiceDansUneZoneVientDesReglages() throws Exception {
        String chemin = "/api/installation/" + InstallationPublicService.slug(nomService) + "/" + InstallationPublicService.slug(nomZone);
        JsonNode page = corps(mockMvc.perform(get(chemin)).andExpect(status().isOk()));
        assertThat(page.path("service").path("prix").asLong()).isEqualTo(35_000);
        assertThat(page.path("service").path("garantieMois").asInt()).isEqualTo(18);
        assertThat(page.path("zone").path("delaiInstallationJours").asInt()).isEqualTo(3);
        assertThat(page.path("zone").path("deplacement").asLong()).isEqualTo(5_000);
        assertThat(page.path("zone").path("nom").asString()).isEqualTo(nomZone);
    }

    @Test
    void uneZoneSansInstallationOuUnServiceInconnuRepond404() throws Exception {
        String service = InstallationPublicService.slug(nomService);
        String zone = InstallationPublicService.slug(nomZone);
        mockMvc.perform(get("/api/installation/inconnu/" + zone)).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/installation/" + service + "/inconnue")).andExpect(status().isNotFound());
        jdbc.sql("update zone_livraison set installation_disponible = false where id = :z").param("z", zoneId).update();
        mockMvc.perform(get("/api/installation/" + service + "/" + zone)).andExpect(status().isNotFound());
        jdbc.sql("update prestation set actif = false where id = :p").param("p", prestationId).update();
        jdbc.sql("update zone_livraison set installation_disponible = true where id = :z").param("z", zoneId).update();
        mockMvc.perform(get("/api/installation/" + service + "/" + zone)).andExpect(status().isNotFound());
    }

    @Test
    void leSitemapListeLesPagesPubliquesEtAucunePageAJeton() throws Exception {
        caches.getCache(sn.boutique.noyau.cache.CachesPublics.SITEMAP).clear();
        String pages = mockMvc.perform(get("/sitemap-pages.xml")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String lien = "/installation/" + InstallationPublicService.slug(nomService) + "/" + InstallationPublicService.slug(nomZone);
        assertThat(pages).contains("/faq</loc>", "/installation</loc>", lien + "</loc>");
        assertThat(pages).doesNotContain("/suivi", "/mes-versements", "/mon-devis", "/rendez-vous", "/admin", "/technicien", "/compte",
                "/commande", "/panier", "/recherche");
    }
}
