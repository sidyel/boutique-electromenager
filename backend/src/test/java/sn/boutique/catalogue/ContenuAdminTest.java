package sn.boutique.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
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
import sn.boutique.catalogue.modele.Marque;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.contenu.service.NettoyeurHtml;
import sn.boutique.support.FauxStockageMedia;
import sn.boutique.support.JwtEquipe;
import tools.jackson.databind.JsonNode;

/**
 * Articles et pages du back-office (6f-2) : nettoyage du HTML côté serveur, adresses (réservées, uniques, ancien slug en 301),
 * brouillon invisible au public, modèles légaux « à faire relire par un juriste » dont la publication demande confirmation,
 * verrou optimiste, produits liés, image de couverture libérée, rôles et journal.
 */
class ContenuAdminTest extends CatalogueTestBase {

    private static final String PAGES = "/api/admin/pages";
    private static final String ARTICLES = "/api/admin/articles";
    private static final AtomicLong COMPTEUR = new AtomicLong(System.nanoTime() % 1_000_000);

    @Autowired
    JdbcClient jdbc;
    @Autowired
    FauxStockageMedia stockage;
    @Autowired
    NettoyeurHtml nettoyeur;

    @BeforeEach
    void preparer() {
        stockage.reinitialiser();
        viderLesCaches();
    }

    @AfterEach
    void nettoyer() {
        jdbc.sql("delete from historique_slug where ancien_slug like 't6f-%'").update();
        jdbc.sql("delete from page_statique where slug like 't6f-%' or slug in ('cgv', 'mentions-legales', 'confidentialite', 'livraison', 'retours-garantie')").update();
        jdbc.sql("delete from article where slug like 't6f-%'").update();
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

    private static String nouveauSlug() {
        return "t6f-" + COMPTEUR.incrementAndGet();
    }

    private static String json(String texte) {
        return texte.replace("\\", "\\\\").replace("\"", "\\\"").replace("\r", "\\r").replace("\n", "\\n");
    }

    private static String page(String slug, String titre, String contenu, boolean publiee, boolean aRelire, Long version) {
        return """
                {"slug":"%s","titre":"%s","contenu":"%s","publiee":%s,"aRelire":%s,"version":%s}
                """.formatted(slug, titre, json(contenu), publiee, aRelire, version);
    }

    private JsonNode creerPage(String slug, String contenu, boolean publiee) throws Exception {
        return corps(appel(post(PAGES), page(slug, "Page " + slug, contenu, publiee, false, null), "ADMIN").andExpect(status().isCreated()));
    }

    private static String article(String slug, String titre, String contenu, boolean publie, Long version, String... extras) {
        String supplement = extras.length == 0 ? "" : "," + String.join(",", extras);
        return """
                {"slug":"%s","titre":"%s","contenu":%s,"publie":%s,"version":%s%s}
                """.formatted(slug, titre, contenu == null ? "null" : "\"" + json(contenu) + "\"", publie, version, supplement);
    }

    private JsonNode creerArticle(String slug, boolean publie) throws Exception {
        return corps(appel(post(ARTICLES), article(slug, "Article " + slug, "<p>Contenu</p>", publie, null), "ADMIN")
                .andExpect(status().isCreated()));
    }

    // ------------------------------------------------------------------------------------------ nettoyage HTML

    @Test
    void leHtmlEstNettoyeCoteServeurAvantDEtreEnregistre() {
        String sale = "<h1>Titre</h1><p onclick=\"vol()\">Texte <script>alert(1)</script><b>gras</b></p>"
                + "<a href=\"javascript:alert(1)\">piège</a><a href=\"https://exemple.sn/x\" target=\"_blank\">lien</a>"
                + "<iframe src=\"https://pirate.example\"></iframe><img src=x onerror=alert(1)><img src=\"https://exemple.sn/i.jpg\" alt=\"ok\">"
                + "<style>body{display:none}</style><form action=\"/x\"><input name=\"a\"></form><p style=\"color:red\">rouge</p>";
        String propre = nettoyeur.nettoyer(sale);
        assertThat(propre).contains("<h2>Titre</h2>").contains("<b>gras</b>").contains("rouge")
                .contains("href=\"https://exemple.sn/x\"").contains("rel=\"noopener nofollow\"")
                .contains("src=\"https://exemple.sn/i.jpg\"").contains("alt=\"ok\"");
        assertThat(propre).doesNotContain("script").doesNotContain("onclick").doesNotContain("javascript:")
                .doesNotContain("iframe").doesNotContain("onerror").doesNotContain("<style").doesNotContain("<form")
                .doesNotContain("<input").doesNotContain("style=").doesNotContain("target=").doesNotContain("src=x");
        assertThat(nettoyeur.nettoyer("   ")).isNull();
        assertThat(nettoyeur.nettoyer("<script>x()</script>")).isNull();
        assertThat(nettoyeur.texte("<p>Prix &amp; <b>qualité</b></p>")).isEqualTo("Prix & qualité");
    }

    @Test
    void lApercuMontreLeHtmlTelQuIlSeraServi() throws Exception {
        JsonNode apercu = corps(appel(post("/api/admin/contenu/apercu"),
                "{\"html\":\"<p>Bonjour <script>x()</script><strong>Awa</strong></p>\"}", "ADMIN").andExpect(status().isOk()));
        assertThat(apercu.get("html").asString()).isEqualTo("<p>Bonjour <strong>Awa</strong></p>");
        assertThat(apercu.get("caracteres").asInt()).isEqualTo("Bonjour Awa".length());
    }

    @Test
    void unContenuDeVoyageurEstNettoyeALEnregistrementEtRelu() throws Exception {
        String slug = nouveauSlug();
        JsonNode p = creerPage(slug, "<p onclick='x()'>Bonjour</p><script>mal()</script>", true);
        assertThat(p.get("contenu").asString()).isEqualTo("<p>Bonjour</p>");
        appel(post(PAGES), page(nouveauSlug(), "Vide", "<script>x()</script>", true, false, null), "ADMIN")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("CONTENU_REQUIS"));
    }

