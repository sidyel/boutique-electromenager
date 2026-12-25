package sn.boutique.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.ResultActions;
import sn.boutique.catalogue.modele.Categorie;
import sn.boutique.catalogue.modele.DefinitionCaracteristique;
import sn.boutique.catalogue.modele.Marque;
import sn.boutique.catalogue.modele.MediaProduit;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.catalogue.modele.TypeCaracteristique;
import sn.boutique.catalogue.modele.TypeMedia;
import sn.boutique.support.FauxStockageMedia;
import sn.boutique.support.JwtEquipe;
import sn.boutique.support.NumerosCommandeDeTest;
import tools.jackson.databind.JsonNode;

/**
 * Produits dans le back-office (6c) : brouillon, publication, rôles, verrou optimiste, slug, caractéristiques typées,
 * nettoyage du HTML, SKU figé, duplication, suppression, retrait, liste et journal.
 */
class AdminProduitTest extends CatalogueTestBase {

    @Autowired
    JdbcClient jdbc;
    @Autowired
    FauxStockageMedia stockage;

    private Categorie racine;
    private Categorie splits;
    private Categorie autre;
    private Marque marque;
    private DefinitionCaracteristique volume;
    private DefinitionCaracteristique systeme;
    private DefinitionCaracteristique couleur;
    private DefinitionCaracteristique evierTactile;
    private DefinitionCaracteristique socket;

    @BeforeEach
    void preparer() {
        racine = categorie("Électroménager admin", null, 0, true);
        splits = categorie("Splits admin", racine, 0, true);
        autre = categorie("Accessoires pro admin", null, 1, true);
        marque = marque("Haier admin");
        volume = definition(splits, "volume_l", "Volume utile", TypeCaracteristique.NOMBRE, "Mémoire", 1, "L", true);
        systeme = enTransaction(em -> {
            DefinitionCaracteristique d = new DefinitionCaracteristique(em.getReference(Categorie.class, racine.getId()),
                    "systeme", "Système", TypeCaracteristique.LISTE, "Logiciel");
            d.setOptions(List.of("Windows 11", "FreeDOS"));
            em.persist(d);
            return d;
        });
        couleur = definition(racine, "couleur", "Couleur", TypeCaracteristique.TEXTE, "Général", 2, null, false);
        evierTactile = definition(splits, "tactile", "Commande tactile", TypeCaracteristique.BOOLEEN, "Évier", 3, null, false);
        socket = definition(autre, "socket", "Socket", TypeCaracteristique.TEXTE, "Général", 1, null, false);
    }

    // ------------------------------------------------------------------------------------------ aides

    private ResultActions appel(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder requete,
                                Object corps, String role) throws Exception {
        requete.with(JwtEquipe.pour(jdbc, role));
        if (corps != null) {
            requete.contentType(MediaType.APPLICATION_JSON)
                    .content(corps instanceof String texte ? texte : jsonMapper.writeValueAsString(corps));
        }
        return mockMvc.perform(requete);
    }

    private ResultActions appelReauthentifie(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder requete,
                                             String role) throws Exception {
        return mockMvc.perform(requete.with(JwtEquipe.avecReauthentification(jdbc, role)));
    }

