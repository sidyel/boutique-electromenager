package sn.boutique.commande;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.support.FabriqueCatalogue;
import sn.boutique.support.JwtEquipe;
import tools.jackson.databind.JsonNode;

/**
 * Zones de livraison et tarifs (6e) : création, modification avec verrou optimiste, nom unique, désactivation, suppression
 * refusée quand des commandes utilisent la zone, tarif sans effet sur les commandes passées, rôles et journal.
 */
class ZoneLivraisonAdminTest extends CommandeTestBase {

    private static final String BASE = "/api/admin/zones-livraison";
    private static final AtomicLong COMPTEUR = new AtomicLong(System.nanoTime() % 1_000_000);

    private ResultActions appel(MockHttpServletRequestBuilder requete, String corps, String role) throws Exception {
        requete.with(JwtEquipe.pour(jdbc, role));
        if (corps != null) {
            requete.contentType(MediaType.APPLICATION_JSON).content(corps);
        }
        return mockMvc.perform(requete);
    }

    private static String corps(String nom, long tarif, boolean actif, Long version) {
        return """
                {"nom":"%s","villesQuartiers":["Plateau"," Médina ","Plateau"],"tarif":%d,"delaiJours":1,"actif":%s,"version":%s}
                """.formatted(nom, tarif, actif, version);
    }

    private JsonNode creer(String nom, long tarif) throws Exception {
        return corps(appel(post(BASE), corps(nom, tarif, true, null), "ADMIN").andExpect(status().isCreated()));
    }

    private long compter(String condition) {
        return jdbc.sql("select count(*) from journal_administration where " + condition).query(Long.class).single();
    }

    /** Une commande à la livraison dans la zone de test de la base ({@code zoneId}). */
    private String commanderDansLaZone(long zone) throws Exception {
        this.zoneId = zone;
        VarianteProduit variante = variante(100_000, 5);
        String jeton = panierAvec(variante, 1);
        String telephone = "77%07d".formatted(COMPTEUR.incrementAndGet() % 10_000_000);
        return corps(commander(jeton, null, cle(), requete(telephone, "A_LA_LIVRAISON", 102_000))
                .andExpect(status().isCreated())).get("numero").asString();
    }

    @AfterEach
    void nettoyer() {
        // Les zones créées ici portent un nom unique ; celles qui ont des commandes restent (clé étrangère) mais inactives
        jdbc.sql("update zone_livraison set actif = false where nom like 'Zone test %'").update();
    }