    // ------------------------------------------------------------------------------------------ pages

    @Test
    void unePageSePublieSeLitPuisSeRetireEnBrouillon() throws Exception {
        String slug = nouveauSlug();
        JsonNode p = creerPage(slug, "<p>Livraison à Dakar</p>", true);
        assertThat(p.get("etat").asString()).isEqualTo("PUBLIEE");
        JsonNode publique = corps(mockMvc.perform(get("/api/pages/" + slug)).andExpect(status().isOk()));
        assertThat(publique.get("contenu").asString()).isEqualTo("<p>Livraison à Dakar</p>");

        JsonNode brouillon = corps(appel(put(PAGES + "/" + p.get("id").asLong()),
                page(slug, "Page " + slug, "<p>Livraison à Dakar</p>", false, false, p.get("version").asLong()), "ADMIN")
                .andExpect(status().isOk()));
        assertThat(brouillon.get("etat").asString()).isEqualTo("BROUILLON");
        mockMvc.perform(get("/api/pages/" + slug)).andExpect(status().isNotFound());
        assertThat(compter("action = 'PAGE_MODIFIEE' and entite_id = '" + p.get("id").asLong() + "'")).isEqualTo(1);
    }

    @Test
    void lAdresseEstUniqueValideEtLesRubriquesDuSiteSontReservees() throws Exception {
        String slug = nouveauSlug();
        creerPage(slug, "<p>Une</p>", true);
        appel(post(PAGES), page(slug, "Doublon", "<p>Deux</p>", true, false, null), "ADMIN")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SLUG_DEJA_UTILISE"));
        appel(post(PAGES), page("panier", "Panier", "<p>x</p>", true, false, null), "ADMIN")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("SLUG_RESERVE"));
        appel(post(PAGES), page("Pas Valide", "x", "<p>x</p>", true, false, null), "ADMIN").andExpect(status().isBadRequest());
    }

    @Test
    void unChangementDAdresseGardeLAncienneEnRedirection301() throws Exception {
        String ancien = nouveauSlug();
        String nouveau = nouveauSlug();
        JsonNode p = creerPage(ancien, "<p>Contenu</p>", true);
        appel(put(PAGES + "/" + p.get("id").asLong()), page(nouveau, "Page", "<p>Contenu</p>", true, false, p.get("version").asLong()), "ADMIN")
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/pages/" + ancien)).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/redirections").param("chemin", "/" + ancien)).andExpect(status().isOk())
                .andExpect(jsonPath("$.statut").value(301)).andExpect(jsonPath("$.destination").value("/" + nouveau));
        mockMvc.perform(get("/api/pages/" + nouveau)).andExpect(status().isOk());

        // Une adresse qui redirige déjà ne peut pas être reprise par une autre page
        appel(post(PAGES), page(ancien, "Voleuse", "<p>x</p>", true, false, null), "ADMIN")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SLUG_DEJA_UTILISE"));
    }

    @Test
    void unBrouillonNeRedirigePasEtUneAdresseInconnueRepond404() throws Exception {
        String ancien = nouveauSlug();
        JsonNode p = creerPage(ancien, "<p>Contenu</p>", true);
        appel(put(PAGES + "/" + p.get("id").asLong()), page(nouveauSlug(), "Page", "<p>Contenu</p>", false, false, p.get("version").asLong()), "ADMIN")
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/redirections").param("chemin", "/" + ancien)).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/redirections").param("chemin", "/t6f-inconnue")).andExpect(status().isNotFound());
    }

    @Test
    void lesModelesLegauxPartentEnBrouillonMarquesAFaireRelireParUnJuriste() throws Exception {
        JsonNode modeles = corps(appel(get(PAGES + "/modeles"), null, "ADMIN").andExpect(status().isOk()));
        assertThat(modeles.findValuesAsString("slug")).containsExactlyInAnyOrder("cgv", "mentions-legales", "confidentialite",
                "livraison", "retours-garantie");

        JsonNode cgv = corps(appel(post(PAGES + "/modeles/cgv"), null, "ADMIN").andExpect(status().isCreated()));
        assertThat(cgv.get("etat").asString()).isEqualTo("BROUILLON");
        assertThat(cgv.get("aRelire").asBoolean()).isTrue();
        assertThat(cgv.get("contenu").asString()).contains("À FAIRE RELIRE PAR UN JURISTE").contains("[À COMPLÉTER");
        mockMvc.perform(get("/api/pages/cgv")).andExpect(status().isNotFound());

        appel(post(PAGES + "/modeles/cgv"), null, "ADMIN").andExpect(status().isConflict());
        appel(post(PAGES + "/modeles/inconnu"), null, "ADMIN").andExpect(status().isNotFound());
        JsonNode apres = corps(appel(get(PAGES + "/modeles"), null, "ADMIN").andExpect(status().isOk()));
        assertThat(apres.findParents("existe").stream().filter(n -> n.get("slug").asString().equals("cgv"))
                .allMatch(n -> n.get("existe").asBoolean())).isTrue();
        assertThat(compter("action = 'PAGE_CREEE_DEPUIS_MODELE'")).isPositive();
    }

    @Test
    void publierUnModeleNonRelueDemandeConfirmationPuisLaPageEstVisible() throws Exception {
        JsonNode cgv = corps(appel(post(PAGES + "/modeles/mentions-legales"), null, "ADMIN").andExpect(status().isCreated()));
        long id = cgv.get("id").asLong();
        String corps = page("mentions-legales", "Mentions légales", cgv.get("contenu").asString(), true, true, cgv.get("version").asLong());

        appel(put(PAGES + "/" + id), corps, "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AVERTISSEMENT"))
                .andExpect(jsonPath("$.avertissements.length()").value(2))
                .andExpect(jsonPath("$.avertissements[0]").value(org.hamcrest.Matchers.containsString("juriste")));
        mockMvc.perform(get("/api/pages/mentions-legales")).andExpect(status().isNotFound());

        appel(put(PAGES + "/" + id + "?confirmer=true"), corps, "ADMIN").andExpect(status().isOk());
        mockMvc.perform(get("/api/pages/mentions-legales")).andExpect(status().isOk());
    }

    @Test
    void uneFoisRelueEtCompleteeLaPageSePublieSansAvertissement() throws Exception {
        JsonNode p = corps(appel(post(PAGES + "/modeles/livraison"), null, "ADMIN").andExpect(status().isCreated()));
        String relu = "<p>Livraison à Dakar sous 24 h.</p>";
        appel(put(PAGES + "/" + p.get("id").asLong()),
                page("livraison", "Livraison", relu, true, false, p.get("version").asLong()), "ADMIN").andExpect(status().isOk());
        // Un brouillon, lui, s'enregistre sans confirmation même avec les marqueurs
        JsonNode brouillon = corps(appel(post(PAGES + "/modeles/cgv"), null, "ADMIN").andExpect(status().isCreated()));
        appel(put(PAGES + "/" + brouillon.get("id").asLong()),
                page("cgv", "CGV", brouillon.get("contenu").asString(), false, true, brouillon.get("version").asLong()), "ADMIN")
                .andExpect(status().isOk());
    }

    @Test
    void deuxAdministrateursNeSEcrasentPasSurUnePage() throws Exception {
        String slug = nouveauSlug();
        JsonNode p = creerPage(slug, "<p>v1</p>", true);
        long id = p.get("id").asLong();
        long version = p.get("version").asLong();
        appel(put(PAGES + "/" + id), page(slug, "Page", "<p>v2</p>", true, false, version), "ADMIN").andExpect(status().isOk());
        appel(put(PAGES + "/" + id), page(slug, "Page", "<p>v3</p>", true, false, version), "ADMIN")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("MODIFICATION_CONCURRENTE"));
        appel(put(PAGES + "/" + id), page(slug, "Page", "<p>v3</p>", true, false, null), "ADMIN").andExpect(status().isConflict());
    }

    @Test
    void supprimerUnePageEffaceSesAnciennesAdresses() throws Exception {
        String ancien = nouveauSlug();
        JsonNode p = creerPage(ancien, "<p>x</p>", true);
        appel(put(PAGES + "/" + p.get("id").asLong()), page(nouveauSlug(), "Page", "<p>x</p>", true, false, p.get("version").asLong()), "ADMIN")
                .andExpect(status().isOk());
        appel(delete(PAGES + "/" + p.get("id").asLong()), null, "ADMIN").andExpect(status().isNoContent());
        assertThat(jdbc.sql("select count(*) from historique_slug where ancien_slug = :s").param("s", ancien).query(Long.class).single()).isZero();
        assertThat(compter("action = 'PAGE_SUPPRIMEE' and entite_id = '" + p.get("id").asLong() + "'")).isEqualTo(1);
    }

    // ------------------------------------------------------------------------------------------ articles

    @Test
    void unArticleSePublieAvecSaDatePuisSeDepublieSansLaPerdre() throws Exception {
        String slug = nouveauSlug();
        JsonNode brouillon = creerArticle(slug, false);
        assertThat(brouillon.get("etat").asString()).isEqualTo("BROUILLON");
        mockMvc.perform(get("/api/articles/" + slug)).andExpect(status().isNotFound());

        JsonNode publie = corps(appel(put(ARTICLES + "/" + brouillon.get("id").asLong()),
                article(slug, "Article", "<p>Contenu</p>", true, brouillon.get("version").asLong()), "ADMIN").andExpect(status().isOk()));
        assertThat(publie.get("datePublication").isNull()).isFalse();
        String date = publie.get("datePublication").asString();
        mockMvc.perform(get("/api/articles/" + slug)).andExpect(status().isOk()).andExpect(jsonPath("$.nomAuteur").value("La rédaction"));

        horloge.avancer(Duration.ofDays(2));
        JsonNode depublie = corps(appel(put(ARTICLES + "/" + brouillon.get("id").asLong()),
                article(slug, "Article", "<p>Contenu</p>", false, publie.get("version").asLong()), "ADMIN").andExpect(status().isOk()));
        JsonNode republie = corps(appel(put(ARTICLES + "/" + brouillon.get("id").asLong()),
                article(slug, "Article", "<p>Contenu</p>", true, depublie.get("version").asLong()), "ADMIN").andExpect(status().isOk()));
        assertThat(republie.get("datePublication").asString()).isEqualTo(date);
    }

    @Test
    void unArticlePublieDoitAvoirUnContenu() throws Exception {
        appel(post(ARTICLES), article(nouveauSlug(), "Vide", null, true, null), "ADMIN")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("CONTENU_REQUIS"));
        appel(post(ARTICLES), article(nouveauSlug(), "Brouillon vide", null, false, null), "ADMIN").andExpect(status().isCreated());
    }

    @Test
    void unChangementDAdresseDUnArticleRedirigeEn301VersLeBlog() throws Exception {
        String ancien = nouveauSlug();
        String nouveau = nouveauSlug();
        JsonNode a = creerArticle(ancien, true);
        appel(put(ARTICLES + "/" + a.get("id").asLong()), article(nouveau, "Article", "<p>Contenu</p>", true, a.get("version").asLong()), "ADMIN")
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/redirections").param("chemin", "/blog/" + ancien)).andExpect(status().isOk())
                .andExpect(jsonPath("$.statut").value(301)).andExpect(jsonPath("$.destination").value("/blog/" + nouveau));
        mockMvc.perform(get("/api/articles/" + nouveau)).andExpect(status().isOk());
    }

    @Test
    void lesProduitsEtLaCategorieLiesAlimententLeMaillageInterneEtLesRetiresSontMasques() throws Exception {
        Categorie categorie = categorie("Guides", null, 0, true);
        Marque marque = marque("MarqueGuide");
        Produit visible = produit("Portable visible", marque, categorie, true);
        Produit masque = produit("Portable masqué", marque, categorie, false);
        String slug = nouveauSlug();
        JsonNode a = corps(appel(post(ARTICLES), article(slug, "Guide", "<p>Guide</p>", true, null,
                "\"categorieId\":" + categorie.getId(), "\"produitIds\":[" + visible.getId() + "," + masque.getId() + "]"), "ADMIN")
                .andExpect(status().isCreated()));
        assertThat(a.get("produits")).hasSize(2);
        assertThat(a.get("categorieNom").asString()).isEqualTo("Guides");

        JsonNode publique = corps(mockMvc.perform(get("/api/articles/" + slug)).andExpect(status().isOk()));
        assertThat(publique.get("produits")).hasSize(1);
        assertThat(publique.get("produits").get(0).get("slug").asString()).isEqualTo(visible.getSlug());
        assertThat(publique.get("categorie").get("slug").asString()).isEqualTo(categorie.getSlug());

        appel(post(ARTICLES), article(nouveauSlug(), "Inconnu", "<p>x</p>", false, null, "\"produitIds\":[999999999]"), "ADMIN")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("PRODUIT_INCONNU"));
        appel(post(ARTICLES), article(nouveauSlug(), "Cat", "<p>x</p>", false, null, "\"categorieId\":999999999"), "ADMIN")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("CATEGORIE_INCONNUE"));
    }

    @Test
    void remplacerLaCouvertureLibereLAncienFichierEtSupprimerLArticleLibereLeDernier() throws Exception {
        String slug = nouveauSlug();
        JsonNode a = corps(appel(post(ARTICLES), article(slug, "Couverture", "<p>x</p>", false, null,
                "\"imageCouverture\":\"https://res.cloudinary.test/c1.jpg\"", "\"imageCouvertureIdPublic\":\"dev/electromenager/articles/couv-1\""), "ADMIN")
                .andExpect(status().isCreated()));
        long id = a.get("id").asLong();
        JsonNode b = corps(appel(put(ARTICLES + "/" + id), article(slug, "Couverture", "<p>x</p>", false, a.get("version").asLong(),
                "\"imageCouverture\":\"https://res.cloudinary.test/c2.jpg\"", "\"imageCouvertureIdPublic\":\"dev/electromenager/articles/couv-2\""), "ADMIN")
                .andExpect(status().isOk()));
        attendre(() -> stockage.suppressions().contains("dev/electromenager/articles/couv-1"));
        assertThat(stockage.suppressions()).doesNotContain("dev/electromenager/articles/couv-2");
        appel(delete(ARTICLES + "/" + id), null, "ADMIN").andExpect(status().isNoContent());
        attendre(() -> stockage.suppressions().contains("dev/electromenager/articles/couv-2"));
        assertThat(b.get("imageCouvertureIdPublic").asString()).isEqualTo("dev/electromenager/articles/couv-2");
    }

    @Test
    void deuxAdministrateursNeSEcrasentPasSurUnArticle() throws Exception {
        String slug = nouveauSlug();
        JsonNode a = creerArticle(slug, false);
        long id = a.get("id").asLong();
        long version = a.get("version").asLong();
        appel(put(ARTICLES + "/" + id), article(slug, "v2", "<p>x</p>", false, version), "ADMIN").andExpect(status().isOk());
        appel(put(ARTICLES + "/" + id), article(slug, "v3", "<p>x</p>", false, version), "ADMIN")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("MODIFICATION_CONCURRENTE"));
        assertThat(compter("action = 'ARTICLE_MODIFIE' and entite_id = '" + id + "'")).isEqualTo(1);
    }

    // ------------------------------------------------------------------------------------------ rôles

    @Test
    void pagesEtArticlesSontReservesALAdministration() throws Exception {
        for (String route : new String[] {PAGES, ARTICLES, PAGES + "/modeles"}) {
            appel(get(route), null, "SERVICE_CLIENT").andExpect(status().isForbidden());
            appel(get(route), null, "GESTIONNAIRE_STOCK").andExpect(status().isForbidden());
            appel(get(route), null, "SUPER_ADMIN").andExpect(status().isOk());
            mockMvc.perform(get(route)).andExpect(status().isUnauthorized());
        }
        appel(post("/api/admin/contenu/apercu"), "{\"html\":\"<p>x</p>\"}", "SERVICE_CLIENT").andExpect(status().isForbidden());
    }

    private static void attendre(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long limite = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!condition.getAsBoolean() && System.nanoTime() < limite) {
            Thread.sleep(50);
        }
        assertThat(condition.getAsBoolean()).as("condition remplie dans les 5 s").isTrue();
    }
}
