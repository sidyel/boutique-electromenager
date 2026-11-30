package sn.boutique.commande;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.support.JwtEquipe;
import tools.jackson.databind.JsonNode;

/**
 * Codes promo du back-office (6f-1) : création, validations, période et plafonds, catégories ciblées, états, statistiques,
 * verrou optimiste, code utilisé (ni supprimé ni renommé, mais désactivable), rôles et journal.
 */
class CodePromoAdminTest extends CommandeTestBase {

    private static final String BASE = "/api/admin/codes-promo";
    private static final AtomicLong COMPTEUR = new AtomicLong(System.nanoTime() % 1_000_000);

    private ResultActions appel(MockHttpServletRequestBuilder requete, String corps, String role) throws Exception {
        requete.with(JwtEquipe.pour(jdbc, role));
        if (corps != null) {
            requete.contentType(MediaType.APPLICATION_JSON).content(corps);
        }
        return mockMvc.perform(requete);
    }

    private static String nouveauCode() {
        return "T6F" + COMPTEUR.incrementAndGet();
    }

    /** Corps de requête ; {@code extras} sont des propriétés JSON supplémentaires, déjà formatées (« "actif":false »). */
    private static String corps(String code, String type, long valeur, Long version, String... extras) {
        String supplement = extras.length == 0 ? "" : "," + String.join(",", extras);
        return """
                {"code":"%s","type":"%s","valeur":%d,"montantMinimum":0,"actif":true,"version":%s%s}
                """.formatted(code, type, valeur, version, supplement);
    }

    private JsonNode creer(String code) throws Exception {
        return corps(appel(post(BASE), corps(code, "POURCENTAGE", 10, null), "ADMIN").andExpect(status().isCreated()));
    }

    private long compter(String condition) {
        return jdbc.sql("select count(*) from journal_administration where " + condition).query(Long.class).single();
    }

    @AfterEach
    void nettoyer() {
        jdbc.sql("update commande set code_promo = null where code_promo like 'T6F%'").update();
        jdbc.sql("delete from code_promo where code like 'T6F%'").update();
    }

    @Test
    void creationEnMajusculesAvecEtatActifEtStatistiquesNulles() throws Exception {
        String code = nouveauCode();
        JsonNode c = corps(appel(post(BASE), corps(code.toLowerCase(), "POURCENTAGE", 15, null), "ADMIN")
                .andExpect(status().isCreated()));
        assertThat(c.get("code").asString()).isEqualTo(code);
        assertThat(c.get("etat").asString()).isEqualTo("ACTIF");
        assertThat(c.get("statistiques").get("commandes").asLong()).isZero();
        assertThat(compter("action = 'CODE_PROMO_CREE' and entite_id = '" + c.get("id").asLong() + "'")).isEqualTo(1);
    }

