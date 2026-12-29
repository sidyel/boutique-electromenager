package sn.boutique.commande;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.support.JwtEquipe;
import tools.jackson.databind.JsonNode;

/**
 * Stock dans le back-office (6d) : réception, ajustement motivé, inventaire (net des réservations), seuils, liste des stocks
 * faibles, lecture d'un code-barres, historique, rôles, et absence de conflit avec les réservations des commandes.
 */
class StockAdminTest extends CommandeTestBase {

    private static final String URL = "/api/admin/stock";
    private static final AtomicLong COMPTEUR = new AtomicLong(System.nanoTime() % 1_000_000);

    // ------------------------------------------------------------------------------------------ aides

    private ResultActions appel(MockHttpServletRequestBuilder requete, Object corps, String role) throws Exception {
        requete.with(JwtEquipe.pour(jdbc, role));
        if (corps != null) {
            requete.contentType(MediaType.APPLICATION_JSON).content(jsonMapper.writeValueAsString(corps));
        }
        return mockMvc.perform(requete);
    }

    private ResultActions reception(VarianteProduit v, int quantite) throws Exception {
        return appel(post(URL + "/{id}/reception", v.getId()), Map.of("quantite", quantite, "reference", "BL-" + quantite), "GESTIONNAIRE_STOCK");
    }

    private ResultActions ajustement(VarianteProduit v, int variation, String motif) throws Exception {
        return appel(post(URL + "/{id}/ajustement", v.getId()), Map.of("variation", variation, "motif", motif), "GESTIONNAIRE_STOCK");
    }

    private ResultActions inventaire(VarianteProduit v, int compte) throws Exception {
        return appel(post(URL + "/{id}/inventaire", v.getId()), Map.of("quantiteComptee", compte), "GESTIONNAIRE_STOCK");
    }

    /** Une commande à la livraison réserve {@code quantite} unités (total = 100 000 × quantité + 2 000 de livraison). */
    private void commander(VarianteProduit v, int quantite) throws Exception {
        String jeton = panierAvec(v, quantite);
        String tel = "77%07d".formatted(COMPTEUR.incrementAndGet() % 10_000_000);
        commander(jeton, null, cle(), requete(tel, "A_LA_LIVRAISON", 100_000L * quantite + 2_000)).andExpect(status().isCreated());
    }

    private long mouvements(VarianteProduit v, String type) {
        return jdbc.sql("select count(*) from mouvement_stock where variante_id = :v and type = :t").param("v", v.getId())
                .param("t", type).query(Long.class).single();
    }

    @SafeVarargs
    private static <T> List<T> enParallele(Callable<T>... actions) throws Exception {
        ExecutorService executeur = Executors.newFixedThreadPool(actions.length);
        CountDownLatch depart = new CountDownLatch(1);
        try {
            List<Future<T>> futurs = java.util.Arrays.stream(actions).map(action -> executeur.submit(() -> {
                depart.await();
                return action.call();
            })).toList();
            depart.countDown();
            List<T> resultats = new ArrayList<>();
            for (Future<T> futur : futurs) {
                resultats.add(futur.get());
            }
            return resultats;
        } finally {
            executeur.shutdownNow();
        }
    }

    // ------------------------------------------------------------------------------------------ tests

    @Test
    void uneReceptionAugmenteLeStockEtLaisseUnMouvementJournalise() throws Exception {
        VarianteProduit v = variante(100_000, 4);

        reception(v, 6).andExpect(status().isOk()).andExpect(jsonPath("$.enregistre").value(true))
                .andExpect(jsonPath("$.variation").value(6)).andExpect(jsonPath("$.ligne.stock").value(10));
        assertThat(stock(v)).isEqualTo(10);
        assertThat(stockTotalProduit(v)).isEqualTo(10);
        assertThat(jdbc.sql("select quantite, stock_apres, motif, auteur from mouvement_stock where variante_id = :v and type = 'ENTREE'")
                .param("v", v.getId()).query((rs, i) -> rs.getInt(1) + "|" + rs.getInt(2) + "|" + rs.getString(3) + "|" + rs.getString(4)).single())
                .startsWith("6|10|Réception : BL-6|");
        assertThat(jdbc.sql("select count(*) from journal_administration where action = 'STOCK_RECEPTION' and entite_id = :i")
                .param("i", String.valueOf(v.getId())).query(Long.class).single()).isEqualTo(1);

        // Quantité nulle, négative ou démesurée : refusée sans toucher au stock
        for (int invalide : new int[] {0, -3, 100_001}) {
            reception(v, invalide).andExpect(status().isBadRequest());
        }
        assertThat(stock(v)).isEqualTo(10);
    }