    @Test
    void creationAvecNettoyageDesVillesEtNomUnique() throws Exception {
        String nom = FabriqueCatalogue.unique("Zone test Almadies");
        JsonNode zone = creer(nom, 3_000);
        assertThat(zone.get("villesQuartiers")).hasSize(2); // doublon et espaces retirés
        assertThat(zone.get("commandes").asLong()).isZero();
        assertThat(compter("action = 'ZONE_LIVRAISON_CREEE' and entite_id = '" + zone.get("id").asLong() + "'")).isEqualTo(1);

        appel(post(BASE), corps(nom.toUpperCase(), 1_000, true, null), "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ZONE_EXISTANTE"));
        appel(post(BASE), "{\"nom\":\" \",\"villesQuartiers\":[],\"tarif\":-5,\"delaiJours\":99,\"actif\":true}", "ADMIN")
                .andExpect(status().isBadRequest());
    }

    @Test
    void lInstallationParZoneSeRegleEtUnFormulairePartielNEffaceRien() throws Exception {
        String nom = FabriqueCatalogue.unique("Zone installation");
        JsonNode zone = corps(appel(post(BASE), """
                {"nom":"%s","villesQuartiers":["Pikine"],"tarif":3000,"delaiJours":1,"actif":true,"installationDisponible":true,
                 "delaiInstallationJours":3,"capaciteCreneau":4,"supplementDeplacement":5000}
                """.formatted(nom), "ADMIN").andExpect(status().isCreated()));
        assertThat(zone.get("installationDisponible").asBoolean()).isTrue();
        assertThat(zone.get("delaiInstallationJours").asInt()).isEqualTo(3);
        assertThat(zone.get("capaciteCreneau").asInt()).isEqualTo(4);
        assertThat(zone.get("supplementDeplacement").asLong()).isEqualTo(5_000);

        // Une requête sans les champs d'installation (ancien formulaire) ne les touche pas
        long id = zone.get("id").asLong();
        appel(put(BASE + "/" + id), corps(nom, 3_500, true, zone.get("version").asLong()), "ADMIN").andExpect(status().isOk());
        var ligne = jdbc.sql("select installation_disponible, delai_installation_jours, capacite_creneau, supplement_deplacement "
                + "from zone_livraison where id = :id").param("id", id).query().singleRow();
        assertThat(ligne.get("installation_disponible")).isEqualTo(true);
        assertThat(((Number) ligne.get("supplement_deplacement")).longValue()).isEqualTo(5_000);
        // Valeurs invalides refusées
        appel(post(BASE), """
                {"nom":"%s","villesQuartiers":[],"tarif":1,"delaiJours":1,"actif":true,"capaciteCreneau":-1}
                """.formatted(FabriqueCatalogue.unique("Zone invalide")), "ADMIN").andExpect(status().isBadRequest());
    }

    @Test
    void modificationAvecVerrouOptimiste() throws Exception {
        JsonNode zone = creer(FabriqueCatalogue.unique("Zone test Pikine"), 2_500);
        long id = zone.get("id").asLong();
        long version = zone.get("version").asLong();

        JsonNode modifiee = corps(appel(put(BASE + "/" + id), corps(zone.get("nom").asString(), 3_500, true, version), "ADMIN")
                .andExpect(status().isOk()));
        assertThat(modifiee.get("tarif").asLong()).isEqualTo(3_500);
        assertThat(modifiee.get("version").asLong()).isGreaterThan(version);

        // Version périmée : refusée, rien n'est écrasé
        appel(put(BASE + "/" + id), corps(zone.get("nom").asString(), 9_999, true, version), "ADMIN")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("MODIFICATION_CONCURRENTE"));
        // Sans version : refusée aussi
        appel(put(BASE + "/" + id), corps(zone.get("nom").asString(), 9_999, true, null), "ADMIN")
                .andExpect(status().isConflict());
        assertThat(jdbc.sql("select tarif from zone_livraison where id = :id").param("id", id).query(Long.class).single())
                .isEqualTo(3_500L);
        assertThat(compter("action = 'ZONE_LIVRAISON_MODIFIEE' and entite_id = '" + id + "'")).isEqualTo(1);
    }

    @Test
    void uneZoneSansCommandeSeSupprimeUneZoneUtiliseeNonEtChangerLeTarifNeToucheAucuneCommandePassee() throws Exception {
        JsonNode libre = creer(FabriqueCatalogue.unique("Zone test Libre"), 1_000);
        appel(delete(BASE + "/" + libre.get("id").asLong()), null, "ADMIN").andExpect(status().isNoContent());
        assertThat(jdbc.sql("select count(*) from zone_livraison where id = :id").param("id", libre.get("id").asLong())
                .query(Long.class).single()).isZero();

        JsonNode zone = creer(FabriqueCatalogue.unique("Zone test Utilisee"), 2_000);
        long id = zone.get("id").asLong();
        String numero = commanderDansLaZone(id);
        assertThat(jdbc.sql("select frais_livraison from commande where numero = :n").param("n", numero)
                .query(Long.class).single()).isEqualTo(2_000L);

        // Utilisée : la suppression est refusée, avec le nombre de commandes
        appel(delete(BASE + "/" + id), null, "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ZONE_UTILISEE"));
        // Le compteur de la liste le montre
        JsonNode liste = corps(appel(get(BASE), null, "ADMIN").andExpect(status().isOk()));
        long utilisations = -1;
        for (JsonNode ligne : liste) {
            if (ligne.get("id").asLong() == id) {
                utilisations = ligne.get("commandes").asLong();
            }
        }
        assertThat(utilisations).isEqualTo(1);

        // Tarif relevé puis zone désactivée : la commande passée garde ses frais et son total
        long version = zone.get("version").asLong();
        JsonNode relevee = corps(appel(put(BASE + "/" + id), corps(zone.get("nom").asString(), 9_000, true, version), "ADMIN")
                .andExpect(status().isOk()));
        appel(put(BASE + "/" + id), corps(zone.get("nom").asString(), 9_000, false, relevee.get("version").asLong()), "ADMIN")
                .andExpect(status().isOk());
        assertThat(jdbc.sql("select frais_livraison || '/' || total from commande where numero = :n").param("n", numero)
                .query(String.class).single()).isEqualTo("2000/102000");

        // Désactivée : absente des zones proposées aux clients, présente dans l'administration
        JsonNode publiques = corps(mockMvc.perform(get("/api/livraison/zones")).andExpect(status().isOk()));
        for (JsonNode publique : publiques) {
            assertThat(publique.get("id").asLong()).isNotEqualTo(id);
        }
    }

    @Test
    void seulsAdminEtSuperAdminGerentLesZones() throws Exception {
        for (String role : new String[] {"SERVICE_CLIENT", "GESTIONNAIRE_STOCK"}) {
            appel(get(BASE), null, role).andExpect(status().isForbidden());
            appel(post(BASE), corps("Zone test Intrus", 1, true, null), role).andExpect(status().isForbidden());
        }
        mockMvc.perform(get(BASE)).andExpect(status().isUnauthorized());
        appel(get(BASE), null, "SUPER_ADMIN").andExpect(status().isOk());
        appel(delete(BASE + "/99999999"), null, "ADMIN").andExpect(status().isNotFound());
    }
}