    @Test
    void laLivraisonOfferteIgnoreLaValeurEtLesValeursIncoherentesSontRefusees() throws Exception {
        JsonNode offerte = corps(appel(post(BASE), corps(nouveauCode(), "LIVRAISON_OFFERTE", 50, null), "ADMIN")
                .andExpect(status().isCreated()));
        assertThat(offerte.get("valeur").asLong()).isZero();

        appel(post(BASE), corps(nouveauCode(), "POURCENTAGE", 101, null), "ADMIN")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("VALEUR_INVALIDE"));
        appel(post(BASE), corps(nouveauCode(), "MONTANT_FIXE", 0, null), "ADMIN")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("VALEUR_INVALIDE"));
        appel(post(BASE), corps("a b", "POURCENTAGE", 10, null), "ADMIN")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("CODE_INVALIDE"));
        appel(post(BASE), corps("AB", "POURCENTAGE", 10, null), "ADMIN").andExpect(status().isBadRequest());
    }

    @Test
    void laPeriodeEtLesLimitesDoiventEtreCoherentes() throws Exception {
        Instant maintenant = horloge.instant();
        String debut = "\"dateDebut\":\"" + maintenant.plus(Duration.ofDays(2)) + "\"";
        String finAvant = "\"dateFin\":\"" + maintenant.plus(Duration.ofDays(1)) + "\"";
        appel(post(BASE), corps(nouveauCode(), "POURCENTAGE", 10, null, debut, finAvant), "ADMIN")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("PERIODE_INVALIDE"));
        appel(post(BASE), corps(nouveauCode(), "POURCENTAGE", 10, null, "\"utilisationsMax\":5", "\"utilisationsParClient\":6"), "ADMIN")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("LIMITES_INCOHERENTES"));
    }

    @Test
    void lEtatSuitLaPeriodeLePlafondEtLActivation() throws Exception {
        Instant maintenant = horloge.instant();
        JsonNode programme = corps(appel(post(BASE), corps(nouveauCode(), "POURCENTAGE", 10, null,
                "\"dateDebut\":\"" + maintenant.plus(Duration.ofDays(1)) + "\""), "ADMIN").andExpect(status().isCreated()));
        assertThat(programme.get("etat").asString()).isEqualTo("PROGRAMME");

        JsonNode expire = corps(appel(post(BASE), corps(nouveauCode(), "POURCENTAGE", 10, null,
                "\"dateDebut\":\"" + maintenant.minus(Duration.ofDays(3)) + "\"",
                "\"dateFin\":\"" + maintenant.minus(Duration.ofDays(1)) + "\""), "ADMIN").andExpect(status().isCreated()));
        assertThat(expire.get("etat").asString()).isEqualTo("EXPIRE");

        JsonNode epuise = corps(appel(post(BASE), corps(nouveauCode(), "POURCENTAGE", 10, null, "\"utilisationsMax\":2"), "ADMIN")
                .andExpect(status().isCreated()));
        jdbc.sql("update code_promo set nombre_utilisations = 2 where id = :id").param("id", epuise.get("id").asLong()).update();
        assertThat(corps(appel(get(BASE + "/" + epuise.get("id").asLong()), null, "ADMIN").andExpect(status().isOk()))
                .get("etat").asString()).isEqualTo("EPUISE");

        JsonNode inactif = corps(appel(post(BASE), corps(nouveauCode(), "POURCENTAGE", 10, null).replace("\"actif\":true", "\"actif\":false"),
                "ADMIN").andExpect(status().isCreated()));
        assertThat(inactif.get("etat").asString()).isEqualTo("INACTIF");

        JsonNode liste = corps(appel(get(BASE), null, "ADMIN").andExpect(status().isOk()));
        assertThat(liste.findValuesAsString("code")).contains(programme.get("code").asString(), expire.get("code").asString());
    }

    @Test
    void lesCategoriesCibleesSontEnregistreesEtUneCategorieInconnueEstRefusee() throws Exception {
        JsonNode c = corps(appel(post(BASE), corps(nouveauCode(), "POURCENTAGE", 10, null,
                "\"categorieIds\":[" + categorie.getId() + "]"), "ADMIN").andExpect(status().isCreated()));
        assertThat(c.get("categories")).hasSize(1);
        assertThat(c.get("categories").get(0).get("id").asLong()).isEqualTo(categorie.getId());

        // Retirer toutes les catégories : le code vaut de nouveau pour tout le catalogue
        JsonNode sans = corps(appel(put(BASE + "/" + c.get("id").asLong()),
                corps(c.get("code").asString(), "POURCENTAGE", 10, c.get("version").asLong(), "\"categorieIds\":[]"), "ADMIN")
                .andExpect(status().isOk()));
        assertThat(sans.get("categories")).isEmpty();

        appel(post(BASE), corps(nouveauCode(), "POURCENTAGE", 10, null, "\"categorieIds\":[999999999]"), "ADMIN")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("CATEGORIE_INCONNUE"));
    }

    @Test
    void unCodeExistantNePeutPasEtreRecree() throws Exception {
        JsonNode c = creer(nouveauCode());
        appel(post(BASE), corps(c.get("code").asString().toLowerCase(), "POURCENTAGE", 5, null), "ADMIN")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CODE_DEJA_UTILISE"));
    }

    @Test
    void deuxAdministrateursNeSEcrasentPasEtLeJournalGardeLAvantEtLApres() throws Exception {
        JsonNode c = creer(nouveauCode());
        long id = c.get("id").asLong();
        long version = c.get("version").asLong();
        JsonNode modifie = corps(appel(put(BASE + "/" + id), corps(c.get("code").asString(), "POURCENTAGE", 20, version), "ADMIN")
                .andExpect(status().isOk()));
        assertThat(modifie.get("valeur").asLong()).isEqualTo(20);
        assertThat(modifie.get("version").asLong()).isGreaterThan(version);

        // La seconde personne écrit avec l'ancienne version
        appel(put(BASE + "/" + id), corps(c.get("code").asString(), "POURCENTAGE", 30, version), "ADMIN")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("MODIFICATION_CONCURRENTE"));
        appel(put(BASE + "/" + id), corps(c.get("code").asString(), "POURCENTAGE", 30, null), "ADMIN")
                .andExpect(status().isConflict());
        assertThat(compter("action = 'CODE_PROMO_MODIFIE' and entite_id = '" + id + "'")).isEqualTo(1);
    }

    @Test
    void unCodeNonUtiliseSeSupprimeMaisUnCodeUtiliseSeDesactive() throws Exception {
        JsonNode libre = creer(nouveauCode());
        appel(delete(BASE + "/" + libre.get("id").asLong()), null, "ADMIN").andExpect(status().isNoContent());
        appel(get(BASE + "/" + libre.get("id").asLong()), null, "ADMIN").andExpect(status().isNotFound());
        assertThat(compter("action = 'CODE_PROMO_SUPPRIME' and entite_id = '" + libre.get("id").asLong() + "'")).isEqualTo(1);

        JsonNode utilise = creer(nouveauCode());
        long id = utilise.get("id").asLong();
        jdbc.sql("update code_promo set nombre_utilisations = 3 where id = :id").param("id", id).update();
        appel(delete(BASE + "/" + id), null, "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CODE_UTILISE"));
        // Plus de changement de nom, ni de plafond sous les utilisations déjà faites
        long version = corps(appel(get(BASE + "/" + id), null, "ADMIN").andExpect(status().isOk())).get("version").asLong();
        appel(put(BASE + "/" + id), corps(nouveauCode(), "POURCENTAGE", 10, version), "ADMIN")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("CODE_UTILISE"));
        appel(put(BASE + "/" + id), corps(utilise.get("code").asString(), "POURCENTAGE", 10, version, "\"utilisationsMax\":2"), "ADMIN")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PLAFOND_INFERIEUR_AUX_UTILISATIONS"));
        // Mais il se désactive
        JsonNode inactif = corps(appel(put(BASE + "/" + id),
                corps(utilise.get("code").asString(), "POURCENTAGE", 10, version).replace("\"actif\":true", "\"actif\":false"), "ADMIN")
                .andExpect(status().isOk()));
        assertThat(inactif.get("etat").asString()).isEqualTo("INACTIF");
    }

    @Test
    void lesStatistiquesCompterontLesCommandesNonAnnuleesAvecLeurRemiseEtLeurChiffreDAffaires() throws Exception {
        JsonNode c = creer(nouveauCode());
        String numero = commanderAvecCode(c.get("code").asString(), 2_000);
        jdbc.sql("update code_promo set nombre_utilisations = 1 where id = :id").param("id", c.get("id").asLong()).update();

        JsonNode detail = corps(appel(get(BASE + "/" + c.get("id").asLong()), null, "ADMIN").andExpect(status().isOk()));
        long total = jdbc.sql("select total from commande where numero = :n").param("n", numero).query(Long.class).single();
        assertThat(detail.get("statistiques").get("commandes").asLong()).isEqualTo(1);
        assertThat(detail.get("statistiques").get("remiseTotale").asLong()).isEqualTo(2_000);
        assertThat(detail.get("statistiques").get("chiffreAffaires").asLong()).isEqualTo(total);

        jdbc.sql("update commande set statut = 'ANNULEE' where numero = :n").param("n", numero).update();
        assertThat(corps(appel(get(BASE + "/" + c.get("id").asLong()), null, "ADMIN").andExpect(status().isOk()))
                .get("statistiques").get("commandes").asLong()).isZero();
    }

    @Test
    void unCodeCiteParUneCommandeNePeutPasEtreSupprimeMemeSansCompteurDUtilisations() throws Exception {
        JsonNode c = creer(nouveauCode());
        commanderAvecCode(c.get("code").asString(), 1_000);
        appel(delete(BASE + "/" + c.get("id").asLong()), null, "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CODE_UTILISE"));
    }

    @Test
    void lesCodesPromoSontReservesALAdministration() throws Exception {
        appel(get(BASE), null, "SERVICE_CLIENT").andExpect(status().isForbidden());
        appel(post(BASE), corps(nouveauCode(), "POURCENTAGE", 10, null), "GESTIONNAIRE_STOCK").andExpect(status().isForbidden());
        appel(get(BASE), null, "SUPER_ADMIN").andExpect(status().isOk());
        mockMvc.perform(get(BASE)).andExpect(status().isUnauthorized());
    }

    /** Passe une commande puis lui attribue le code et une remise (le calcul de la remise est testé avec le panier). */
    private String commanderAvecCode(String code, long remise) throws Exception {
        VarianteProduit variante = variante(100_000, 5);
        String jeton = panierAvec(variante, 1);
        String telephone = "77%07d".formatted(COMPTEUR.incrementAndGet() % 10_000_000);
        String numero = corps(commander(jeton, null, cle(), requete(telephone, "A_LA_LIVRAISON", 102_000))
                .andExpect(status().isCreated())).get("numero").asString();
        jdbc.sql("update commande set code_promo = :c, remise = :r, total = sous_total + frais_livraison - :r where numero = :n")
                .param("c", code).param("r", remise).param("n", numero).update();
        return numero;
    }
}