    @Test
    void lesRolesDuStockSontRespectes() throws Exception {
        VarianteProduit v = variante(100_000, 4);
        appel(get(URL), null, "SERVICE_CLIENT").andExpect(status().isForbidden());
        appel(post(URL + "/{id}/reception", v.getId()), Map.of("quantite", 1), "SERVICE_CLIENT").andExpect(status().isForbidden());
        appel(get(URL), null, "GESTIONNAIRE_STOCK").andExpect(status().isOk());
        appel(get(URL), null, "ADMIN").andExpect(status().isOk());
        mockMvc.perform(get(URL)).andExpect(status().isUnauthorized());
        assertThat(stock(v)).isEqualTo(4);
    }

    @Test
    void unAjustementExigeUnMotifEtNeRendJamaisLeStockNegatif() throws Exception {
        VarianteProduit v = variante(100_000, 3);

        appel(post(URL + "/{id}/ajustement", v.getId()), Map.of("variation", -1), "ADMIN").andExpect(status().isBadRequest());
        appel(post(URL + "/{id}/ajustement", v.getId()), Map.of("variation", -1, "motif", "  "), "ADMIN").andExpect(status().isBadRequest());
        ajustement(v, 0, "rien du tout").andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("VARIATION_NULLE"));
        ajustement(v, -4, "casse constatée").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STOCK_INSUFFISANT"));
        assertThat(stock(v)).isEqualTo(3);
        assertThat(mouvements(v, "AJUSTEMENT")).isZero();

