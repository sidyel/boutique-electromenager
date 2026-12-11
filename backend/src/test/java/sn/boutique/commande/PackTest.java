package sn.boutique.commande;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import sn.boutique.compte.modele.Role;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.commande.facture.FactureDepot;
import sn.boutique.installation.modele.Prestation;
import sn.boutique.marketing.modele.TypeCodePromo;
import sn.boutique.pack.modele.Pack;
import tools.jackson.databind.JsonNode;

/** Packs de bout en bout : panier, commande ventilée, stock, facture, retour, codes promo, administration (E3). */
class PackTest extends CommandeTestBase {

    private static final AtomicLong COMPTEUR = new AtomicLong(System.nanoTime() % 1_000_000 + 4_000_000);

    @Autowired
    FactureDepot factures;

    private final List<Long> packs = new ArrayList<>();

    /** Les packs d'un test ne restent pas en vente : listes, sitemap, flux et alertes des autres tests n'en voient pas. */
    @AfterEach
    void retirerLesPacks() {
        packs.forEach(id -> jdbc.sql("update pack set actif = false where id = :i").param("i", id).update());
    }

    // ------------------------------------------------------------------ données

    private record Cuisine(Pack pack, VarianteProduit a, VarianteProduit b, Prestation prestation) {
    }

    /** 2 × A (100 000) + 1 × B (50 000) + 1 installation (30 000) = 280 000 achetés séparément. */
    private Cuisine cuisine(long prix) {
        VarianteProduit a = variante(100_000, 5);
        VarianteProduit b = variante(50_000, 10);
        Prestation prestation = enTransaction(e -> {
            Prestation p = new Prestation("K-" + Long.toString(COMPTEUR.incrementAndGet(), 36).toUpperCase(),
                    "Pose et mise en service", 30_000);
            p.setInclus("Raccordement et essai");
            p.setGarantieMois(6);
            e.persist(p);
            return p;
        });
        Pack pack = suivi(pack(prix, (e, k) -> {
            k.setDureeCreneaux(2);
            k.ajouter(e.getReference(VarianteProduit.class, a.getId()), 2);
            k.ajouter(e.getReference(VarianteProduit.class, b.getId()), 1);
            k.ajouter(e.getReference(Prestation.class, prestation.getId()), 1);
        }));
        jdbc.sql("update zone_livraison set installation_disponible = true, supplement_deplacement = 5000 where id = :z")
                .param("z", zoneId).update();
        jdbc.sql("update parametres_site set paiement_livraison_montant_max = 5000000 where id = 1").update();
        return new Cuisine(pack, a, b, prestation);
    }

    private Pack suivi(Pack pack) {
        packs.add(pack.getId());
        return pack;
    }

    private static String telephone() {
        return "78%07d".formatted(COMPTEUR.incrementAndGet() % 10_000_000);
    }

    private ResultActions ajouterPack(String jeton, Pack pack, int quantite) throws Exception {
        return envoyer(post("/api/panier/packs?zone=" + zoneId), jeton, null,
                "{\"packId\":%d,\"quantite\":%d}".formatted(pack.getId(), quantite));
    }

    private String panierDe(Pack pack, int quantite) throws Exception {
        return ajouterPack(null, pack, quantite).andExpect(status().isOk())
                .andReturn().getResponse().getCookie(COOKIE).getValue();
    }

    private JsonNode panier(String jeton) throws Exception {
        return corps(mockMvc.perform(get("/api/panier?zone=" + zoneId).cookie(new Cookie(COOKIE, jeton)))
                .andExpect(status().isOk()));
    }

    private String commander(String jeton) throws Exception {
        long total = panier(jeton).path("total").asLong();
        return corps(commander(jeton, null, cle(), requete(telephone(), "A_LA_LIVRAISON", total))
                .andExpect(status().isCreated())).path("numero").asString();
    }

    private long total(String numero) {
        return jdbc.sql("select total from commande where numero = :n").param("n", numero).query(Long.class).single();
    }

    private void livrer(String numero) throws Exception {
        String admin = acces(utilisateur(Role.ADMIN));
        envoyer(post("/api/admin/commandes/{n}/confirmer", numero), null, admin, null).andExpect(status().isOk());
        envoyer(post("/api/admin/commandes/{n}/livrer", numero), null, admin,
                "{\"montantRecu\":%d,\"moyen\":\"ESPECES\"}".formatted(total(numero))).andExpect(status().isOk());
    }

