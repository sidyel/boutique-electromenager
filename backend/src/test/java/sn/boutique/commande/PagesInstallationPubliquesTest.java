package sn.boutique.commande;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import sn.boutique.installation.service.SlugsInstallation;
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
    private String nomZoneInitial;
    private String slugZoneInitial;

    @org.springframework.beans.factory.annotation.Autowired
    sn.boutique.installation.service.PrestationAdminService prestations;
    @org.springframework.beans.factory.annotation.Autowired
    sn.boutique.commande.service.ZoneLivraisonAdminService zones;
    @org.springframework.beans.factory.annotation.Autowired
    sn.boutique.commande.depot.ZoneLivraisonDepot zoneDepot;

    @BeforeEach
    void preparer() {
        installationAvant = jdbc.sql("select installation_disponible from zone_livraison where id = :z").param("z", zoneId)
                .query(Boolean.class).single();
        jdbc.sql("update zone_livraison set installation_disponible = true, delai_installation_jours = 3, supplement_deplacement = 5000 where id = :z")
                .param("z", zoneId).update();
        nomZone = jdbc.sql("select nom from zone_livraison where id = :z").param("z", zoneId).query(String.class).single();
        nomZoneInitial = nomZone;
        slugZoneInitial = jdbc.sql("select slug from zone_livraison where id = :z").param("z", zoneId).query(String.class).single();
        nomService = "Installation test " + COMPTEUR.incrementAndGet();
        prestationId = jdbc.sql("""
                        insert into prestation (code, nom, description, inclus, prix, duree_creneaux, garantie_mois, actif)
                        values (:c, :n, 'Pose complète du split', '3 m de liaison', 35000, 1, 18, true) returning id
                        """).param("c", "T-" + COMPTEUR.get()).param("n", nomService).query(Long.class).single();
    }

    @AfterEach
    void nettoyer() {
        // Le nom et l'adresse de la zone d'essai reviennent à ce qu'ils étaient ; les anciennes adresses disparaissent
        jdbc.sql("update zone_livraison set nom = :n, slug = :s where id = :z").param("n", nomZoneInitial).param("s", slugZoneInitial)
                .param("z", zoneId).update();
        jdbc.sql("delete from historique_slug where (type_entite = 'ZONE' and entite_id = :z) or (type_entite = 'PRESTATION' and entite_id = :p)")
                .param("z", zoneId).param("p", prestationId).update();
        jdbc.sql("delete from prestation where id = :p").param("p", prestationId).update();
        jdbc.sql("update zone_livraison set installation_disponible = :i where id = :z").param("i", installationAvant)
                .param("z", zoneId).update();
        caches.getCache(sn.boutique.noyau.cache.CachesPublics.SITEMAP).clear();
    }

    @Test
    void laPageDUnServiceDansUneZoneVientDesReglages() throws Exception {
        String chemin = "/api/installation/" + SlugsInstallation.depuisNom(nomService) + "/" + SlugsInstallation.depuisNom(nomZone);
        JsonNode page = corps(mockMvc.perform(get(chemin)).andExpect(status().isOk()));
        assertThat(page.path("service").path("prix").asLong()).isEqualTo(35_000);
        assertThat(page.path("service").path("garantieMois").asInt()).isEqualTo(18);
        assertThat(page.path("zone").path("delaiInstallationJours").asInt()).isEqualTo(3);
        assertThat(page.path("zone").path("deplacement").asLong()).isEqualTo(5_000);
        assertThat(page.path("zone").path("nom").asString()).isEqualTo(nomZone);
    }

    @Test
    void uneZoneSansInstallationOuUnServiceInconnuRepond404() throws Exception {
        String service = SlugsInstallation.depuisNom(nomService);
        String zone = SlugsInstallation.depuisNom(nomZone);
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
        String lien = "/installation/" + SlugsInstallation.depuisNom(nomService) + "/" + SlugsInstallation.depuisNom(nomZone);
        assertThat(pages).contains("/faq</loc>", "/installation</loc>", lien + "</loc>");
        assertThat(pages).doesNotContain("/suivi", "/mes-versements", "/mon-devis", "/rendez-vous", "/admin", "/technicien", "/compte",
                "/commande", "/panier", "/recherche");
    }

    @Test
    void lAdresseEstEnregistreeEtLeRenommageDUnServiceRedirigeEn301() throws Exception {
        String ancien = SlugsInstallation.depuisNom(nomService);
        String zone = SlugsInstallation.depuisNom(nomZone);
        assertThat(jdbc.sql("select slug from prestation where id = :p").param("p", prestationId).query(String.class).single())
                .isEqualTo(ancien);

        String nouveauNom = "Pose complète split " + COMPTEUR.incrementAndGet();
        renommerService(nouveauNom);
        String nouveau = SlugsInstallation.depuisNom(nouveauNom);
        mockMvc.perform(get("/api/installation/" + nouveau + "/" + zone)).andExpect(status().isOk());
        mockMvc.perform(get("/api/installation/" + ancien + "/" + zone)).andExpect(status().isNotFound());
        JsonNode redirection = corps(mockMvc.perform(get("/api/redirections").param("chemin", "/installation/" + ancien + "/" + zone))
                .andExpect(status().isOk()));
        assertThat(redirection.path("statut").asInt()).isEqualTo(301);
        assertThat(redirection.path("destination").asString()).isEqualTo("/installation/" + nouveau + "/" + zone);
        // La page actuelle ne se redirige pas vers elle-même, un service inconnu n'a pas de redirection
        mockMvc.perform(get("/api/redirections").param("chemin", "/installation/" + nouveau + "/" + zone)).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/redirections").param("chemin", "/installation/inconnu/" + zone)).andExpect(status().isNotFound());

        // Redonner l'ancien nom : l'ancienne adresse redevient la bonne, et la dernière sert d'ancienne adresse
        renommerService(nomService);
        mockMvc.perform(get("/api/installation/" + ancien + "/" + zone)).andExpect(status().isOk());
        assertThat(corps(mockMvc.perform(get("/api/redirections").param("chemin", "/installation/" + nouveau + "/" + zone))
                .andExpect(status().isOk())).path("destination").asString()).isEqualTo("/installation/" + ancien + "/" + zone);
    }

    @Test
    void leRenommageDUneZoneRedirigeEn301EtLesDeuxAdressesChangeantSeSuivent() throws Exception {
        String service = SlugsInstallation.depuisNom(nomService);
        String ancienneZone = SlugsInstallation.depuisNom(nomZone);
        String nouveauNom = nomZone + " Nord";
        var zone = zoneDepot.findById(zoneId).orElseThrow();
        zones.modifier(zoneId, new sn.boutique.commande.dto.ZoneLivraisonAdmin.Requete(nouveauNom, zone.getVillesQuartiers(),
                zone.getTarif(), zone.getDelaiJours(), zone.isActif(), zone.getVersion(), null, null, null, null));
        String nouvelleZone = SlugsInstallation.depuisNom(nouveauNom);
        mockMvc.perform(get("/api/installation/" + service + "/" + nouvelleZone)).andExpect(status().isOk());
        mockMvc.perform(get("/api/installation/" + service + "/" + ancienneZone)).andExpect(status().isNotFound());
        // Les deux ont changé : une seule redirection vers la page actuelle (jamais de chaîne)
        String nouveauService = "Service renomme " + COMPTEUR.incrementAndGet();
        renommerService(nouveauService);
        JsonNode redirection = corps(mockMvc.perform(get("/api/redirections")
                .param("chemin", "/installation/" + service + "/" + ancienneZone)).andExpect(status().isOk()));
        assertThat(redirection.path("destination").asString())
                .isEqualTo("/installation/" + SlugsInstallation.depuisNom(nouveauService) + "/" + nouvelleZone);
    }

    private void renommerService(String nom) {
        long version = jdbc.sql("select version from prestation where id = :p").param("p", prestationId).query(Long.class).single();
        String code = jdbc.sql("select code from prestation where id = :p").param("p", prestationId).query(String.class).single();
        prestations.modifier(prestationId, new sn.boutique.installation.dto.PrestationAdmin.Requete(code, nom, "Pose complète du split",
                "3 m de liaison", 35_000, 1, 18, true, java.util.List.of(), version, null, null));
    }
}