        ajustement(v, -2, "écran cassé au déballage").andExpect(status().isOk()).andExpect(jsonPath("$.ligne.stock").value(1));
        ajustement(v, 1, "retrouvé en rayon").andExpect(status().isOk()).andExpect(jsonPath("$.ligne.stock").value(2));
        assertThat(mouvements(v, "AJUSTEMENT")).isEqualTo(2);
        assertThat(jdbc.sql("select motif from mouvement_stock where variante_id = :v and quantite = -2").param("v", v.getId())
                .query(String.class).single()).isEqualTo("Ajustement : écran cassé au déballage");
    }

    @Test
    void lInventaireCalculeLEcartNetDesReservationsEnCours() throws Exception {
        VarianteProduit v = variante(100_000, 10);
        commander(v, 2); // 2 réservées : stock vendable 8, mais 10 sur l'étagère tant que rien n'est expédié
        assertThat(stock(v)).isEqualTo(8);

        appel(get(URL + "/{id}", v.getId()), null, "ADMIN").andExpect(jsonPath("$.stock").value(8))
                .andExpect(jsonPath("$.reserve").value(2)).andExpect(jsonPath("$.physique").value(10));

        // 10 comptés = 8 vendables + 2 réservées : aucun écart, aucun mouvement
        inventaire(v, 10).andExpect(status().isOk()).andExpect(jsonPath("$.enregistre").value(false)).andExpect(jsonPath("$.variation").value(0));
        assertThat(mouvements(v, "AJUSTEMENT")).isZero();

        // 9 comptés : il en manque 1 sur l'étagère → vendable 7
        inventaire(v, 9).andExpect(status().isOk()).andExpect(jsonPath("$.enregistre").value(true))
                .andExpect(jsonPath("$.variation").value(-1)).andExpect(jsonPath("$.ligne.stock").value(7));
        assertThat(jdbc.sql("select motif from mouvement_stock where variante_id = :v and type = 'AJUSTEMENT'").param("v", v.getId())
                .query(String.class).single()).contains("Inventaire : compté 9, réservé 2, stock 8");

        // 14 comptés : 4 de plus que prévu → vendable 12
        inventaire(v, 14).andExpect(jsonPath("$.variation").value(5)).andExpect(jsonPath("$.ligne.stock").value(12));

        // Moins que les articles déjà réservés : impossible, on demande de recompter
        inventaire(v, 1).andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("COMPTAGE_INFERIEUR_AU_RESERVE"));
        assertThat(stock(v)).isEqualTo(12);
        appel(post(URL + "/{id}/inventaire", v.getId()), Map.of("quantiteComptee", -1), "ADMIN").andExpect(status().isBadRequest());
    }

    @Test
    void desAjustementsSimultanesNeDepassentJamaisLeStock() throws Exception {
        VarianteProduit v = variante(100_000, 3);
        List<Integer> statuts = enParallele(
                () -> ajustement(v, -1, "sortie test 1").andReturn().getResponse().getStatus(),
                () -> ajustement(v, -1, "sortie test 2").andReturn().getResponse().getStatus(),
                () -> ajustement(v, -1, "sortie test 3").andReturn().getResponse().getStatus(),
                () -> ajustement(v, -1, "sortie test 4").andReturn().getResponse().getStatus(),
                () -> ajustement(v, -1, "sortie test 5").andReturn().getResponse().getStatus());

        assertThat(statuts.stream().filter(s -> s == 200).count()).isEqualTo(3);
        assertThat(statuts.stream().filter(s -> s == 409).count()).isEqualTo(2);
        assertThat(stock(v)).isZero();
        assertThat(mouvements(v, "AJUSTEMENT")).isEqualTo(3);
    }

    @Test
    void unAjustementEtUneReservationDeCommandeNeSEcrasentPas() throws Exception {
        VarianteProduit v = variante(100_000, 3);
        String jeton = panierAvec(v, 3);
        String tel = "77%07d".formatted(COMPTEUR.incrementAndGet() % 10_000_000);

        List<Integer> statuts = enParallele(
                () -> commander(jeton, null, cle(), requete(tel, "A_LA_LIVRAISON", 302_000)).andReturn().getResponse().getStatus(),
                () -> ajustement(v, -1, "casse pendant la commande").andReturn().getResponse().getStatus());

        // Une seule des deux opérations peut gagner la dernière unité ; jamais de stock négatif ni de perte de mise à jour
        boolean commandePassee = statuts.get(0) == 201;
        boolean ajustementPasse = statuts.get(1) == 200;
        assertThat(commandePassee ^ ajustementPasse).isTrue();
        int attendu = 3 - (commandePassee ? 3 : 0) - (ajustementPasse ? 1 : 0);
        assertThat(attendu).isGreaterThanOrEqualTo(0);
        assertThat(stock(v)).isEqualTo(attendu);
        assertThat(jdbc.sql("select coalesce(sum(quantite), 0) from mouvement_stock where variante_id = :v").param("v", v.getId())
                .query(Integer.class).single()).isEqualTo(attendu - 3);
    }

    @Test
    void laListeDesStocksFaiblesEtLaRechercheParCode() throws Exception {
        VarianteProduit rupture = variante(100_000, 0);
        VarianteProduit faible = variante(100_000, 2); // seuil par défaut : 2
        VarianteProduit normal = variante(100_000, 50);
        String gtin = "6" + "%012d".formatted(COMPTEUR.incrementAndGet() % 1_000_000_000_000L);
        jdbc.sql("update produit set gtin = :g where id = (select produit_id from variante_produit where id = :v)")
                .param("g", gtin).param("v", faible.getId()).update();

        JsonNode faibles = corps(appel(get(URL).param("filtre", "faible").param("taille", "100"), null, "GESTIONNAIRE_STOCK").andExpect(status().isOk()));
        // Appartenance vérifiée variante par variante (recherche par SKU) : la première page peut être remplie par les
        // ruptures laissées par d'autres tests, selon l'ordre d'exécution
        assertThat(totalFiltre("faible", rupture)).isEqualTo(1);
        assertThat(totalFiltre("faible", faible)).isEqualTo(1);
        assertThat(totalFiltre("faible", normal)).isZero();
        assertThat(faibles.get("enRupture").asLong()).isGreaterThanOrEqualTo(1);
        assertThat(faibles.get("stockFaible").asLong()).isGreaterThanOrEqualTo(1);
        // Les ruptures d'abord
        assertThat(faibles.get("lignes").get(0).get("etat").asString()).isEqualTo("RUPTURE");

        assertThat(totalFiltre("rupture", rupture)).isEqualTo(1);
        assertThat(totalFiltre("rupture", faible)).isZero();
        appel(get(URL).param("filtre", "n_importe_quoi"), null, "ADMIN").andExpect(status().isUnprocessableContent());

        // Lecture d'un code-barres (GTIN) ou d'un SKU, sans tenir compte de la casse
        appel(get(URL + "/code/{code}", gtin), null, "GESTIONNAIRE_STOCK").andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].varianteId").value(faible.getId()))
                .andExpect(jsonPath("$[0].etat").value("FAIBLE"));
        appel(get(URL + "/code/{code}", faible.getSku().toLowerCase()), null, "ADMIN").andExpect(jsonPath("$[0].varianteId").value(faible.getId()));
        appel(get(URL + "/code/{code}", "0000000000000"), null, "ADMIN").andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));

        // Recherche texte par SKU
        JsonNode trouve = corps(appel(get(URL).param("q", faible.getSku()), null, "ADMIN"));
        assertThat(trouve.get("total").asLong()).isEqualTo(1);
    }

    private long totalFiltre(String filtre, VarianteProduit variante) throws Exception {
        return corps(appel(get(URL).param("filtre", filtre).param("q", variante.getSku()), null, "ADMIN")
                .andExpect(status().isOk())).get("total").asLong();
    }

    @Test
    void leSeuilSeChangeEtDeplaceLEtat() throws Exception {
        VarianteProduit v = variante(100_000, 5);
        appel(get(URL + "/{id}", v.getId()), null, "ADMIN").andExpect(jsonPath("$.etat").value("NORMAL"));

        appel(put(URL + "/{id}/seuil", v.getId()), Map.of("seuilAlerte", 8), "GESTIONNAIRE_STOCK").andExpect(status().isOk())
                .andExpect(jsonPath("$.seuilAlerte").value(8)).andExpect(jsonPath("$.etat").value("FAIBLE"));
        appel(put(URL + "/{id}/seuil", v.getId()), Map.of("seuilAlerte", -1), "ADMIN").andExpect(status().isBadRequest());
        assertThat(jdbc.sql("select count(*) from journal_administration where action = 'STOCK_SEUIL' and entite_id = :i")
                .param("i", String.valueOf(v.getId())).query(Long.class).single()).isEqualTo(1);
        appel(put(URL + "/{id}/seuil", 999_999_999L), Map.of("seuilAlerte", 1), "ADMIN").andExpect(status().isNotFound());
    }

    @Test
    void lHistoriqueMontreLesMouvementsDuPlusRecentAuPlusAncien() throws Exception {
        VarianteProduit v = variante(100_000, 10);
        commander(v, 1);
        reception(v, 5).andExpect(status().isOk());
        ajustement(v, -2, "erreur de comptage").andExpect(status().isOk());

        JsonNode historique = corps(appel(get(URL + "/{id}/mouvements", v.getId()), null, "ADMIN").andExpect(status().isOk()));
        assertThat(historique.get("total").asLong()).isEqualTo(3);
        List<String> types = new ArrayList<>();
        historique.get("mouvements").forEach(m -> types.add(m.get("type").asString()));
        assertThat(types).containsExactly("AJUSTEMENT", "ENTREE", "SORTIE_VENTE");
        assertThat(historique.get("mouvements").get(2).get("commande").asString()).startsWith("CMD-");
        assertThat(historique.get("mouvements").get(0).get("stockApres").asInt()).isEqualTo(12);

        appel(get(URL + "/{id}/mouvements", v.getId()).param("taille", "2").param("page", "1"), null, "ADMIN")
                .andExpect(jsonPath("$.mouvements.length()").value(1));
        appel(get(URL + "/{id}/mouvements", 999_999_999L), null, "ADMIN").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value(containsString("Variante")));
    }
}
