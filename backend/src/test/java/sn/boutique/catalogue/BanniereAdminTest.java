package sn.boutique.catalogue;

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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.boutique.catalogue.modele.Categorie;
import sn.boutique.support.FabriqueCatalogue;
import sn.boutique.support.FauxStockageMedia;
import sn.boutique.support.JwtEquipe;
import tools.jackson.databind.JsonNode;

/**
 * Bannières du back-office et message WhatsApp de l'équipe (6f-1) : création, validations, programmation par dates,
 * catégorie d'en-tête, avertissement sur un moyen de paiement inactif, verrou optimiste, libération des fichiers au
 * remplacement et à la suppression, cache public, rôles et journal.
 */
class BanniereAdminTest extends CatalogueTestBase {

    private static final String BASE = "/api/admin/bannieres";
    private static final String MESSAGES = "/api/admin/parametres/commandes";
    private static final AtomicLong COMPTEUR = new AtomicLong(System.nanoTime() % 1_000_000);

    @Autowired
    JdbcClient jdbc;
    @Autowired
    FauxStockageMedia stockage;

    @BeforeEach
    void preparer() {
        stockage.reinitialiser();
        viderLesCaches();
    }

    @AfterEach
    void nettoyer() {
        jdbc.sql("delete from banniere where texte_alternatif like 'Test 6f %'").update();
    }

    private ResultActions appel(MockHttpServletRequestBuilder requete, String corps, String role) throws Exception {
        requete.with(JwtEquipe.pour(jdbc, role));
        if (corps != null) {
            requete.contentType(MediaType.APPLICATION_JSON).content(corps);
        }
        return mockMvc.perform(requete);
    }

    private long compter(String condition) {
        return jdbc.sql("select count(*) from journal_administration where " + condition).query(Long.class).single();
    }

    private static String corps(String emplacement, Long categorieId, String titre, Long version, String... extras) {
        String supplement = extras.length == 0 ? "" : "," + String.join(",", extras);
        long n = COMPTEUR.incrementAndGet();
        return """
                {"emplacement":"%s","categorieId":%s,"imageOrdinateurUrl":"https://res.cloudinary.test/o-%d.jpg",
                 "imageMobileUrl":"https://res.cloudinary.test/m-%d.jpg","imageOrdinateurIdPublic":"dev/electromenager/bannieres/o-%d",
                 "imageMobileIdPublic":"dev/electromenager/bannieres/m-%d","texteAlternatif":"Test 6f %d","titre":%s,"position":0,
                 "actif":true,"version":%s%s}
                """.formatted(emplacement, categorieId, n, n, n, n, n, titre == null ? "null" : "\"" + titre + "\"", version, supplement);
    }

    private JsonNode creer(String titre) throws Exception {
        return corps(appel(post(BASE), corps("ACCUEIL_CARROUSEL", null, titre, null), "ADMIN").andExpect(status().isCreated()));
    }

    // ------------------------------------------------------------------------------------------ bannières

    @Test
    void creationEtLectureAvecEtatEtJournal() throws Exception {
        JsonNode b = creer("Soldes de la rentrée");
        assertThat(b.get("etat").asString()).isEqualTo("ACTIVE");
        assertThat(b.get("titre").asString()).isEqualTo("Soldes de la rentrée");
        assertThat(compter("action = 'BANNIERE_CREEE' and entite_id = '" + b.get("id").asLong() + "'")).isEqualTo(1);
        JsonNode liste = corps(appel(get(BASE), null, "ADMIN").andExpect(status().isOk()));
        assertThat(liste.findValues("id").stream().map(JsonNode::asLong)).contains(b.get("id").asLong());
    }

