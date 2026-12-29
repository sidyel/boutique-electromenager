package sn.boutique.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.boutique.authentification.config.ControlesConnexion;
import sn.boutique.catalogue.modele.Categorie;
import sn.boutique.catalogue.modele.Marque;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.noyau.config.ProprietesBoutique;
import sn.boutique.support.JwtEquipe;
import sn.boutique.support.NumerosCommandeDeTest;

/**
 * DELETE /api/admin/variantes/{id} : suppression d'une seule variante. Un test par motif de refus, la suppression
 * réussie (photos gardées sur le produit, paniers abandonnés nettoyés, journal), les rôles, la double authentification
 * (contrôles actifs ou coupés) et les accès simultanés (jamais d'erreur 500).
 */
class SuppressionVarianteTest extends CatalogueTestBase {

    @Autowired
    JdbcClient jdbc;
    @Autowired
    PlatformTransactionManager transactions;
    @Autowired
    ProprietesBoutique proprietes;
    /** Espion remis aux contrôles actifs après chaque test (aucun test ne dépend d'un autre). */
    @MockitoSpyBean
    ControlesConnexion controles;

    private Categorie categorie;
    private Marque marque;

    @BeforeEach
    void preparer() {
        doReturn(true).when(controles).actifs();
        categorie = categorie("Splits suppression variante", null, 0, true);
        marque = marque("Haier suppression variante");
    }

    @AfterEach
    void remettreLesControles() {
        doReturn(true).when(controles).actifs();
    }

    // ------------------------------------------------------------------------------------------ aides

    /** Produit publié à deux variantes en vente, sans stock (supprimables tant que rien ne les utilise). */
    private Produit produitADeuxVariantes(String prefixe) {
        return produitAvec(p -> {
            p.ajouterVariante(unique(prefixe + "-A"), "1 CV", 200_000, 0);
            p.ajouterVariante(unique(prefixe + "-B"), "1,5 CV", 250_000, 0);
            p.ajouterMedia(sn.boutique.catalogue.modele.TypeMedia.IMAGE, "https://exemple.sn/split.jpg", "Split");
        });
    }

    private Produit produitAvec(Consumer<Produit> configuration) {
        return produit("Split suppression " + unique("p"), marque, categorie, configuration);
    }

    /** Identifiant de la variante n° {@code rang} du produit (ordre de création). */
    private long variante(Produit produit, int rang) {
        return jdbc.sql("select id from variante_produit where produit_id = :p order by id offset :r limit 1")
                .param("p", produit.getId()).param("r", rang).query(Long.class).single();
    }

    private String sku(long varianteId) {
        return jdbc.sql("select sku from variante_produit where id = :id").param("id", varianteId).query(String.class).single();
    }

    private boolean existe(long varianteId) {
        return jdbc.sql("select count(*) from variante_produit where id = :id").param("id", varianteId)
                .query(Long.class).single() == 1;
    }

    private ResultActions supprimer(long varianteId) throws Exception {
        return mockMvc.perform(delete("/api/admin/variantes/{id}", varianteId)
                .with(JwtEquipe.avecReauthentification(jdbc, "ADMIN")));
    }

    private void refusAvec(long varianteId, String motif) throws Exception {
        supprimer(varianteId).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VARIANTE_NON_SUPPRIMABLE"))
                .andExpect(jsonPath("$.sku").value(sku(varianteId)))
                .andExpect(jsonPath("$.detail").value(containsString(sku(varianteId))))
                .andExpect(jsonPath("$.detail").value(containsString(motif)))
                .andExpect(jsonPath("$.desactivable").value(true))
                .andExpect(jsonPath("$.detail").value(containsString("Vous pouvez la désactiver")));
        assertThat(existe(varianteId)).as("la variante refusée reste en place").isTrue();
    }