    private List<FactureDepot.LigneArchivee> lignesFacture(String numero) {
        long id = jdbc.sql("select id from commande where numero = :n").param("n", numero).query(Long.class).single();
        return factures.lignes(factures.trouverParCommande(id).orElseThrow().id());
    }

    // ------------------------------------------------------------------ panier, commande, stock

    @Test
    void leePackDevientDesLignesVentileesDontLaSommeEstSonPrixEtLeStockSuitChaqueComposant() throws Exception {
        Cuisine c = cuisine(240_001);
        String jeton = panierDe(c.pack(), 2);

        JsonNode panier = panier(jeton);
        assertThat(panier.path("nombreArticles").asInt()).isEqualTo(2);
        assertThat(panier.path("sousTotal").asLong()).isEqualTo(480_002);
        // Un seul déplacement par visite, et la livraison
        assertThat(panier.path("total").asLong()).isEqualTo(480_002 + 5_000 + 2_000);
        assertThat(panier.path("packs").get(0).path("economie").asLong()).isEqualTo(39_999);
        assertThat(panier.path("commandable").asBoolean()).isTrue();

        String numero = commander(jeton);

        assertThat(jdbc.sql("""
                        select sum(l.total_ligne) from ligne_commande l join commande c on c.id = l.commande_id
                         where c.numero = :n and l.pack_commande_id is not null""").param("n", numero)
                .query(Long.class).single()).isEqualTo(480_002);
        assertThat(jdbc.sql("""
                        select k.total from pack_commande k join commande c on c.id = k.commande_id where c.numero = :n""")
                .param("n", numero).query(Long.class).single()).isEqualTo(480_002);
        // Réservation par composant : 2 packs × 2 unités de A, 2 × 1 de B
        assertThat(stock(c.a())).isEqualTo(1);
        assertThat(stock(c.b())).isEqualTo(8);
        // Un seul rendez-vous, de la durée réglée sur le pack
        assertThat(jdbc.sql("""
                        select r.duree_creneaux from rendez_vous r join commande c on c.id = r.commande_id
                         where c.numero = :n""").param("n", numero).query(Integer.class).single()).isEqualTo(2);

        livrer(numero);
        List<FactureDepot.LigneArchivee> lignes = lignesFacture(numero);
        assertThat(lignes.stream().mapToLong(FactureDepot.LigneArchivee::totalTtc).sum()).isEqualTo(total(numero));
        assertThat(lignes.stream().filter(l -> l.groupe() != null)).hasSize(3)
                .allSatisfy(l -> assertThat(l.groupe()).isEqualTo("Pack : " + c.pack().getNom() + " (× 2)"));
    }

    @Test
    void leStockDuPackEstLeMinimumDeSesComposantsEtLaDemandeDUneMemeVarianteSAdditionne() throws Exception {
        Cuisine c = cuisine(240_000);
        // 5 unités de A, 2 par pack : au plus 2 packs
        JsonNode panier = corps(ajouterPack(null, c.pack(), 3).andExpect(status().isOk()));
        assertThat(panier.path("packs").get(0).path("quantite").asInt()).isEqualTo(2);
        assertThat(panier.path("avertissements")).hasSize(1);

        // 2 packs (4 unités de A) et 2 unités seules : une de trop
        String jeton = panierDe(c.pack(), 2);
        ajouterAuPanier(jeton, c.a(), 2).andExpect(status().isOk());
        JsonNode mixte = panier(jeton);
        assertThat(mixte.path("commandable").asBoolean()).isFalse();
        assertThat(mixte.path("packs").get(0).path("probleme").asString()).isEqualTo("QUANTITE_TROP_ELEVEE");

        jdbc.sql("update variante_produit set actif = false where id = :i").param("i", c.b().getId()).update();
        assertThat(panier(jeton).path("packs").get(0).path("probleme").asString()).isEqualTo("INDISPONIBLE");
        ajouterPack(null, c.pack(), 1).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PACK_INDISPONIBLE"));
    }