    @Test
    void lEtatSuitLaProgrammationEtLActivation() throws Exception {
        Instant maintenant = horloge.instant();
        JsonNode programmee = corps(appel(post(BASE), corps("ACCUEIL_PROMO", null, "Bientôt", null,
                "\"dateDebut\":\"" + maintenant.plus(Duration.ofDays(1)) + "\""), "ADMIN").andExpect(status().isCreated()));
        assertThat(programmee.get("etat").asString()).isEqualTo("PROGRAMMEE");
        JsonNode terminee = corps(appel(post(BASE), corps("ACCUEIL_PROMO", null, "Fini", null,
                "\"dateFin\":\"" + maintenant.minus(Duration.ofDays(1)) + "\""), "ADMIN").andExpect(status().isCreated()));
        assertThat(terminee.get("etat").asString()).isEqualTo("TERMINEE");
        JsonNode inactive = corps(appel(post(BASE), corps("PIED_DE_PAGE", null, "Arrêtée", null)
                .replace("\"actif\":true", "\"actif\":false"), "ADMIN").andExpect(status().isCreated()));
        assertThat(inactive.get("etat").asString()).isEqualTo("INACTIVE");

        appel(post(BASE), corps("ACCUEIL_PROMO", null, "Incohérente", null,
                "\"dateDebut\":\"" + maintenant.plus(Duration.ofDays(3)) + "\"",
                "\"dateFin\":\"" + maintenant.plus(Duration.ofDays(2)) + "\""), "ADMIN")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("PERIODE_INVALIDE"));
    }

    @Test
    void laCategorieEstObligatoireSeulementPourLEnteteDeCategorie() throws Exception {
        appel(post(BASE), corps("ENTETE_CATEGORIE", null, "Sans catégorie", null), "ADMIN")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("CATEGORIE_OBLIGATOIRE"));
        Categorie categorie = transaction.execute(statut -> FabriqueCatalogue.categorie(em));
        appel(post(BASE), corps("ACCUEIL_CARROUSEL", categorie.getId(), "Catégorie en trop", null), "ADMIN")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("CATEGORIE_INTERDITE"));
        JsonNode entete = corps(appel(post(BASE), corps("ENTETE_CATEGORIE", categorie.getId(), "Splits muraux", null), "ADMIN")
                .andExpect(status().isCreated()));
        assertThat(entete.get("categorieId").asLong()).isEqualTo(categorie.getId());
        assertThat(entete.get("categorieNom").asString()).isEqualTo(categorie.getNom());
        appel(post(BASE), corps("ENTETE_CATEGORIE", 999_999_999L, "Inconnue", null), "ADMIN")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("CATEGORIE_INCONNUE"));
    }

    @Test
    void lesLiensEtLesAdressesDImageSontControles() throws Exception {
        appel(post(BASE), corps("ACCUEIL_CARROUSEL", null, "Lien interne", null, "\"lien\":\"/categorie/splits-muraux\""), "ADMIN")
                .andExpect(status().isCreated());
        appel(post(BASE), corps("ACCUEIL_CARROUSEL", null, "Lien externe", null, "\"lien\":\"https://exemple.sn/offre\""), "ADMIN")
                .andExpect(status().isCreated());
        appel(post(BASE), corps("ACCUEIL_CARROUSEL", null, "Faux lien", null, "\"lien\":\"//pirate.example/x\""), "ADMIN")
                .andExpect(status().isBadRequest());
        appel(post(BASE), corps("ACCUEIL_CARROUSEL", null, "Lien javascript", null, "\"lien\":\"javascript:alert(1)\""), "ADMIN")
                .andExpect(status().isBadRequest());
        appel(post(BASE), corps("ACCUEIL_CARROUSEL", null, "Image http", null)
                .replaceFirst("https://res.cloudinary.test/o-", "http://res.cloudinary.test/o-"), "ADMIN")
                .andExpect(status().isBadRequest());
        appel(post(BASE), corps("ACCUEIL_CARROUSEL", null, "Sans texte alternatif", null)
                .replaceFirst("\"texteAlternatif\":\"Test 6f [0-9]+\"", "\"texteAlternatif\":\"\""), "ADMIN")
                .andExpect(status().isBadRequest());
    }

    @Test
    void unTexteQuiCiteUnPaiementInactifDemandeConfirmation() throws Exception {
        jdbc.sql("update parametres_site set paiement_livraison_actif = false where id = 1").update();
        String corps = corps("ACCUEIL_PROMO", null, "Payez à la livraison partout", null);
        appel(post(BASE), corps, "ADMIN").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("AVERTISSEMENT"))
                .andExpect(jsonPath("$.avertissements[0]").value(org.hamcrest.Matchers.containsString("livraison")));
        assertThat(jdbc.sql("select count(*) from banniere where titre = 'Payez à la livraison partout'")
                .query(Long.class).single()).isZero();
        appel(post(BASE + "?confirmer=true"), corps, "ADMIN").andExpect(status().isCreated());
    }

    @Test
    void deuxAdministrateursNeSEcrasentPas() throws Exception {
        JsonNode b = creer("Version un");
        long id = b.get("id").asLong();
        long version = b.get("version").asLong();
        JsonNode modifiee = corps(appel(put(BASE + "/" + id), corps("ACCUEIL_CARROUSEL", null, "Version deux", version), "ADMIN")
                .andExpect(status().isOk()));
        assertThat(modifiee.get("titre").asString()).isEqualTo("Version deux");
        appel(put(BASE + "/" + id), corps("ACCUEIL_CARROUSEL", null, "Version trois", version), "ADMIN")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("MODIFICATION_CONCURRENTE"));
        appel(put(BASE + "/" + id), corps("ACCUEIL_CARROUSEL", null, "Sans version", null), "ADMIN")
                .andExpect(status().isConflict());
        assertThat(compter("action = 'BANNIERE_MODIFIEE' and entite_id = '" + id + "'")).isEqualTo(1);
    }

    @Test
    void remplacerUneImageLibereLAncienFichierEtSupprimerLaBanniereLibereLesDeux() throws Exception {
        JsonNode b = creer("Images");
        long id = b.get("id").asLong();
        String ancienneOrdinateur = b.get("imageOrdinateurIdPublic").asString();
        String ancienneMobile = b.get("imageMobileIdPublic").asString();

        // Seule l'image pour ordinateur change : le fichier mobile reste
        String remplacement = corps("ACCUEIL_CARROUSEL", null, "Images", b.get("version").asLong())
                .replaceFirst("\"imageMobileUrl\":\"[^\"]+\"", "\"imageMobileUrl\":\"" + b.get("imageMobileUrl").asString() + "\"")
                .replaceFirst("\"imageMobileIdPublic\":\"[^\"]+\"", "\"imageMobileIdPublic\":\"" + ancienneMobile + "\"");
        JsonNode apres = corps(appel(put(BASE + "/" + id), remplacement, "ADMIN").andExpect(status().isOk()));
        attendre(() -> stockage.suppressions().contains(ancienneOrdinateur));
        assertThat(stockage.suppressions()).doesNotContain(ancienneMobile);

        appel(delete(BASE + "/" + id), null, "ADMIN").andExpect(status().isNoContent());
        attendre(() -> stockage.suppressions().contains(ancienneMobile));
        assertThat(stockage.suppressions()).contains(apres.get("imageOrdinateurIdPublic").asString());
        appel(get(BASE + "/" + id), null, "ADMIN").andExpect(status().isNotFound());
        assertThat(compter("action = 'BANNIERE_SUPPRIMEE' and entite_id = '" + id + "'")).isEqualTo(1);
    }

    @Test
    void uneModificationVideLeCachePublicDesBannieres() throws Exception {
        String url = "/api/bannieres?emplacement=ACCUEIL_PROMO";
        mockMvc.perform(get(url)).andExpect(status().isOk());
        JsonNode b = corps(appel(post(BASE), corps("ACCUEIL_PROMO", null, "Visible tout de suite", null), "ADMIN")
                .andExpect(status().isCreated()));
        JsonNode publiques = corps(mockMvc.perform(get(url)).andExpect(status().isOk()));
        assertThat(publiques.findValuesAsString("titre")).contains("Visible tout de suite");
        assertThat(b.get("id").asLong()).isPositive();
    }

    @Test
    void lesBannieresSontReserveesALAdministration() throws Exception {
        appel(get(BASE), null, "SERVICE_CLIENT").andExpect(status().isForbidden());
        appel(post(BASE), corps("PIED_DE_PAGE", null, "Interdit", null), "GESTIONNAIRE_STOCK").andExpect(status().isForbidden());
        appel(get(BASE), null, "SUPER_ADMIN").andExpect(status().isOk());
        mockMvc.perform(get(BASE)).andExpect(status().isUnauthorized());
    }

    // ------------------------------------------------------------------------------------------ message WhatsApp

    private JsonNode messages() throws Exception {
        return corps(appel(get(MESSAGES), null, "ADMIN").andExpect(status().isOk()));
    }

    @Test
    void leMessageWhatsappSEnregistreAvecLaVersionEtSeJournalise() throws Exception {
        JsonNode avant = messages();
        long version = avant.get("version").asLong();
        String corps = "{\"messageWhatsappConfirmation\":\"Bonjour, [nom du site] : confirmez la commande n° [numero] ?\","
                + "\"emailsNouvellesCommandes\":[\"equipe@exemple.sn\"]}";
        JsonNode apres = corps(appel(put(MESSAGES + "?version=" + version), corps, "ADMIN").andExpect(status().isOk()));
        assertThat(apres.get("version").asLong()).isGreaterThan(version);
        assertThat(apres.get("emailsNouvellesCommandes").get(0).asString()).isEqualTo("equipe@exemple.sn");
        assertThat(compter("action = 'PARAMETRES_COMMANDES_MODIFIES' and entite_id = 'messages'")).isPositive();

        // Une version périmée est refusée, sans rien écraser
        appel(put(MESSAGES + "?version=" + version), corps.replace("Bonjour", "Salut"), "ADMIN")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("MODIFICATION_CONCURRENTE"));
        assertThat(messages().get("messageWhatsappConfirmation").asString()).startsWith("Bonjour");
        appel(put(MESSAGES), corps, "ADMIN").andExpect(status().isBadRequest());
    }

    @Test
    void leMessageWhatsappQuiCiteUnPaiementInactifDemandeConfirmation() throws Exception {
        jdbc.sql("update parametres_site set paiement_livraison_actif = false where id = 1").update();
        String corps = "{\"messageWhatsappConfirmation\":\"Bonjour, réglez à la livraison la commande [numero]\","
                + "\"emailsNouvellesCommandes\":[]}";
        appel(put(MESSAGES + "?version=" + messages().get("version").asLong()), corps, "ADMIN")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("AVERTISSEMENT"));
        appel(put(MESSAGES + "?confirmer=true&version=" + messages().get("version").asLong()), corps, "ADMIN")
                .andExpect(status().isOk());
    }

    private static void attendre(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long limite = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!condition.getAsBoolean() && System.nanoTime() < limite) {
            Thread.sleep(50);
        }
        assertThat(condition.getAsBoolean()).as("condition remplie dans les 5 s").isTrue();
    }
}