    private Map<String, Object> requete(String nom, Categorie categorie) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("nom", nom);
        m.put("marqueId", marque.getId());
        m.put("categorieId", categorie.getId());
        m.put("etat", "NEUF");
        m.put("classeLivraison", "VOLUMINEUX");
        m.put("garantieMois", 12);
        return m;
    }

    private JsonNode creer(Map<String, Object> corps) throws Exception {
        return corps(appel(post("/api/admin/produits"), corps, "ADMIN").andExpect(status().isCreated()));
    }

    private Map<String, Object> pourModifier(JsonNode produit) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("nom", produit.get("nom").asString());
        m.put("slug", produit.get("slug").asString());
        m.put("marqueId", produit.get("marqueId").asLong());
        m.put("categorieId", produit.get("categorieId").asLong());
        m.put("etat", produit.get("etat").asString());
        m.put("garantieMois", produit.get("garantieMois").asInt());
        m.put("version", produit.get("version").asLong());
        return m;
    }

    /** Produit publié par le jeu de données (une variante active, une image principale avec texte alternatif). */
    private Produit produitPublie(String sku) {
        return produit("Frostline admin", marque, splits, p -> {
            p.ajouterVariante(sku, "8 L", 389_000, 5);
            p.ajouterVariante(sku + "-16", "16 L", 449_000, 2);
            p.ajouterMedia(TypeMedia.IMAGE, "https://exemple.sn/v.jpg", "Frostline admin");
        });
    }

    /** SKU de la variante n° {@code rang} (par identifiant) : le produit du jeu de données est détaché de toute session. */
    private String sku(Produit produit, int rang) {
        return jdbc.sql("select sku from variante_produit where produit_id = :p order by id offset :r limit 1")
                .param("p", produit.getId()).param("r", rang).query(String.class).single();
    }

    private long idVariante(String sku) {
        return jdbc.sql("select id from variante_produit where sku = :s").param("s", sku).query(Long.class).single();
    }

    private long ligneDeCommande(long varianteId) {
        String numero = NumerosCommandeDeTest.suivant();
        jdbc.sql("""
                insert into commande (numero, email_client, telephone_client, nom_client,
                    livraison_nom_complet, livraison_telephone, livraison_ville, livraison_quartier,
                    livraison_adresse_ligne, livraison_point_de_repere, mode_livraison, sous_total, frais_livraison,
                    remise, total, mode_paiement, statut, empreinte_jeton_suivi)
                values (:numero, 'a@exemple.sn', '+221771234567', 'Awa Diop', 'Awa Diop', '+221771234567', 'Dakar',
                    'Plateau', 'Rue 10', 'Près du marché', 'RETRAIT_MAGASIN', 10000, 0, 0, 10000, 'A_LA_LIVRAISON',
                    'LIVREE', :empreinte)""")
                .param("numero", numero).param("empreinte", NumerosCommandeDeTest.empreinte(numero)).update();
        long commandeId = jdbc.sql("select id from commande where numero = :n").param("n", numero).query(Long.class).single();
        jdbc.sql("insert into ligne_commande (commande_id, variante_id, nom_produit, sku, libelle_variante, prix_unitaire,"
                        + " quantite, total_ligne) values (:c, :v, 'Frostline', 'SKU-' || :c, '8 L', 10000, 1, 10000)")
                .param("c", commandeId).param("v", varianteId).update();
        return commandeId;
    }

    // ------------------------------------------------------------------------------------------ création et publication

    @Test
    void unProduitCreeNaitEnBrouillonSansSlugSaisiEtResteInvisibleDuPublic() throws Exception {
        String nom = "Évier Premium " + unique("x");
        JsonNode cree = creer(requete(nom, splits));
        assertThat(cree.get("actif").asBoolean()).isFalse();
        assertThat(cree.get("version").asLong()).isZero();
        assertThat(cree.get("slug").asString()).startsWith("evier-premium-");

        lire("/api/produits/" + cree.get("slug").asString()).andExpect(status().isNotFound());
        appel(get("/api/admin/produits/{id}", cree.get("id").asLong()), null, "GESTIONNAIRE_STOCK")
                .andExpect(status().isOk()).andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.manques[0]").value(containsString("variante")));
    }

    @Test
    void laPublicationExigeUneVarianteActiveEtUneImagePrincipaleAvecTexteAlternatif() throws Exception {
        JsonNode cree = creer(requete("Fer " + unique("s"), splits));
        long id = cree.get("id").asLong();
        String slug = cree.get("slug").asString();

        appel(post("/api/admin/produits/{id}/publier", id), null, "ADMIN").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PUBLICATION_INCOMPLETE"))
                .andExpect(jsonPath("$.detail").value(containsString("variante")))
                .andExpect(jsonPath("$.detail").value(containsString("image principale")));

        appel(post("/api/admin/produits/{id}/variantes", id),
                Map.of("sku", unique("FER"), "libelle", "Noire", "prix", 15_000, "actif", true), "ADMIN")
                .andExpect(status().isCreated());
        appel(post("/api/admin/produits/{id}/publier", id), null, "ADMIN").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail").value(containsString("image principale")));

        enTransaction(em -> em.find(Produit.class, id).ajouterMedia(TypeMedia.IMAGE, "https://exemple.sn/s.jpg", "Fer"));
        appel(post("/api/admin/produits/{id}/publier", id), null, "GESTIONNAIRE_STOCK").andExpect(status().isOk())
                .andExpect(jsonPath("$.actif").value(true));
        lire("/api/produits/" + slug).andExpect(status().isOk());

        appel(post("/api/admin/produits/{id}/masquer", id), null, "GESTIONNAIRE_STOCK").andExpect(status().isOk())
                .andExpect(jsonPath("$.actif").value(false));
        lire("/api/produits/" + slug).andExpect(status().isNotFound());
    }

    @Test
    void uneImagePrincipaleSansTexteAlternatifBloqueLaPublication() throws Exception {
        Produit produit = produit("Mixeur sans alt", marque, splits, p -> {
            p.ajouterVariante(unique("CLAV"), "AZERTY", 20_000, 5);
            p.ajouterMedia(TypeMedia.IMAGE, "https://exemple.sn/c.jpg", " ");
            p.setActif(false);
        });
        appel(post("/api/admin/produits/{id}/publier", produit.getId()), null, "ADMIN")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail").value(containsString("texte alternatif")));
    }

    // ------------------------------------------------------------------------------------------ rôles

    @Test
    void laGestionDuStockCorrigeLaFicheMaisNiLePrixNiLeSkuDeCreationNiLeRetraitNiLaSuppression() throws Exception {
        Produit produit = produitPublie(unique("ROLE"));
        long variante = idVariante(sku(produit, 0));
        JsonNode fiche = corps(appel(get("/api/admin/produits/{id}", produit.getId()), null, "GESTIONNAIRE_STOCK")
                .andExpect(status().isOk()));
        Map<String, Object> corps = pourModifier(fiche);
        corps.put("descriptionCourte", "Corrigée par la gestion du stock");
        appel(put("/api/admin/produits/{id}", produit.getId()), corps, "GESTIONNAIRE_STOCK").andExpect(status().isOk())
                .andExpect(jsonPath("$.descriptionCourte").value("Corrigée par la gestion du stock"));

        String url = "/api/admin/produits/{id}/variantes/{v}";
        appel(patch(url, produit.getId(), variante), Map.of("libelle", "8 L (corrigé)"), "GESTIONNAIRE_STOCK")
                .andExpect(status().isOk());
        appel(patch(url, produit.getId(), variante), Map.of("prix", 1), "GESTIONNAIRE_STOCK").andExpect(status().isForbidden());
        appel(patch(url, produit.getId(), variante), Map.of("prixBarre", 999_999), "GESTIONNAIRE_STOCK")
                .andExpect(status().isForbidden());
        appel(patch(url, produit.getId(), variante), Map.of("actif", false), "GESTIONNAIRE_STOCK")
                .andExpect(status().isForbidden());
        appel(post("/api/admin/produits/{id}/variantes", produit.getId()),
                Map.of("sku", unique("X"), "libelle", "Y", "prix", 10), "GESTIONNAIRE_STOCK").andExpect(status().isForbidden());
        appel(post("/api/admin/produits/{id}/retirer", produit.getId()), "{}", "GESTIONNAIRE_STOCK")
                .andExpect(status().isForbidden());
        appel(delete("/api/admin/produits/{id}", produit.getId()), null, "GESTIONNAIRE_STOCK")
                .andExpect(status().isForbidden());
        assertThat(jdbc.sql("select prix from variante_produit where id = :v").param("v", variante).query(Long.class).single())
                .isEqualTo(389_000);

        appel(get("/api/admin/produits"), null, "SERVICE_CLIENT").andExpect(status().isForbidden());
        appel(get("/api/admin/produits"), null, "CLIENT").andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/produits")).andExpect(status().isUnauthorized());
    }

    @Test
    void lesAdministrateursChangentLePrixParLaNouvelleRouteEtLeProduitEstRelu() throws Exception {
        Produit produit = produitPublie(unique("PRIX"));
        long id8 = idVariante(sku(produit, 0));
        appel(patch("/api/admin/produits/{id}/variantes/{v}", produit.getId(), id8), Map.of("prix", 459_000), "ADMIN")
                .andExpect(status().isOk()).andExpect(jsonPath("$.prixMinimum").value(449_000));
        appel(get("/api/admin/produits/{id}", produit.getId()), null, "ADMIN").andExpect(jsonPath("$.prixMinimum").value(449_000));
        lire("/api/produits/" + produit.getSlug()).andExpect(jsonPath("$.variantes[0].prix").value(449_000));
    }

    @Test
    void leStockNeSeModifiePasDansLeFormulaireDeVariante() throws Exception {
        Produit produit = produitPublie(unique("STK"));
        long id8 = idVariante(sku(produit, 0));
        appel(patch("/api/admin/produits/{id}/variantes/{v}", produit.getId(), id8), Map.of("stock", 500), "ADMIN")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("STOCK_NON_MODIFIABLE"));
        appel(patch("/api/admin/produits/{id}/variantes/{v}", produit.getId(), id8), Map.of("inconnu", 1), "ADMIN")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("CHAMP_INCONNU"));
        assertThat(jdbc.sql("select stock from variante_produit where id = :v").param("v", id8).query(Integer.class).single())
                .isEqualTo(5);
    }

    // ------------------------------------------------------------------------------------------ verrou optimiste

    @Test
    void laPrestationDInstallationSeChoisitSurLaFicheEtLObligationExigeUnePrestationDeLaBonneCategorie() throws Exception {
        long prestation = jdbc.sql("""
                insert into prestation (code, nom, prix) values (:c, 'Installation split test', 45000) returning id
                """).param("c", unique("PRESTA").toUpperCase()).query(Long.class).single();
        long autreCategorie = jdbc.sql("""
                insert into prestation (code, nom, prix, actif) values (:c, 'Désactivée', 1000, false) returning id
                """).param("c", unique("OFF").toUpperCase()).query(Long.class).single();
        long horsCategorie = jdbc.sql("insert into prestation (code, nom, prix) values (:c, 'Cassette', 1000) returning id")
                .param("c", unique("CAS").toUpperCase()).query(Long.class).single();
        jdbc.sql("insert into prestation_categorie (prestation_id, categorie_id) values (:p, :c)")
                .param("p", horsCategorie).param("c", autre.getId()).update();
        JsonNode cree = creer(requete("Installable " + unique("i"), splits));
        long id = cree.get("id").asLong();

        Map<String, Object> corps = pourModifier(cree);
        corps.put("installationObligatoire", true);
        appel(put("/api/admin/produits/{id}", id), corps, "ADMIN").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INSTALLATION_OBLIGATOIRE_SANS_PRESTATION"));
        corps.put("prestationId", autreCategorie);
        appel(put("/api/admin/produits/{id}", id), corps, "ADMIN").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PRESTATION_INACTIVE"));
        corps.put("prestationId", horsCategorie);
        appel(put("/api/admin/produits/{id}", id), corps, "ADMIN").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PRESTATION_HORS_CATEGORIE"));

        corps.put("prestationId", prestation);
        JsonNode modifie = corps(appel(put("/api/admin/produits/{id}", id), corps, "ADMIN").andExpect(status().isOk()));
        assertThat(modifie.get("prestationId").asLong()).isEqualTo(prestation);
        assertThat(modifie.get("installationObligatoire").asBoolean()).isTrue();
    }

    // ------------------------------------------------------------------------------------------ installation par variante

    private long prestationTest(String nom, long prix, boolean actif) {
        return jdbc.sql("insert into prestation (code, nom, prix, actif) values (:c, :n, :p, :a) returning id")
                .param("c", unique("PRESTA").toUpperCase()).param("n", nom).param("p", prix).param("a", actif)
                .query(Long.class).single();
    }

    private JsonNode varianteDetail(long produit, String sku) throws Exception {
        JsonNode detail = corps(appel(get("/api/admin/produits/{id}", produit), null, "ADMIN").andExpect(status().isOk()));
        for (JsonNode v : detail.get("variantes")) {
            if (v.get("sku").asString().equals(sku)) {
                return v;
            }
        }
        throw new AssertionError("variante " + sku + " absente");
    }

    private String journalInstallation(long variante) {
        return jdbc.sql("select avant::text || ' => ' || apres::text from journal_administration "
                        + "where action = 'VARIANTE_INSTALLATION_MODIFIEE' and entite_id = :e order by id desc limit 1")
                .param("e", String.valueOf(variante)).query(String.class).single();
    }

    @Test
    void lInstallationDUneVarianteSeChoisitParLAdministrationEtSeJournaliseAvecLAncienneEtLaNouvelleValeur() throws Exception {
        long duProduit = prestationTest("Installation jusqu'à 1,5 CV", 45_000, true);
        long grande = prestationTest("Installation 2 à 2,5 CV", 60_000, true);
        long inactive = prestationTest("Ancienne installation", 40_000, false);
        long horsCategorie = prestationTest("Cassette", 90_000, true);
        jdbc.sql("insert into prestation_categorie (prestation_id, categorie_id) values (:p, :c)")
                .param("p", horsCategorie).param("c", autre.getId()).update();
        Map<String, Object> requete = requete("Split puissances " + unique("i"), splits);
        requete.put("prestationId", duProduit);
        long id = creer(requete).get("id").asLong();
        String sku15 = unique("SPL15").toUpperCase();
        String sku25 = unique("SPL25").toUpperCase();
        appel(post("/api/admin/produits/{id}/variantes", id), """
                {"sku":"%s","libelle":"1,5 CV","prix":300000}""".formatted(sku15), "ADMIN").andExpect(status().isCreated());
        // Création avec sa propre installation
        appel(post("/api/admin/produits/{id}/variantes", id), """
                {"sku":"%s","libelle":"2,5 CV","prix":450000,"installation":{"mode":"PRESTATION","prestationId":%d}}"""
                .formatted(sku25, grande), "ADMIN").andExpect(status().isCreated());

        JsonNode v15 = varianteDetail(id, sku15);
        assertThat(v15.get("installation").get("mode").asString()).isEqualTo("PRODUIT");
        assertThat(v15.get("installation").get("active").asBoolean()).isTrue();
        JsonNode v25 = varianteDetail(id, sku25);
        assertThat(v25.get("installation").get("mode").asString()).isEqualTo("PRESTATION");
        assertThat(v25.get("installation").get("prestationId").asLong()).isEqualTo(grande);
        long id25 = v25.get("id").asLong();
        String code = jdbc.sql("select code from prestation where id = :i").param("i", grande).query(String.class).single();
        assertThat(journalInstallation(id25)).contains("\"PRODUIT\"").contains("\"" + code + "\"");

        String route = "/api/admin/produits/{id}/variantes/{v}";
        // La gestion du stock ne change pas ce que paie le client ; renvoyer le même réglage reste permis
        appel(patch(route, id, id25), "{\"installation\":{\"mode\":\"AUCUNE\"}}", "GESTIONNAIRE_STOCK")
                .andExpect(status().isForbidden());
        appel(patch(route, id, id25), "{\"installation\":{\"mode\":\"PRESTATION\",\"prestationId\":%d},\"seuilAlerte\":3}"
                .formatted(grande), "GESTIONNAIRE_STOCK").andExpect(status().isOk());

        appel(patch(route, id, id25), "{\"installation\":{\"mode\":\"PRESTATION\",\"prestationId\":%d}}".formatted(inactive),
                "ADMIN").andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("PRESTATION_INACTIVE"));
        appel(patch(route, id, id25), "{\"installation\":{\"mode\":\"PRESTATION\",\"prestationId\":%d}}".formatted(horsCategorie),
                "ADMIN").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PRESTATION_HORS_CATEGORIE"));
        appel(patch(route, id, id25), "{\"installation\":{\"mode\":\"AUTRE\"}}", "ADMIN")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("INSTALLATION_INVALIDE"));

        appel(patch(route, id, id25), "{\"installation\":{\"mode\":\"AUCUNE\"}}", "SUPER_ADMIN").andExpect(status().isOk());
        assertThat(varianteDetail(id, sku25).get("installation").get("mode").asString()).isEqualTo("AUCUNE");
        assertThat(varianteDetail(id, sku25).get("installation").get("active").asBoolean()).isFalse();
        assertThat(journalInstallation(id25)).contains("\"" + code + "\"").endsWith("\"installation\": \"AUCUNE\"}");
        appel(patch(route, id, id25), "{\"installation\":{\"mode\":\"PRODUIT\"}}", "ADMIN").andExpect(status().isOk());
        assertThat(jdbc.sql("select prestation_id is null and not sans_installation from variante_produit where id = :i")
                .param("i", id25).query(Boolean.class).single()).isTrue();
    }

    @Test
    void uneInstallationObligatoireExigeUneInstallationActivePourChaqueVariante() throws Exception {
        long prestation = prestationTest("Installation armoire", 150_000, true);
        Map<String, Object> requete = requete("Armoire obligatoire " + unique("i"), splits);
        requete.put("prestationId", prestation);
        JsonNode cree = creer(requete);
        long id = cree.get("id").asLong();
        String sku = unique("ARM").toUpperCase();
        appel(post("/api/admin/produits/{id}/variantes", id), """
                {"sku":"%s","libelle":"5 CV","prix":900000,"installation":{"mode":"AUCUNE"}}""".formatted(sku), "ADMIN")
                .andExpect(status().isCreated());
        long variante = varianteDetail(id, sku).get("id").asLong();

        // Obligation refusée tant qu'une variante n'a aucune installation
        Map<String, Object> corps = pourModifier(corps(appel(get("/api/admin/produits/{id}", id), null, "ADMIN")
                .andExpect(status().isOk())));
        corps.put("installationObligatoire", true);
        corps.put("prestationId", prestation);
        appel(put("/api/admin/produits/{id}", id), corps, "ADMIN").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INSTALLATION_OBLIGATOIRE_SANS_PRESTATION"))
                .andExpect(jsonPath("$.detail").value(containsString("5 CV")));

        appel(patch("/api/admin/produits/{id}/variantes/{v}", id, variante), "{\"installation\":{\"mode\":\"PRODUIT\"}}",
                "ADMIN").andExpect(status().isOk());
        corps = pourModifier(corps(appel(get("/api/admin/produits/{id}", id), null, "ADMIN").andExpect(status().isOk())));
        corps.put("installationObligatoire", true);
        corps.put("prestationId", prestation);
        appel(put("/api/admin/produits/{id}", id), corps, "ADMIN").andExpect(status().isOk());

        // Une fois obligatoire : « sans installation » est refusé pour la variante
        appel(patch("/api/admin/produits/{id}/variantes/{v}", id, variante), "{\"installation\":{\"mode\":\"AUCUNE\"}}",
                "ADMIN").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INSTALLATION_OBLIGATOIRE_SANS_PRESTATION"));
    }

    @Test
    void uneModificationPerimeeEstRefuseeAvecUn409EtRienNEstEcrase() throws Exception {
        JsonNode cree = creer(requete("Verrou " + unique("v"), splits));
        long id = cree.get("id").asLong();
        Map<String, Object> premier = pourModifier(cree);
        premier.put("descriptionCourte", "Première correction");
        JsonNode apres = corps(appel(put("/api/admin/produits/{id}", id), premier, "ADMIN").andExpect(status().isOk()));
        assertThat(apres.get("version").asLong()).isGreaterThan(cree.get("version").asLong());

        Map<String, Object> perime = pourModifier(cree); // l'ancienne version, ouverte avant la première correction
        perime.put("descriptionCourte", "Correction de quelqu'un d'autre");
        appel(put("/api/admin/produits/{id}", id), perime, "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MODIFICATION_CONCURRENTE"))
                .andExpect(jsonPath("$.detail").value(containsString("Rechargez")));
        appel(get("/api/admin/produits/{id}", id), null, "ADMIN")
                .andExpect(jsonPath("$.descriptionCourte").value("Première correction"));

        perime.remove("version");
        appel(put("/api/admin/produits/{id}", id), perime, "ADMIN").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VERSION_REQUISE"));
    }

    @Test
    void uneModificationQuiNeTouchePasLesChampsDeLaFicheFaitQuandMemeMonterLaVersion() throws Exception {
        JsonNode cree = creer(requete("Version " + unique("v"), splits));
        long id = cree.get("id").asLong();
        Map<String, Object> corps = pourModifier(cree);
        corps.put("caracteristiques", List.of(Map.of("definitionId", volume.getId(), "valeur", "16")));
        JsonNode apres = corps(appel(put("/api/admin/produits/{id}", id), corps, "ADMIN").andExpect(status().isOk()));
        assertThat(apres.get("version").asLong()).as("la version monte même si seules les valeurs ont changé")
                .isGreaterThan(cree.get("version").asLong());

        Map<String, Object> ancien = pourModifier(cree);
        appel(put("/api/admin/produits/{id}", id), ancien, "ADMIN").andExpect(status().isConflict());
    }

    // ------------------------------------------------------------------------------------------ slug

    @Test
    void unSlugChangeSurUnProduitPublieGardeSonAncienSlugPourLaRedirectionEtUnSlugPrisEstRefuse() throws Exception {
        Produit publie = produitPublie(unique("SLUG"));
        Produit autreProduit = produitPublie(unique("SLUG2"));
        String ancien = publie.getSlug();
        JsonNode fiche = corps(appel(get("/api/admin/produits/{id}", publie.getId()), null, "ADMIN"));

        Map<String, Object> corps = pourModifier(fiche);
        corps.put("slug", autreProduit.getSlug());
        appel(put("/api/admin/produits/{id}", publie.getId()), corps, "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SLUG_DEJA_UTILISE"));

        String nouveau = unique("nouveau-slug").toLowerCase();
        corps.put("slug", nouveau);
        appel(put("/api/admin/produits/{id}", publie.getId()), corps, "ADMIN").andExpect(status().isOk())
                .andExpect(jsonPath("$.slug").value(nouveau));
        assertThat(jdbc.sql("select count(*) from historique_slug where type_entite = 'PRODUIT' and ancien_slug = :s "
                + "and entite_id = :id").param("s", ancien).param("id", publie.getId()).query(Long.class).single()).isEqualTo(1);
        lire("/api/produits/" + nouveau).andExpect(status().isOk());

        // Un autre produit ne peut pas prendre l'ancien slug (la redirection pointe déjà vers le premier)
        JsonNode ficheAutre = corps(appel(get("/api/admin/produits/{id}", autreProduit.getId()), null, "ADMIN"));
        Map<String, Object> corpsAutre = pourModifier(ficheAutre);
        corpsAutre.put("slug", ancien);
        appel(put("/api/admin/produits/{id}", autreProduit.getId()), corpsAutre, "ADMIN").andExpect(status().isConflict());

        // Retour au premier slug : il n'est plus un « ancien » slug
        JsonNode relue = corps(appel(get("/api/admin/produits/{id}", publie.getId()), null, "ADMIN"));
        Map<String, Object> retour = pourModifier(relue);
        retour.put("slug", ancien);
        appel(put("/api/admin/produits/{id}", publie.getId()), retour, "ADMIN").andExpect(status().isOk());
        assertThat(jdbc.sql("select count(*) from historique_slug where type_entite = 'PRODUIT' and ancien_slug = :s")
                .param("s", ancien).query(Long.class).single()).isZero();
    }

    @Test
    void unSlugChangeSurUnBrouillonJamaisPublieNeLaisseAucuneRedirection() throws Exception {
        JsonNode cree = creer(requete("Brouillon " + unique("b"), splits));
        Map<String, Object> corps = pourModifier(cree);
        corps.put("slug", unique("autre-adresse").toLowerCase());
        appel(put("/api/admin/produits/{id}", cree.get("id").asLong()), corps, "ADMIN").andExpect(status().isOk());
        assertThat(jdbc.sql("select count(*) from historique_slug where ancien_slug = :s")
                .param("s", cree.get("slug").asString()).query(Long.class).single()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Slug Majuscules", "-tiret", "deux--tirets", "accentué"})
    void unSlugInvalideRenvoie400(String slug) throws Exception {
        Map<String, Object> corps = requete("Produit slug invalide", splits);
        corps.put("slug", slug);
        appel(post("/api/admin/produits"), corps, "ADMIN").andExpect(status().isBadRequest());
    }

    // ------------------------------------------------------------------------------------------ caractéristiques

    @Test
    void lesCaracteristiquesSontValideesSelonLeTypeEtLesDefinitionsDesParentsSontProposees() throws Exception {
        JsonNode definitions = corps(appel(get("/api/admin/produits/definitions").param("categorieId",
                String.valueOf(splits.getId())), null, "GESTIONNAIRE_STOCK").andExpect(status().isOk()));
        List<String> cles = new java.util.ArrayList<>();
        definitions.forEach(d -> cles.add(d.get("cle").asString()));
        assertThat(cles).contains("volume_l", "tactile", "couleur", "systeme").doesNotContain("socket");
        for (JsonNode d : definitions) {
            if (d.get("cle").asString().equals("couleur")) {
                assertThat(d.get("herite").asBoolean()).isTrue();
            }
        }

        JsonNode cree = creer(requete("Typés " + unique("t"), splits));
        long id = cree.get("id").asLong();
        String url = "/api/admin/produits/{id}";
        Map<String, Object> corps = pourModifier(cree);

        corps.put("caracteristiques", List.of(Map.of("definitionId", volume.getId(), "valeur", "seize")));
        appel(put(url, id), corps, "ADMIN").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("CARACTERISTIQUE_INVALIDE"))
                .andExpect(jsonPath("$.detail").value(containsString("n'est pas un nombre")));
        corps.put("caracteristiques", List.of(Map.of("definitionId", evierTactile.getId(), "valeur", "peut-être")));
        appel(put(url, id), corps, "ADMIN").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail").value(containsString("oui")));
        corps.put("caracteristiques", List.of(Map.of("definitionId", systeme.getId(), "valeur", "Linux")));
        appel(put(url, id), corps, "ADMIN").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail").value(containsString("Windows 11")));
        corps.put("caracteristiques", List.of(Map.of("definitionId", socket.getId(), "valeur", "AM5")));
        appel(put(url, id), corps, "ADMIN").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("CARACTERISTIQUE_INAPPLICABLE"));

        corps.put("caracteristiques", List.of(Map.of("definitionId", volume.getId(), "valeur", "16,5"),
                Map.of("definitionId", evierTactile.getId(), "valeur", "Oui"),
                Map.of("definitionId", systeme.getId(), "valeur", "windows 11"),
                Map.of("definitionId", couleur.getId(), "valeur", "Gris")));
        JsonNode apres = corps(appel(put(url, id), corps, "ADMIN").andExpect(status().isOk()));
        Map<Long, String> valeurs = new LinkedHashMap<>();
        apres.get("caracteristiques").forEach(v -> valeurs.put(v.get("definitionId").asLong(), v.get("valeur").asString()));
        assertThat(valeurs).containsEntry(volume.getId(), "16.5").containsEntry(evierTactile.getId(), "true")
                .containsEntry(systeme.getId(), "Windows 11").containsEntry(couleur.getId(), "Gris");

        // Une valeur vide retire la caractéristique
        Map<String, Object> retrait = pourModifier(apres);
        retrait.put("caracteristiques", List.of(Map.of("definitionId", couleur.getId(), "valeur", "")));
        JsonNode retire = corps(appel(put(url, id), retrait, "ADMIN").andExpect(status().isOk()));
        assertThat(retire.get("caracteristiques")).isEmpty();
    }

    @Test
    void changerDeCategorieRefuseLesValeursQuiNeSAppliquentPlusEtLesSignale() throws Exception {
        Map<String, Object> corps = requete("Changement " + unique("c"), splits);
        corps.put("caracteristiques", List.of(Map.of("definitionId", volume.getId(), "valeur", "8")));
        JsonNode cree = creer(corps);

        Map<String, Object> change = pourModifier(cree);
        change.put("categorieId", autre.getId());
        appel(put("/api/admin/produits/{id}", cree.get("id").asLong()), change, "ADMIN")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("CARACTERISTIQUE_INAPPLICABLE"))
                .andExpect(jsonPath("$.detail").value(containsString("Volume utile")));

        change.put("caracteristiques", List.of());
        appel(put("/api/admin/produits/{id}", cree.get("id").asLong()), change, "ADMIN").andExpect(status().isOk())
                .andExpect(jsonPath("$.categorieId").value(autre.getId()));
    }

    // ------------------------------------------------------------------------------------------ HTML

    @Test
    void laDescriptionLongueEstNettoyeeCoteServeurContreLesChargesMalveillantes() throws Exception {
        String malveillant = """
                <h1>Titre</h1><p onclick="vol()">Texte <strong>fort</strong></p><script>alert(1)</script>
                <a href="javascript:alert(2)">piège</a><a href="https://exemple.sn" onmouseover="x()">sûr</a>
                <img src="x" onerror="alert(3)"><iframe src="https://evil.test"></iframe>
                <style>body{display:none}</style><svg onload="alert(4)"></svg><ul><li>un</li></ul>
                <a href="data:text/html;base64,PHNjcmlwdD4=">data</a><form action="https://evil.test"><input></form>
                """;
        Map<String, Object> corps = requete("Charges " + unique("h"), splits);
        corps.put("descriptionLongue", malveillant);
        JsonNode cree = creer(corps);
        String html = cree.get("descriptionLongue").asString().toLowerCase();
        assertThat(html).doesNotContain("<script", "onclick", "javascript:", "onerror", "onmouseover", "onload", "<iframe",
                "<img", "<style", "<svg", "<form", "<input", "data:text", "alert(");
        assertThat(html).contains("<strong>fort</strong>", "<ul><li>un</li></ul>", "href=\"https://exemple.sn\"")
                .contains("rel=\"nofollow\"").contains("<h3>titre</h3>");
    }

    // ------------------------------------------------------------------------------------------ SKU figé

    @Test
    void leSkuNeChangeQueTantQueLaVarianteNAJamaisEtePublieeNiCommandee() throws Exception {
        JsonNode cree = creer(requete("Sku " + unique("s"), splits));
        long id = cree.get("id").asLong();
        String sku = unique("SKU-BROUILLON");
        appel(post("/api/admin/produits/{id}/variantes", id), Map.of("sku", sku, "libelle", "Base", "prix", 50_000), "ADMIN")
                .andExpect(status().isCreated());
        long variante = idVariante(sku);

        String corrige = unique("SKU-CORRIGE");
        appel(patch("/api/admin/produits/{id}/variantes/{v}", id, variante), Map.of("sku", corrige), "GESTIONNAIRE_STOCK")
                .andExpect(status().isOk());
        assertThat(idVariante(corrige)).isEqualTo(variante);

        appel(patch("/api/admin/produits/{id}/variantes/{v}", id, variante), Map.of("sku", "bad sku!"), "ADMIN")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("SKU_INVALIDE"));
        Produit autreProduit = produitPublie(unique("PRIS"));
        appel(patch("/api/admin/produits/{id}/variantes/{v}", id, variante),
                Map.of("sku", sku(autreProduit, 0).toLowerCase()), "ADMIN")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SKU_DEJA_UTILISE"));

        // Commandée : figé
        ligneDeCommande(variante);
        appel(patch("/api/admin/produits/{id}/variantes/{v}", id, variante), Map.of("sku", unique("TROP-TARD")), "ADMIN")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("SKU_FIGE"))
                .andExpect(jsonPath("$.detail").value(containsString("commandée")))
                .andExpect(jsonPath("$.detail").value(containsString("flux Google et Meta")));
        appel(get("/api/admin/produits/{id}", id), null, "ADMIN")
                .andExpect(jsonPath("$.variantes[0].skuFige").value(true))
                .andExpect(jsonPath("$.variantes[0].raisonSkuFige").value("déjà commandée"));
    }

    @Test
    void unSkuPublieEstFigeDesLaPublicationDuProduit() throws Exception {
        Produit produit = produitPublie(unique("PUB"));
        long variante = idVariante(sku(produit, 0));
        appel(patch("/api/admin/produits/{id}/variantes/{v}", produit.getId(), variante), Map.of("sku", unique("NOUVEAU")),
                "ADMIN").andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("SKU_FIGE"))
                .andExpect(jsonPath("$.detail").value(containsString("publiée")));

        // Variante ajoutée après coup sur un produit publié, jamais activée : son SKU reste modifiable
        String neuf = unique("TARDIF");
        appel(post("/api/admin/produits/{id}/variantes", produit.getId()),
                Map.of("sku", neuf, "libelle", "32 L", "prix", 600_000), "ADMIN").andExpect(status().isCreated());
        appel(patch("/api/admin/produits/{id}/variantes/{v}", produit.getId(), idVariante(neuf)),
                Map.of("sku", unique("TARDIF-OK")), "ADMIN").andExpect(status().isOk());
        // …puis activée : figé à son tour
        long tardive = jdbc.sql("select id from variante_produit where sku like 'TARDIF-OK%' order by id desc limit 1")
                .query(Long.class).single();
        appel(patch("/api/admin/produits/{id}/variantes/{v}", produit.getId(), tardive), Map.of("actif", true), "ADMIN")
                .andExpect(status().isOk());
        appel(patch("/api/admin/produits/{id}/variantes/{v}", produit.getId(), tardive), Map.of("sku", unique("ENCORE")),
                "ADMIN").andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("SKU_FIGE"));
    }

    // ------------------------------------------------------------------------------------------ duplication

    @Test
    void uneDuplicationCopieEnBrouillonSansMediasNiStockNiSkuEtDemandeDesNouveauxSku() throws Exception {
        Produit source = produitPublie(unique("SRC"));
        enTransaction(em -> {
            Produit charge = em.find(Produit.class, source.getId());
            valeur(em, charge, volume, null, "16");
            valeur(em, charge, couleur, null, "Gris");
            charge.setDescriptionCourte("Description à copier");
            charge.setGtin("12345678901");
            return null;
        });
        String sku1 = sku(source, 0);
        String sku2 = sku(source, 1);
        long v1 = idVariante(sku1);
        long v2 = idVariante(sku2);
        String url = "/api/admin/produits/{id}/dupliquer";

        // SKU manquant, doublon et SKU existant
        appel(post(url, source.getId()), Map.of("variantes", List.of(Map.of("varianteId", v1, "sku", unique("N1")))), "GESTIONNAIRE_STOCK")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("SKU_MANQUANT"));
        appel(post(url, source.getId()), Map.of("variantes", List.of(Map.of("varianteId", v1, "sku", sku1),
                Map.of("varianteId", v2, "sku", unique("N2")))), "ADMIN")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SKU_DEJA_UTILISE"));
        String commun = unique("MEME");
        appel(post(url, source.getId()), Map.of("variantes", List.of(Map.of("varianteId", v1, "sku", commun),
                Map.of("varianteId", v2, "sku", commun.toLowerCase()))), "ADMIN")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("SKU_EN_DOUBLE"));

        String n1 = unique("COPIE-A");
        String n2 = unique("COPIE-B");
        JsonNode copie = corps(appel(post(url, source.getId()), Map.of("nom", "Copie du Frostline",
                "variantes", List.of(Map.of("varianteId", v1, "sku", n1), Map.of("varianteId", v2, "sku", n2))),
                "GESTIONNAIRE_STOCK").andExpect(status().isCreated()));
        assertThat(copie.get("actif").asBoolean()).isFalse();
        assertThat(copie.get("slug").asString()).startsWith("copie-du-frostline");
        assertThat(copie.get("nom").asString()).isEqualTo("Copie du Frostline");
        assertThat(copie.get("descriptionCourte").asString()).isEqualTo("Description à copier");
        assertThat(copie.get("gtin").isNull()).as("un GTIN identifie un produit réel : jamais dupliqué").isTrue();
        assertThat(copie.get("nombreImages").asInt()).isZero();
        assertThat(copie.get("version").asLong()).isZero();
        assertThat(copie.get("variantes")).hasSize(2);
        for (JsonNode v : copie.get("variantes")) {
            assertThat(v.get("actif").asBoolean()).isFalse();
            assertThat(v.get("stock").asInt()).isZero();
            assertThat(v.get("skuFige").asBoolean()).isFalse();
            assertThat(v.get("sku").asString()).isIn(n1, n2);
        }
        assertThat(copie.get("caracteristiques")).hasSize(2);
        assertThat(copie.get("manques").toString()).contains("variante active").contains("image principale");
        assertThat(jdbc.sql("select count(*) from media_produit where produit_id = :p").param("p", copie.get("id").asLong())
                .query(Long.class).single()).isZero();
        lire("/api/produits/" + copie.get("slug").asString()).andExpect(status().isNotFound());
        // La source n'a pas bougé
        assertThat(jdbc.sql("select stock from variante_produit where id = :v").param("v", v1).query(Integer.class).single())
                .isEqualTo(5);
    }

    // ------------------------------------------------------------------------------------------ suppression et retrait

    @Test
    void unProduitJamaisCommandeSeSupprimeAvecSesMediasApresLeCodeEtUnProduitCommandeSeRetireSeulement() throws Exception {
        Produit jamais = produitPublie(unique("DEL"));
        String idPublic = "dev/electromenager/produits/" + unique("img");
        enTransaction(em -> {
            MediaProduit media = em.find(Produit.class, jamais.getId()).ajouterMedia(TypeMedia.IMAGE,
                    "https://res.cloudinary.test/x.jpg", "Image stockée");
            media.setIdPublic(idPublic);
            return null;
        });
        jdbc.sql("insert into historique_slug (type_entite, ancien_slug, entite_id) values ('PRODUIT', :s, :id)")
                .param("s", unique("ancien-del").toLowerCase()).param("id", jamais.getId()).update();

        appel(delete("/api/admin/produits/{id}", jamais.getId()), null, "ADMIN").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("REAUTHENTIFICATION_REQUISE"));
        assertThat(jdbc.sql("select count(*) from produit where id = :id").param("id", jamais.getId()).query(Long.class).single())
                .isEqualTo(1);

        appelReauthentifie(delete("/api/admin/produits/{id}", jamais.getId()), "ADMIN").andExpect(status().isNoContent());
        assertThat(jdbc.sql("select count(*) from produit where id = :id").param("id", jamais.getId()).query(Long.class).single())
                .isZero();
        assertThat(jdbc.sql("select count(*) from variante_produit where produit_id = :id").param("id", jamais.getId())
                .query(Long.class).single()).isZero();
        assertThat(jdbc.sql("select count(*) from historique_slug where entite_id = :id and type_entite = 'PRODUIT'")
                .param("id", jamais.getId()).query(Long.class).single()).isZero();
        // La suppression sur le stockage se fait en tâche de fond, après la validation : attente bornée sur la condition
        attendre("suppression de l'image sur le stockage", () -> stockage.suppressions().contains(idPublic));
        lire("/api/produits/" + jamais.getSlug()).andExpect(status().isNotFound());
        assertThat(jdbc.sql("select count(*) from journal_administration where action = 'PRODUIT_SUPPRIME' and entite_id = :id")
                .param("id", String.valueOf(jamais.getId())).query(Long.class).single()).isEqualTo(1);

        Produit commande = produitPublie(unique("CMD"));
        ligneDeCommande(idVariante(sku(commande, 0)));
        appelReauthentifie(delete("/api/admin/produits/{id}", commande.getId()), "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRODUIT_DEJA_COMMANDE"));
        assertThat(jdbc.sql("select count(*) from produit where id = :id").param("id", commande.getId()).query(Long.class)
                .single()).isEqualTo(1);

        Produit remplacant = produitPublie(unique("REMPL"));
        appel(post("/api/admin/produits/{id}/retirer", commande.getId()), Map.of("remplacantId", remplacant.getId()), "ADMIN")
                .andExpect(status().isOk()).andExpect(jsonPath("$.retire").value(true))
                .andExpect(jsonPath("$.actif").value(false)).andExpect(jsonPath("$.remplacantId").value(remplacant.getId()));
        appel(post("/api/admin/produits/{id}/retirer", commande.getId()), Map.of("remplacantId", commande.getId()), "ADMIN")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("REMPLACANT_INVALIDE"));
        // Remise en vente : la publication efface le retrait
        appel(post("/api/admin/produits/{id}/publier", commande.getId()), null, "ADMIN").andExpect(status().isOk())
                .andExpect(jsonPath("$.retire").value(false)).andExpect(jsonPath("$.actif").value(true))
                .andExpect(jsonPath("$.remplacantId").doesNotExist());
    }

    /** Attente bornée (10 s) d'une condition produite en tâche de fond : jamais de pause fixe. */
    private static void attendre(String description, BooleanSupplier condition) throws InterruptedException {
        long limite = System.nanoTime() + java.time.Duration.ofSeconds(10).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > limite) {
                org.junit.jupiter.api.Assertions.fail("Délai dépassé en attendant : " + description);
            }
            Thread.sleep(25);
        }
    }

    // ------------------------------------------------------------------------------------------ remplaçant d'un retrait

    private String slugDe(Produit produit) {
        return jdbc.sql("select slug from produit where id = :i").param("i", produit.getId()).query(String.class).single();
    }

    private Produit produitMasque(String sku) {
        return produit("Masque admin", marque, splits, p -> {
            p.ajouterVariante(sku, "8 L", 100_000, 1);
            p.setActif(false);
        });
    }

    private ResultActions apercuRetrait(Produit produit, Long remplacantId, String role) throws Exception {
        var requete = get("/api/admin/produits/{id}/retrait/apercu", produit.getId());
        if (remplacantId != null) {
            requete.param("remplacantId", String.valueOf(remplacantId));
        }
        return appel(requete, null, role);
    }

    @Test
    void laRechercheDuRemplacantNeProposeQueDesProduitsPublies() throws Exception {
        Produit retire = produitPublie(unique("RET"));
        Produit candidat = produitPublie(unique("CAN"));
        String skuMasque = unique("MAS");
        produitMasque(skuMasque);

        appel(get("/api/admin/produits/{id}/remplacants", retire.getId()).param("q", sku(candidat, 0)), null, "ADMIN")
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(candidat.getId()))
                .andExpect(jsonPath("$[0].slug").value(slugDe(candidat)));
        // Le produit lui-même, un produit masqué et une saisie trop courte ne donnent rien
        for (String saisie : new String[] {sku(retire, 0), skuMasque, "a"}) {
            appel(get("/api/admin/produits/{id}/remplacants", retire.getId()).param("q", saisie), null, "ADMIN")
                    .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        }
        // Un produit retiré n'est plus proposé
        appel(post("/api/admin/produits/{id}/retirer", candidat.getId()), "{}", "ADMIN").andExpect(status().isOk());
        appel(get("/api/admin/produits/{id}/remplacants", retire.getId()).param("q", sku(candidat, 0)), null, "ADMIN")
                .andExpect(jsonPath("$.length()").value(0));
        // La gestion du stock ne retire pas de produit : elle ne cherche pas de remplaçant non plus
        appel(get("/api/admin/produits/{id}/remplacants", retire.getId()).param("q", "frostline"), null, "GESTIONNAIRE_STOCK")
                .andExpect(status().isForbidden());
    }

    @Test
    void lApercuDuRetraitAnnonceLaRedirectionSansRienEnregistrer() throws Exception {
        Produit retire = produitPublie(unique("APE"));
        Produit candidat = produitPublie(unique("CND"));
        String adresse = "/produit/" + slugDe(retire);

        apercuRetrait(retire, candidat.getId(), "ADMIN").andExpect(status().isOk())
                .andExpect(jsonPath("$.statutHttp").value(301))
                .andExpect(jsonPath("$.ancienneAdresse").value(adresse))
                .andExpect(jsonPath("$.adresseCible").value("/produit/" + slugDe(candidat)))
                .andExpect(jsonPath("$.remplacant.id").value(candidat.getId()))
                .andExpect(jsonPath("$.explication").value(containsString("301")));
        apercuRetrait(retire, null, "ADMIN").andExpect(status().isOk()).andExpect(jsonPath("$.statutHttp").value(410))
                .andExpect(jsonPath("$.adresseCible").doesNotExist()).andExpect(jsonPath("$.remplacant").doesNotExist());
        apercuRetrait(retire, null, "GESTIONNAIRE_STOCK").andExpect(status().isForbidden());

        // Rien n'a été retiré
        assertThat(jdbc.sql("select actif and date_retrait is null and produit_remplacant_id is null from produit where id = :i")
                .param("i", retire.getId()).query(Boolean.class).single()).isTrue();
    }

    @Test
    void leRemplacantNePeutEtreNiLeProduitLuiMemeNiUnProduitNonPublieNiInconnu() throws Exception {
        Produit retire = produitPublie(unique("INV"));
        Produit masque = produitMasque(unique("MSQ"));

        for (var essai : List.of(Map.entry(retire.getId(), "REMPLACANT_INVALIDE"), Map.entry(masque.getId(), "REMPLACANT_NON_PUBLIE"),
                Map.entry(987_654_321L, "REMPLACANT_INTROUVABLE"))) {
            apercuRetrait(retire, essai.getKey(), "ADMIN").andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value(essai.getValue()));
            appel(post("/api/admin/produits/{id}/retirer", retire.getId()), Map.of("remplacantId", essai.getKey()), "ADMIN")
                    .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value(essai.getValue()));
        }
        assertThat(jdbc.sql("select actif from produit where id = :i").param("i", retire.getId()).query(Boolean.class).single())
                .isTrue();
    }

    @Test
    void unRetraitNePeutPasCreerUneBoucleDeRedirections() throws Exception {
        Produit a = produitPublie(unique("BCA"));
        Produit b = produitPublie(unique("BCB"));
        Produit c = produitPublie(unique("BCC"));
        appel(post("/api/admin/produits/{id}/retirer", a.getId()), Map.of("remplacantId", b.getId()), "ADMIN")
                .andExpect(status().isOk());

        // A renvoie déjà vers B : retirer B au profit de A ferait tourner les visiteurs en rond
        apercuRetrait(b, a.getId(), "ADMIN").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("REMPLACANT_CIRCULAIRE"));
        appel(post("/api/admin/produits/{id}/retirer", b.getId()), Map.of("remplacantId", a.getId()), "ADMIN")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("REMPLACANT_CIRCULAIRE"));
        assertThat(jdbc.sql("select actif from produit where id = :i").param("i", b.getId()).query(Boolean.class).single())
                .isTrue();

        // L'aperçu de B prévient que A renvoie vers lui ; le retrait de B vers C est une chaîne A → B → C, sans boucle
        apercuRetrait(b, c.getId(), "ADMIN").andExpect(status().isOk())
                .andExpect(jsonPath("$.produitsRedirigesVersCeluiCi").value(1))
                .andExpect(jsonPath("$.explication").value(containsString("1 produit(s) déjà retiré(s)")));
        appel(post("/api/admin/produits/{id}/retirer", b.getId()), Map.of("remplacantId", c.getId()), "ADMIN")
                .andExpect(status().isOk()).andExpect(jsonPath("$.remplacantId").value(c.getId()));
    }

    @Test
    void changerLeRemplacantDUnProduitRetireGardeSaDateDeRetrait() throws Exception {
        Produit retire = produitPublie(unique("CHG"));
        Produit premier = produitPublie(unique("PRE"));
        Produit second = produitPublie(unique("SEC"));
        appel(post("/api/admin/produits/{id}/retirer", retire.getId()), Map.of("remplacantId", premier.getId()), "ADMIN")
                .andExpect(status().isOk());
        var avant = jdbc.sql("select date_retrait from produit where id = :i").param("i", retire.getId())
                .query(java.time.OffsetDateTime.class).single();

        horloge.avancer(java.time.Duration.ofDays(3));
        appel(post("/api/admin/produits/{id}/retirer", retire.getId()), Map.of("remplacantId", second.getId()), "ADMIN")
                .andExpect(status().isOk()).andExpect(jsonPath("$.remplacantId").value(second.getId()));
        assertThat(jdbc.sql("select date_retrait from produit where id = :i").param("i", retire.getId())
                .query(java.time.OffsetDateTime.class).single()).isEqualTo(avant);
    }

    // ------------------------------------------------------------------------------------------ liste et journal

    @Test
    void laListeFiltreParStatutEtRechercheParNomOuSku() throws Exception {
        String repere = unique("liste").toLowerCase().replace("-", "");
        Produit publie = produit("Split " + repere, marque, splits, p -> {
            p.ajouterVariante("SKU-" + repere + "-A", "8 L", 100_000, 1);
            p.ajouterMedia(TypeMedia.IMAGE, "https://exemple.sn/l.jpg", "L");
        });
        Produit brouillon = produit("Brouillon " + repere, marque, splits, p -> {
            p.ajouterVariante("SKU-" + repere + "-B", "8 L", 90_000, 1);
            p.setActif(false);
        });

        JsonNode tous = corps(appel(get("/api/admin/produits").param("q", repere), null, "GESTIONNAIRE_STOCK")
                .andExpect(status().isOk()).andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store"))));
        assertThat(tous.get("total").asLong()).isEqualTo(2);
        assertThat(tous.get("elements").get(0).get("vignette").isNull() && tous.get("elements").get(1).get("vignette").isNull())
                .isFalse();

        JsonNode brouillons = corps(appel(get("/api/admin/produits").param("q", repere).param("statut", "BROUILLON"), null, "ADMIN"));
        assertThat(brouillons.get("total").asLong()).isEqualTo(1);
        assertThat(brouillons.get("elements").get(0).get("id").asLong()).isEqualTo(brouillon.getId());
        JsonNode publies = corps(appel(get("/api/admin/produits").param("q", repere).param("statut", "PUBLIE"), null, "ADMIN"));
        assertThat(publies.get("elements").get(0).get("id").asLong()).isEqualTo(publie.getId());

        JsonNode parSku = corps(appel(get("/api/admin/produits").param("q", "sku-" + repere + "-b"), null, "ADMIN"));
        assertThat(parSku.get("total").asLong()).isEqualTo(1);
        // Les caractères de motif SQL saisis par l'utilisateur sont littéraux
        assertThat(corps(appel(get("/api/admin/produits").param("q", "%"), null, "ADMIN")).get("total").asLong()).isZero();
    }

    @Test
    void chaqueModificationLaisseUneLigneDeJournalAvecLesChampsAvantEtApres() throws Exception {
        JsonNode cree = creer(requete("Journal " + unique("j"), splits));
        long id = cree.get("id").asLong();
        Map<String, Object> corps = pourModifier(cree);
        corps.put("garantieMois", 24);
        corps.put("descriptionCourte", "Nouvelle description");
        appel(put("/api/admin/produits/{id}", id), corps, "ADMIN").andExpect(status().isOk());

        String ligne = jdbc.sql("select avant::text || ' / ' || apres::text from journal_administration "
                        + "where action = 'PRODUIT_MODIFIE' and entite_id = :id").param("id", String.valueOf(id))
                .query(String.class).single();
        assertThat(ligne).contains("garantieMois").contains("12").contains("24").contains("descriptionCourte")
                .doesNotContain("etat");
        assertThat(jdbc.sql("select count(*) from journal_administration where action = 'PRODUIT_CREE' and entite_id = :id")
                .param("id", String.valueOf(id)).query(Long.class).single()).isEqualTo(1);
    }
}