    private long commande(long varianteId) {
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
                        + " quantite, total_ligne) values (:c, :v, 'Split', 'SKU-' || :c, '1 CV', 10000, 1, 10000)")
                .param("c", commandeId).param("v", varianteId).update();
        return commandeId;
    }

    /** Panier invité contenant la variante, utilisé pour la dernière fois à {@code dernierUsage}. */
    private void panier(long varianteId, Instant dernierUsage) {
        Timestamp date = Timestamp.from(dernierUsage);
        long panierId = jdbc.sql("""
                        insert into panier (jeton_invite, date_creation, date_modification) values (:j, :d, :d) returning id""")
                .param("j", java.util.HexFormat.of().formatHex(java.nio.ByteBuffer.allocate(32).putLong(System.nanoTime()).putLong(Thread.currentThread().threadId()).array())).param("d", date).query(Long.class).single();
        jdbc.sql("""
                        insert into ligne_panier (panier_id, variante_id, quantite, prix_vu, date_creation, date_modification)
                        values (:p, :v, 1, 200000, :d, :d)""")
                .param("p", panierId).param("v", varianteId).param("d", date).update();
    }

    private String devis(long varianteId) {
        long zone = jdbc.sql("insert into zone_livraison (nom, tarif, delai_jours) values (:n, 1000, 1) returning id")
                .param("n", unique("Zone devis")).query(Long.class).single();
        String numero = "DEV-2026-%09d".formatted(Math.abs(System.nanoTime() % 1_000_000_000L));
        Timestamp maintenant = Timestamp.from(horloge.instant());
        long devisId = jdbc.sql("""
                        insert into devis (numero, nom_client, telephone_client, zone_id, ville, quartier, objet,
                            acompte_pourcent, validite_jours, conditions, date_creation, date_modification)
                        values (:numero, 'Awa Diop', '+221771234567', :zone, 'Dakar', 'Plateau', 'Climatisation',
                            30, 15, 'Acompte à la commande', :m, :m) returning id""")
                .param("numero", numero).param("zone", zone).param("m", maintenant).query(Long.class).single();
        jdbc.sql("""
                        insert into ligne_devis (devis_id, rang, type, variante_id, code, designation, prix_unitaire, quantite)
                        values (:d, 1, 'PRODUIT', :v, 'SKU', 'Split', 200000, 1)""")
                .param("d", devisId).param("v", varianteId).update();
        return numero;
    }

    private String pack(long varianteId) {
        String nom = unique("Pack fraîcheur");
        long packId = jdbc.sql("insert into pack (slug, sku, nom, prix) values (:slug, :sku, :nom, 300000) returning id")
                .param("slug", unique("pack").toLowerCase()).param("sku", unique("PACK")).param("nom", nom)
                .query(Long.class).single();
        jdbc.sql("insert into element_pack (pack_id, variante_id, quantite) values (:p, :v, 1)")
                .param("p", packId).param("v", varianteId).update();
        return nom;
    }

    // ------------------------------------------------------------------------------------------ suppression réussie

    @Test
    void uneVarianteJamaisUtiliseeEstSupprimeeSesPhotosRestentSurLeProduitEtLeJournalLaGarde() throws Exception {
        Produit produit = produitADeuxVariantes("OK");
        long cible = variante(produit, 0);
        String sku = sku(cible);
        long photo = jdbc.sql("""
                        insert into media_produit (produit_id, variante_id, type, url, texte_alternatif, position)
                        values (:p, :v, 'IMAGE', 'https://exemple.sn/variante.jpg', 'Split 1 CV', 1) returning id""")
                .param("p", produit.getId()).param("v", cible).query(Long.class).single();
        // Panier abandonné (plus de 30 jours) : il n'empêche rien, sa ligne part avec la variante
        panier(cible, horloge.instant().minus(Duration.ofDays(40)));

        supprimer(cible).andExpect(status().isNoContent());

        assertThat(existe(cible)).isFalse();
        assertThat(existe(variante(produit, 0))).as("l'autre variante reste").isTrue();
        assertThat(jdbc.sql("select produit_id from media_produit where id = :id and variante_id is null").param("id", photo)
                .query(Long.class).optional()).as("la photo reste sur le produit, détachée de la variante")
                .contains(produit.getId());
        assertThat(jdbc.sql("select count(*) from ligne_panier where variante_id = :v").param("v", cible)
                .query(Long.class).single()).isZero();
        String journal = jdbc.sql("""
                        select avant::text from journal_administration
                         where action = 'VARIANTE_SUPPRIMEE' and entite_id = :id""")
                .param("id", String.valueOf(cible)).query(String.class).single();
        assertThat(journal).contains(sku).contains("\"lignesDePaniersAbandonnes\": 1")
                .contains("\"photosGardeesSurLeProduit\": 1");
        // La fiche publique ne montre plus la variante
        assertThat(corps(lire("/api/produits/" + produit.getSlug())).get("variantes")).hasSize(1);
    }

    // ------------------------------------------------------------------------------------------ un test par refus

    @Test
    void refuseeSiDejaCommandee() throws Exception {
        long cible = variante(produitADeuxVariantes("CMD"), 0);
        commande(cible);
        refusAvec(cible, "déjà commandée (1 commande)");
    }

    @Test
    void refuseeSiEncoreEnStock() throws Exception {
        Produit produit = produitAvec(p -> {
            p.ajouterVariante(unique("STK-A"), "1 CV", 200_000, 3);
            p.ajouterVariante(unique("STK-B"), "1,5 CV", 250_000, 0);
            p.ajouterMedia(sn.boutique.catalogue.modele.TypeMedia.IMAGE, "https://exemple.sn/split.jpg", "Split");
        });
        refusAvec(variante(produit, 0), "encore en stock (3)");
    }

    @Test
    void refuseeSiDesMouvementsDeStockExistent() throws Exception {
        long cible = variante(produitADeuxVariantes("MVT"), 0);
        Timestamp maintenant = Timestamp.from(horloge.instant());
        jdbc.sql("""
                        insert into mouvement_stock (variante_id, quantite, stock_apres, type, motif, auteur, date_creation, date_modification)
                        values (:v, 2, 2, 'ENTREE', 'Réception', 'test', :m, :m)""").param("v", cible).param("m", maintenant).update();
        jdbc.sql("""
                        insert into mouvement_stock (variante_id, quantite, stock_apres, type, motif, auteur, date_creation, date_modification)
                        values (:v, -2, 0, 'AJUSTEMENT', 'Casse', 'test', :m, :m)""").param("v", cible).param("m", maintenant).update();
        refusAvec(cible, "a des mouvements de stock (2)");
    }

    @Test
    void refuseeSiPresenteDansUnDevis() throws Exception {
        long cible = variante(produitADeuxVariantes("DEV"), 0);
        String numero = devis(cible);
        refusAvec(cible, "présente dans le devis " + numero);
    }

    @Test
    void refuseeSiDansUnPanierUtiliseCesTrenteDerniersJours() throws Exception {
        long cible = variante(produitADeuxVariantes("PAN"), 0);
        panier(cible, horloge.instant().minus(Duration.ofDays(29)));
        refusAvec(cible, "dans 1 panier utilisé ces 30 derniers jours");
    }

    @Test
    void refuseeSiElementDUnPack() throws Exception {
        long cible = variante(produitADeuxVariantes("PCK"), 0);
        String nom = pack(cible);
        refusAvec(cible, "élément du pack " + nom);
    }

    @Test
    void refuseeSiDerniereVarianteDuProduit() throws Exception {
        Produit brouillon = produitAvec(p -> {
            p.ajouterVariante(unique("SEULE"), "1 CV", 200_000, 0);
            p.setActif(false);
        });
        refusAvec(variante(brouillon, 0), "dernière variante du produit");
    }

    @Test
    void refuseeSansProposerLaDesactivationSiDerniereVarianteEnVenteDUnProduitPublie() throws Exception {
        Produit produit = produitADeuxVariantes("VTE");
        long enVente = variante(produit, 0);
        long desactivee = variante(produit, 1);
        jdbc.sql("update variante_produit set actif = false where id = :id").param("id", desactivee).update();

        supprimer(enVente).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VARIANTE_NON_SUPPRIMABLE"))
                .andExpect(jsonPath("$.detail").value(containsString(
                        "C'est la dernière variante en vente d'un produit publié : masquez d'abord le produit.")))
                .andExpect(jsonPath("$.detail").value(not(containsString("désactiver"))))
                .andExpect(jsonPath("$.desactivable").value(false))
                .andExpect(jsonPath("$.derniereEnVente").value(true));
        assertThat(existe(enVente)).isTrue();
        // La variante désactivée, elle, se supprime : il reste une variante en vente
        supprimer(desactivee).andExpect(status().isNoContent());
    }

    @Test
    void tousLesMotifsSontDonnesEnUneFois() throws Exception {
        long cible = variante(produitADeuxVariantes("TOUS"), 0);
        commande(cible);
        String nomPack = pack(cible);
        panier(cible, horloge.instant());
        supprimer(cible).andExpect(status().isConflict())
                .andExpect(jsonPath("$.motifs.length()").value(3))
                .andExpect(jsonPath("$.motifs").value(hasItem("élément du pack " + nomPack)))
                .andExpect(jsonPath("$.detail").value(containsString("déjà commandée")))
                .andExpect(jsonPath("$.detail").value(containsString("panier")));
    }

    @Test
    void uneVarianteInconnueRenvoie404() throws Exception {
        supprimer(999_999_999L).andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------------------------------------ rôles et code

    @ParameterizedTest
    @ValueSource(strings = {"GESTIONNAIRE_STOCK", "SERVICE_CLIENT"})
    void reserveeALAdministration(String role) throws Exception {
        long cible = variante(produitADeuxVariantes("ROLE"), 0);
        mockMvc.perform(delete("/api/admin/variantes/{id}", cible).with(JwtEquipe.avecReauthentification(jdbc, role)))
                .andExpect(status().isForbidden());
        assertThat(existe(cible)).isTrue();
    }

    @Test
    void leCodeDAuthentificationEstExigeQuandLesControlesSontActifs() throws Exception {
        long cible = variante(produitADeuxVariantes("CODE"), 0);
        mockMvc.perform(delete("/api/admin/variantes/{id}", cible).with(JwtEquipe.pour(jdbc, "ADMIN")))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("REAUTHENTIFICATION_REQUISE"));
        assertThat(existe(cible)).isTrue();
    }

    @Test
    void aucunCodeNEstDemandeQuandLesControlesSontCoupesEnLocal() throws Exception {
        long cible = variante(produitADeuxVariantes("LOCAL"), 0);
        doReturn(false).when(controles).actifs();
        mockMvc.perform(delete("/api/admin/variantes/{id}", cible).with(JwtEquipe.pour(jdbc, "ADMIN")))
                .andExpect(status().isNoContent());
        assertThat(existe(cible)).isFalse();
    }

    // ------------------------------------------------------------------------------------------ accès simultanés

    /** Attend (10 s au plus) qu'une session de la base soit bloquée sur un verrou de ligne. */
    private void attendreUnVerrouEnAttente() throws InterruptedException {
        long limite = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (jdbc.sql("select count(*) from pg_stat_activity where wait_event_type = 'Lock' and datname = current_database()")
                .query(Long.class).single() == 0) {
            if (System.nanoTime() > limite) {
                org.junit.jupiter.api.Assertions.fail("aucune requête n'attend le verrou");
            }
            Thread.sleep(20);
        }
    }

    @Test
    void uneCommandeEnCoursPendantLaSuppressionEstAttendueVueEtLaSuppressionRefusee() throws Exception {
        long cible = variante(produitADeuxVariantes("SIMUL"), 0);
        CountDownLatch insere = new CountDownLatch(1);
        CountDownLatch liberer = new CountDownLatch(1);
        ExecutorService fils = Executors.newFixedThreadPool(2);
        try {
            // Une commande s'écrit (transaction pas encore validée) : elle tient un verrou de clé sur la variante
            Future<?> commande = fils.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(s -> {
                commande(cible);
                insere.countDown();
                attendre(liberer);
            }));
            assertThat(insere.await(10, TimeUnit.SECONDS)).isTrue();
            Future<MvcResult> suppression = fils.submit(() -> supprimer(cible).andReturn());
            attendreUnVerrouEnAttente();
            liberer.countDown();
            commande.get(10, TimeUnit.SECONDS);

            MvcResult resultat = suppression.get(10, TimeUnit.SECONDS);
            assertThat(resultat.getResponse().getStatus()).isEqualTo(409);
            assertThat(resultat.getResponse().getContentAsString()).contains("VARIANTE_NON_SUPPRIMABLE").contains("déjà commandée");
            assertThat(existe(cible)).isTrue();
        } finally {
            liberer.countDown();
            fils.shutdownNow();
        }
    }

    @Test
    void unVerrouTenuTropLongtempsDonneUnMessageClairEtRienNEstSupprime() throws Exception {
        long cible = variante(produitADeuxVariantes("LONG"), 0);
        CountDownLatch tenu = new CountDownLatch(1);
        CountDownLatch liberer = new CountDownLatch(1);
        ExecutorService fils = Executors.newSingleThreadExecutor();
        try {
            Future<?> verrou = fils.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(s -> {
                jdbc.sql("select id from variante_produit where id = :id for update").param("id", cible).query(Long.class).single();
                tenu.countDown();
                attendre(liberer);
            }));
            assertThat(tenu.await(10, TimeUnit.SECONDS)).isTrue();

            supprimer(cible).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("VARIANTE_OCCUPEE"))
                    .andExpect(jsonPath("$.detail").value(containsString("Réessayez dans un instant")));
            liberer.countDown();
            verrou.get(10, TimeUnit.SECONDS);
            assertThat(existe(cible)).isTrue();
        } finally {
            liberer.countDown();
            fils.shutdownNow();
        }
    }

    @Test
    void unAjoutAuPanierPendantPuisApresLaSuppressionRecoitUnMessageClairJamaisUne500() throws Exception {
        long cible = variante(produitADeuxVariantes("CLIENT"), 0);
        CountDownLatch supprimee = new CountDownLatch(1);
        CountDownLatch valider = new CountDownLatch(1);
        ExecutorService fils = Executors.newSingleThreadExecutor();
        try {
            // Suppression en cours (ligne supprimée, transaction pas encore validée)
            Future<?> suppression = fils.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(s -> {
                jdbc.sql("select id from variante_produit where id = :id for update").param("id", cible).query(Long.class).single();
                jdbc.sql("delete from variante_produit where id = :id").param("id", cible).update();
                supprimee.countDown();
                attendre(valider);
            }));
            assertThat(supprimee.await(10, TimeUnit.SECONDS)).isTrue();

            MvcResult pendant = ajouterAuPanier(cible).andReturn();
            assertThat(pendant.getResponse().getStatus()).as(pendant.getResponse().getContentAsString()).isBetween(400, 499);
            assertThat(pendant.getResponse().getContentAsString()).contains("\"detail\"");

            valider.countDown();
            suppression.get(10, TimeUnit.SECONDS);
            ajouterAuPanier(cible).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESSOURCE_INTROUVABLE"));
        } finally {
            valider.countDown();
            fils.shutdownNow();
        }
    }

    private ResultActions ajouterAuPanier(long varianteId) throws Exception {
        return mockMvc.perform(post("/api/panier/lignes").header(HttpHeaders.ORIGIN, proprietes.urlSiteSansBarre())
                .contentType(MediaType.APPLICATION_JSON).content("{\"varianteId\":%d,\"quantite\":1}".formatted(varianteId)));
    }

    private static void attendre(CountDownLatch signal) {
        try {
            if (!signal.await(15, TimeUnit.SECONDS)) {
                throw new IllegalStateException("signal jamais reçu");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