    @Test
    void uneZoneSansInstallationBloqueLaCommandeDunPackInstalle() throws Exception {
        Cuisine c = cuisine(240_000);
        jdbc.sql("update zone_livraison set installation_disponible = false where id = :z").param("z", zoneId).update();
        String jeton = panierDe(c.pack(), 1);

        JsonNode panier = panier(jeton);
        assertThat(panier.path("installationIndisponible").asBoolean()).isTrue();
        assertThat(panier.path("commandable").asBoolean()).isFalse();
        commander(jeton, null, cle(), requete(telephone(), "A_LA_LIVRAISON", panier.path("total").asLong()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INSTALLATION_NON_DISPONIBLE_ZONE"));
    }

    // ------------------------------------------------------------------ retour

    @Test
    void leRetourDUnComposantRembourseSonPrixVentileSansRembourserLInstallation() throws Exception {
        Cuisine c = cuisine(240_001);
        String numero = commander(panierDe(c.pack(), 1));
        livrer(numero);
        FactureDepot.LigneArchivee ligneB = lignesFacture(numero).stream()
                .filter(l -> c.b().getSku().equals(l.sku())).findFirst().orElseThrow();
        // 240 001 × 50 000 / 280 000, arrondi à l'inférieur
        assertThat(ligneB.totalTtc()).isEqualTo(42_857);
        int stockAvant = stock(c.b());

        envoyer(post("/api/admin/commandes/{n}/retour-client", numero), null, acces(utilisateur(Role.ADMIN)),
                "{\"motif\":\"Appareil abîmé\",\"lignes\":[{\"rang\":%d,\"quantite\":1}]}".formatted(ligneB.rang()))
                .andExpect(status().isCreated());

        assertThat(jdbc.sql("""
                        select a.total_ttc from avoir a join facture f on f.id = a.facture_id
                          join commande c on c.id = f.commande_id where c.numero = :n""").param("n", numero)
                .query(Long.class).single()).isEqualTo(42_857);
        assertThat(stock(c.b())).isEqualTo(stockAvant + 1);
        assertThat(stock(c.a())).isEqualTo(3);
    }

    // ------------------------------------------------------------------ codes promo

    @Test
    void unCodeNeSAppliquePasAuxPacksSaufSIlLesAutorise() throws Exception {
        Cuisine c = cuisine(240_000);
        VarianteProduit seul = variante(10_000, 5);
        String refuse = code(TypeCodePromo.POURCENTAGE, 10, k -> { });
        String autorise = code(TypeCodePromo.POURCENTAGE, 10, k -> k.setAutorisePacks(true));

        String jeton = panierDe(c.pack(), 1);
        envoyer(put("/api/panier/code-promo?zone=" + zoneId), jeton, null, "{\"code\":\"%s\"}".formatted(refuse))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.codePromo.valide").value(false))
                .andExpect(jsonPath("$.codePromo.message").value("Ce code ne s'applique pas aux packs."));

        // Avec un article seul, la remise ne porte que sur lui
        ajouterAuPanier(jeton, seul, 1).andExpect(status().isOk());
        assertThat(panier(jeton).path("remise").asLong()).isEqualTo(1_000);
        String numero = commander(jeton);
        livrer(numero);
        assertThat(lignesFacture(numero)).filteredOn(l -> l.groupe() != null)
                .allSatisfy(l -> assertThat(l.remiseTtc()).isZero());

        String second = panierDe(c.pack(), 1);
        envoyer(put("/api/panier/code-promo?zone=" + zoneId), second, null, "{\"code\":\"%s\"}".formatted(autorise))
                .andExpect(status().isOk()).andExpect(jsonPath("$.remise").value(24_000));
        String avecRemise = commander(second);
        livrer(avecRemise);
        assertThat(lignesFacture(avecRemise).stream().filter(l -> l.groupe() != null)
                .mapToLong(FactureDepot.LigneArchivee::remiseTtc).sum()).isEqualTo(24_000);
    }

    // ------------------------------------------------------------------ économie et pages publiques

    @Test
    void uneEconomieNulleDisparaitDeLaFicheEtAlerteLAdministration() throws Exception {
        Cuisine c = cuisine(240_000);
        String admin = acces(utilisateur(Role.ADMIN));
        mockMvc.perform(get("/api/packs/" + c.pack().getSlug())).andExpect(status().isOk())
                .andExpect(jsonPath("$.economie").value(40_000)).andExpect(jsonPath("$.prixSepare").value(280_000));
        assertThat(alertes(admin)).isZero();

        jdbc.sql("update variante_produit set prix = 80000 where id = :i").param("i", c.a().getId()).update();

        mockMvc.perform(get("/api/packs/" + c.pack().getSlug())).andExpect(status().isOk())
                .andExpect(jsonPath("$.economie").doesNotExist()).andExpect(jsonPath("$.prixSepare").doesNotExist());
        assertThat(alertes(admin)).isEqualTo(1);
    }

    private long alertes(String admin) throws Exception {
        for (JsonNode action : corps(envoyer(get("/api/admin/tableau-de-bord/actions"), null, admin, null)
                .andExpect(status().isOk())).path("actions")) {
            if ("PACKS_SANS_ECONOMIE".equals(action.path("code").asString())) {
                return action.path("nombre").asLong();
            }
        }
        return 0;
    }

    @Test
    void unPackHorsDeSesDatesEstIntrouvable() throws Exception {
        Cuisine c = cuisine(240_000);
        jdbc.sql("update pack set date_fin = :f where id = :i")
                .param("f", java.sql.Timestamp.from(horloge.instant().minusSeconds(60))).param("i", c.pack().getId()).update();

        mockMvc.perform(get("/api/packs/" + c.pack().getSlug())).andExpect(status().isNotFound());
        ajouterPack(null, c.pack(), 1).andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------------ administration

    private String corpsPack(String nom, String sku, long prix, boolean actif, long varianteId, Long version) {
        return """
                {"nom":"%s","sku":"%s","prix":%d,"actif":%s,"dureeCreneaux":1,
                 "elements":[{"varianteId":%d,"quantite":2}],"version":%s}
                """.formatted(nom, sku, prix, actif, varianteId, version);
    }

    @Test
    void lAdministrationPrevisualiseTraceLaDesactivationEtRefuseDeSupprimerUnPackVendu() throws Exception {
        String admin = acces(utilisateur(Role.ADMIN));
        VarianteProduit variante = variante(60_000, 9);
        String nom = "Pack duo " + COMPTEUR.incrementAndGet();
        String sku = "PK-" + COMPTEUR.incrementAndGet();

        envoyer(post("/api/admin/packs/apercu"), null, admin,
                "{\"prix\":100001,\"elements\":[{\"varianteId\":%d,\"quantite\":2}]}".formatted(variante.getId()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.prixSepare").value(120_000))
                .andExpect(jsonPath("$.economie").value(19_999)).andExpect(jsonPath("$.lignes.length()").value(2));
        // La référence d'une variante n'est pas disponible pour un pack
        envoyer(post("/api/admin/packs"), null, admin,
                corpsPack(nom, variante.getSku(), 100_000, true, variante.getId(), null))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SKU_DEJA_UTILISE"));

        JsonNode cree = corps(envoyer(post("/api/admin/packs"), null, admin,
                corpsPack(nom, sku, 100_000, true, variante.getId(), null)).andExpect(status().isCreated()));
        long id = cree.path("id").asLong();
        packs.add(id);
        String ancien = cree.path("slug").asString();

        String renomme = corpsPack(nom, sku, 100_000, true, variante.getId(), cree.path("version").asLong())
                .replaceFirst("\\{", "{\"slug\":\"" + ancien + "-neuf\",");
        JsonNode modifie = corps(envoyer(put("/api/admin/packs/" + id), null, admin, renomme).andExpect(status().isOk()));
        mockMvc.perform(get("/api/redirections").param("chemin", "/pack/" + ancien)).andExpect(status().isOk())
                .andExpect(jsonPath("$.destination").value("/pack/" + ancien + "-neuf"));

        Pack pack = enTransaction(e -> e.find(Pack.class, id));
        jdbc.sql("update zone_livraison set installation_disponible = true where id = :z").param("z", zoneId).update();
        commander(panierDe(pack, 1));
        envoyer(delete("/api/admin/packs/" + id), null, admin, null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PACK_VENDU"));
        // Le produit d'un pack ne se supprime pas
        envoyer(delete("/api/admin/produits/" + variante.getProduit().getId()), null, admin, null)
                .andExpect(status().isConflict());

        envoyer(put("/api/admin/packs/" + id), null, admin,
                corpsPack(nom, sku, 100_000, false, variante.getId(), modifie.path("version").asLong()))
                .andExpect(status().isOk());
        assertThat(jdbc.sql("select count(*) from journal_administration where action = 'PACK_DESACTIVE' and entite_id = :e")
                .param("e", String.valueOf(id)).query(Long.class).single()).isEqualTo(1);
        mockMvc.perform(get("/api/packs/" + ancien + "-neuf")).andExpect(status().isNotFound());
    }
}
