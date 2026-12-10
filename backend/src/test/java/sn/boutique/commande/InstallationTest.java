package sn.boutique.commande;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.commande.facture.FactureDepot;
import sn.boutique.commande.facture.FactureDepot.LigneArchivee;
import sn.boutique.commande.facture.FactureDepot.TypeLigne;
import sn.boutique.compte.modele.Role;
import sn.boutique.installation.modele.Prestation;
import sn.boutique.marketing.modele.TypeCodePromo;
import tools.jackson.databind.JsonNode;

/**
 * Installation (E2a) : catalogue des prestations, case « Ajouter l'installation », installation obligatoire, zone sans
 * installation, lignes de commande liées au produit, déplacement facturé une fois par visite, prix figés, plafond du
 * paiement à la livraison sur le total tous types.
 */
class InstallationTest extends CommandeTestBase {

    private static final AtomicLong COMPTEUR = new AtomicLong(System.nanoTime() % 1_000_000 + 9_000_000);

    @Autowired
    FactureDepot factures;

    private static String telephone() {
        return "78%07d".formatted(COMPTEUR.incrementAndGet() % 10_000_000);
    }

    // ------------------------------------------------------------------ données

    private Prestation prestation(long prix) {
        return enTransaction(e -> {
            Prestation p = new Prestation("T-" + Long.toString(COMPTEUR.incrementAndGet(), 36).toUpperCase(),
                    "Installation split test", prix);
            p.setInclus("3 m de liaison, support mural, mise en service");
            p.setGarantieMois(12);
            e.persist(p);
            return p;
        });
    }

    private void relier(VarianteProduit variante, Prestation prestation, boolean obligatoire) {
        jdbc.sql("update produit set prestation_id = :p, installation_obligatoire = :o where id = :id")
                .param("p", prestation.getId()).param("o", obligatoire)
                .param("id", variante.getProduit().getId()).update();
    }

    /** La zone du test propose (ou non) l'installation, avec un supplément de déplacement. */
    private void zone(boolean installation, long deplacement) {
        jdbc.sql("update zone_livraison set installation_disponible = :i, supplement_deplacement = :d where id = :z")
                .param("i", installation).param("d", deplacement).param("z", zoneId).update();
    }

    private void plafondLivraison(long montant) {
        jdbc.sql("update parametres_site set paiement_livraison_montant_max = :m where id = 1").param("m", montant).update();
    }

    private ResultActions ajouter(String jeton, VarianteProduit variante, int quantite, boolean installation)
            throws Exception {
        return envoyer(post("/api/panier/lignes?zone=" + zoneId), jeton, null,
                "{\"varianteId\":%d,\"quantite\":%d,\"avecInstallation\":%s}".formatted(variante.getId(), quantite, installation));
    }

    private JsonNode panier(String jeton) throws Exception {
        return corps(mockMvc.perform(get("/api/panier?zone=" + zoneId)
                .cookie(new jakarta.servlet.http.Cookie(COOKIE, jeton))).andExpect(status().isOk()));
    }

    private String jeton(ResultActions r) {
        return r.andReturn().getResponse().getCookie(COOKIE).getValue();
    }

    private ResultActions commander(String jeton, long total) throws Exception {
        return commander(jeton, null, cle(), requete(telephone(), "A_LA_LIVRAISON", total));
    }

    private String numero(ResultActions r) throws Exception {
        return corps(r.andExpect(status().isCreated())).path("numero").asString();
    }

    private long idCommande(String numero) {
        return jdbc.sql("select id from commande where numero = :n").param("n", numero).query(Long.class).single();
    }

    // ------------------------------------------------------------------ catalogue (administration)

    @Test
    void lAdministrationGereLesPrestationsEtLeServiceClientNyAPasAcces() throws Exception {
        String admin = acces(utilisateur(Role.ADMIN));
        String code = "ADM-" + COMPTEUR.incrementAndGet();
        String corps = """
                {"code":"%s","nom":"Installation cassette","description":"Pose au plafond","inclus":"Liaison 5 m",
                 "prix":150000,"dureeCreneaux":2,"garantieMois":12,"actif":true,"categorieIds":[]}
                """.formatted(code);
        JsonNode creee = corps(envoyer(post("/api/admin/prestations"), null, admin, corps).andExpect(status().isCreated()));
        long id = creee.path("id").asLong();
        assertThat(creee.path("dureeCreneaux").asInt()).isEqualTo(2);

        envoyer(post("/api/admin/prestations"), null, admin, corps).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRESTATION_EXISTANTE"));
        // Modification avec une mauvaise version : refusée, rien n'est écrasé
        String corpsPrix = """
                {"code":"%s","nom":"Installation cassette","inclus":"Liaison 5 m","prix":160000,"dureeCreneaux":2,
                 "garantieMois":12,"actif":true,"categorieIds":[],"version":%d}
                """;
        envoyer(put("/api/admin/prestations/" + id), null, admin, corpsPrix.formatted(code, 99))
                .andExpect(status().isConflict());
        JsonNode modifiee = corps(envoyer(put("/api/admin/prestations/" + id), null, admin,
                corpsPrix.formatted(code, creee.path("version").asLong())).andExpect(status().isOk()));
        assertThat(modifiee.path("prix").asLong()).isEqualTo(160_000);

        String serviceClient = acces(utilisateur(Role.SERVICE_CLIENT));
        envoyer(get("/api/admin/prestations"), null, serviceClient, null).andExpect(status().isForbidden());
        envoyer(get("/api/admin/supplements"), null, serviceClient, null).andExpect(status().isForbidden());

        envoyer(delete("/api/admin/prestations/" + id), null, admin, null).andExpect(status().isNoContent());
    }

    @Test
    void uneInstallationObligatoireOuDejaVendueNePeutNiSeDesactiverNiSeSupprimer() throws Exception {
        String admin = acces(utilisateur(Role.ADMIN));
        Prestation prestation = prestation(50_000);
        VarianteProduit variante = variante(300_000, 5);
        relier(variante, prestation, true);

        envoyer(put("/api/admin/prestations/" + prestation.getId()), null, admin, """
                {"code":"%s","nom":"X","prix":50000,"dureeCreneaux":1,"garantieMois":12,"actif":false,"version":0}
                """.formatted(prestation.getCode())).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRESTATION_OBLIGATOIRE"));
        envoyer(delete("/api/admin/prestations/" + prestation.getId()), null, admin, null)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PRESTATION_UTILISEE"));
    }

    // ------------------------------------------------------------------ journal d'audit

    private String journal(String action, Object entite) {
        return jdbc.sql("select coalesce(avant::text, 'null') || ' => ' || coalesce(apres::text, 'null') from journal_administration "
                + "where action = :a and entite_id = :e order by id desc limit 1").param("a", action)
                .param("e", String.valueOf(entite)).query(String.class).single();
    }

    @Test
    void lesPrestationsLesSupplementsEtLesReglagesDInstallationDesZonesSontTracesAvantApres() throws Exception {
        String admin = acces(utilisateur(Role.ADMIN));
        String code = "AUD-" + COMPTEUR.incrementAndGet();
        String modele = """
                {"code":"%s","nom":"Installation audit","inclus":"Liaison 3 m","prix":%d,"dureeCreneaux":1,
                 "garantieMois":12,"actif":%s,"categorieIds":[]%s}
                """;
        JsonNode creee = corps(envoyer(post("/api/admin/prestations"), null, admin, modele.formatted(code, 45_000, true, ""))
                .andExpect(status().isCreated()));
        long id = creee.path("id").asLong();
        assertThat(journal("PRESTATION_CREEE", id)).startsWith("null => ").contains("45000");

        long version = creee.path("version").asLong();
        JsonNode modifiee = corps(envoyer(put("/api/admin/prestations/" + id), null, admin,
                modele.formatted(code, 50_000, true, ",\"version\":" + version)).andExpect(status().isOk()));
        assertThat(journal("PRESTATION_MODIFIEE", id)).contains("45000").contains("50000");

        envoyer(put("/api/admin/prestations/" + id), null, admin,
                modele.formatted(code, 50_000, false, ",\"version\":" + modifiee.path("version").asLong()))
                .andExpect(status().isOk());
        assertThat(journal("PRESTATION_DESACTIVEE", id)).contains("\"actif\": true").contains("\"actif\": false");

        String codeS = "SUP-" + COMPTEUR.incrementAndGet();
        String modeleS = """
                {"code":"%s","nom":"Mètre en plus","unite":"mètre","prix":%d,"actif":%s%s}
                """;
        JsonNode supplement = corps(envoyer(post("/api/admin/supplements"), null, admin, modeleS.formatted(codeS, 8_000, true, ""))
                .andExpect(status().isCreated()));
        long idS = supplement.path("id").asLong();
        assertThat(journal("SUPPLEMENT_CREE", idS)).contains("8000");
        JsonNode s2 = corps(envoyer(put("/api/admin/supplements/" + idS), null, admin,
                modeleS.formatted(codeS, 9_000, true, ",\"version\":" + supplement.path("version").asLong())).andExpect(status().isOk()));
        assertThat(journal("SUPPLEMENT_MODIFIE", idS)).contains("8000").contains("9000");
        envoyer(put("/api/admin/supplements/" + idS), null, admin,
                modeleS.formatted(codeS, 9_000, false, ",\"version\":" + s2.path("version").asLong())).andExpect(status().isOk());
        assertThat(journal("SUPPLEMENT_DESACTIVEE", idS)).contains("\"actif\": false");

        // Réglages d'installation d'une zone : avant et après
        JsonNode zone = corps(envoyer(post("/api/admin/zones-livraison"), null, admin, """
                {"nom":"%s","villesQuartiers":["Pikine"],"tarif":3000,"delaiJours":1,"actif":true,"installationDisponible":false,
                 "delaiInstallationJours":2,"capaciteCreneau":2,"supplementDeplacement":0}
                """.formatted("Zone audit " + COMPTEUR.incrementAndGet())).andExpect(status().isCreated()));
        envoyer(put("/api/admin/zones-livraison/" + zone.path("id").asLong()), null, admin, """
                {"nom":"%s","villesQuartiers":["Pikine"],"tarif":3000,"delaiJours":1,"actif":true,"installationDisponible":true,
                 "delaiInstallationJours":4,"capaciteCreneau":3,"supplementDeplacement":7000,"version":%d}
                """.formatted(zone.path("nom").asString(), zone.path("version").asLong())).andExpect(status().isOk());
        String trace = journal("ZONE_LIVRAISON_MODIFIEE", zone.path("id").asLong());
        assertThat(trace).contains("\"installationDisponible\": false").contains("\"installationDisponible\": true")
                .contains("\"supplementDeplacement\": 0").contains("\"supplementDeplacement\": 7000");
    }

    // ------------------------------------------------------------------ suppression d'un service déjà vendu

    @Test
    void uneSuppressionDUnServiceDejaVenduEstRefuseeEtProposeLaDesactivation() throws Exception {
        String admin = acces(utilisateur(Role.ADMIN));
        zone(true, 0);
        plafondLivraison(5_000_000);
        Prestation prestation = prestation(45_000);
        VarianteProduit variante = variante(300_000, 10);
        relier(variante, prestation, false);
        String jeton = jeton(ajouter(null, variante, 1, true));
        String numero = numero(commander(jeton, panier(jeton).path("total").asLong()));

        // Prestation vendue : refus clair, rien n'est supprimé
        jdbc.sql("update produit set prestation_id = null where id = :id").param("id", variante.getProduit().getId()).update();
        envoyer(delete("/api/admin/prestations/" + prestation.getId()), null, admin, null)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PRESTATION_UTILISEE"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("Désactivez-la")));
        assertThat(jdbc.sql("select count(*) from prestation where id = :i").param("i", prestation.getId())
                .query(Long.class).single()).isEqualTo(1);

        // Désactivée, elle reste lisible sur la commande
        JsonNode ligne = corps(envoyer(get("/api/admin/prestations"), null, admin, null)).findValues("id").stream()
                .filter(n -> n.asLong() == prestation.getId()).findFirst().map(n -> n).orElseThrow();
        assertThat(ligne.asLong()).isEqualTo(prestation.getId());

        // Supplément facturé : refus ; jamais vendu : suppression possible
        String code = "SUP-" + COMPTEUR.incrementAndGet();
        long vendu = corps(envoyer(post("/api/admin/supplements"), null, admin,
                "{\"code\":\"%s\",\"nom\":\"Mètre en plus\",\"unite\":\"mètre\",\"prix\":8000,\"actif\":true}".formatted(code))
                .andExpect(status().isCreated())).path("id").asLong();
        long libre = corps(envoyer(post("/api/admin/supplements"), null, admin,
                "{\"code\":\"%s-B\",\"nom\":\"Support\",\"unite\":\"support\",\"prix\":25000,\"actif\":true}".formatted(code))
                .andExpect(status().isCreated())).path("id").asLong();
        jdbc.sql("""
                insert into ligne_commande (commande_id, type, ligne_liee_id, nom_produit, sku, libelle_variante, prix_unitaire,
                                            quantite, total_ligne, supplement_id)
                select c.id, 'SUPPLEMENT', (select id from ligne_commande where commande_id = c.id and type = 'PRODUIT'),
                       'Mètre en plus', :code, '', 8000, 1, 8000, :s from commande c where c.numero = :n
                """).param("code", code).param("s", vendu).param("n", numero).update();

        envoyer(delete("/api/admin/supplements/" + vendu), null, admin, null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUPPLEMENT_UTILISE"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("Désactivez-le")));
        envoyer(delete("/api/admin/supplements/" + libre), null, admin, null).andExpect(status().isNoContent());
        assertThat(jdbc.sql("select count(*) from supplement where id in (:a, :b)").param("a", vendu).param("b", libre)
                .query(Long.class).single()).isEqualTo(1);
    }

    // ------------------------------------------------------------------ fiche et panier

    @Test
    void laFicheProduitAnnonceLInstallationAvecCeQuiEstInclus() throws Exception {
        Prestation prestation = prestation(45_000);
        VarianteProduit variante = variante(300_000, 5);
        relier(variante, prestation, false);
        JsonNode fiche = corps(mockMvc.perform(get("/api/produits/" + variante.getProduit().getSlug()))
                .andExpect(status().isOk()));
        assertThat(fiche.path("installation").path("prix").asLong()).isEqualTo(45_000);
        assertThat(fiche.path("installation").path("inclus").asString()).contains("support mural");
        assertThat(fiche.path("installation").path("obligatoire").asBoolean()).isFalse();
        // Un produit sans prestation n'annonce rien
        VarianteProduit autre = variante(10_000, 5);
        assertThat(corps(mockMvc.perform(get("/api/produits/" + autre.getProduit().getSlug())))
                .path("installation").isNull()).isTrue();
    }

    @Test
    void lInstallationSuitLaQuantiteNEstPasRemiseParUnCodePromoEtSeCocheOuSeDecoche() throws Exception {
        zone(true, 0);
        Prestation prestation = prestation(45_000);
        VarianteProduit variante = variante(300_000, 10);
        relier(variante, prestation, false);
        String code = code(TypeCodePromo.POURCENTAGE, 10, c -> { });

        String jeton = jeton(ajouter(null, variante, 2, true));
        JsonNode p = panier(jeton);
        assertThat(p.path("installation").asLong()).as("45 000 × 2 appareils").isEqualTo(90_000);
        assertThat(p.path("lignes").get(0).path("installation").path("choisie").asBoolean()).isTrue();
        assertThat(p.path("total").asLong()).isEqualTo(600_000 + 90_000 + 2_000);

        envoyer(put("/api/panier/code-promo?zone=" + zoneId), jeton, null, "{\"code\":\"%s\"}".formatted(code))
                .andExpect(status().isOk());
        p = panier(jeton);
        assertThat(p.path("remise").asLong()).as("10 % des produits seulement").isEqualTo(60_000);
        assertThat(p.path("total").asLong()).isEqualTo(600_000 - 60_000 + 90_000 + 2_000);

        long ligne = p.path("lignes").get(0).path("id").asLong();
        envoyer(put("/api/panier/lignes/" + ligne + "/installation?zone=" + zoneId), jeton, null, "{\"avec\":false}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.installation").value(0));
        envoyer(put("/api/panier/lignes/" + ligne + "/installation?zone=" + zoneId), jeton, null, "{\"avec\":true}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.installation").value(90_000));
    }

    @Test
    void lInstallationObligatoireEstCocheeDOfficeEtNeSeRetirePas() throws Exception {
        zone(true, 0);
        Prestation prestation = prestation(150_000);
        VarianteProduit variante = variante(900_000, 5);
        relier(variante, prestation, true);

        String jeton = jeton(ajouter(null, variante, 1, false));
        JsonNode p = panier(jeton);
        assertThat(p.path("lignes").get(0).path("installation").path("choisie").asBoolean()).isTrue();
        assertThat(p.path("lignes").get(0).path("installation").path("obligatoire").asBoolean()).isTrue();
        long ligne = p.path("lignes").get(0).path("id").asLong();
        envoyer(put("/api/panier/lignes/" + ligne + "/installation"), jeton, null, "{\"avec\":false}")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("INSTALLATION_OBLIGATOIRE"));
    }

    @Test
    void unProduitSansPrestationRefuseLInstallation() throws Exception {
        VarianteProduit variante = variante(30_000, 5);
        ajouter(null, variante, 1, true).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INSTALLATION_INDISPONIBLE_PRODUIT"));
    }

    // ------------------------------------------------------------------ zone sans installation

    @Test
    void uneZoneSansInstallationBloqueLaCommandeAvecUnMessageClair() throws Exception {
        zone(false, 0);
        Prestation prestation = prestation(45_000);
        VarianteProduit variante = variante(300_000, 5);
        relier(variante, prestation, false);
        String jeton = jeton(ajouter(null, variante, 1, true));

        JsonNode p = panier(jeton);
        assertThat(p.path("installationIndisponible").asBoolean()).isTrue();
        assertThat(p.path("commandable").asBoolean()).isFalse();

        commander(jeton, p.path("total").asLong()).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INSTALLATION_NON_DISPONIBLE_ZONE"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("contactez-nous")));

        // En retirant l'installation, la même commande passe dans la même zone
        long ligne = p.path("lignes").get(0).path("id").asLong();
        envoyer(put("/api/panier/lignes/" + ligne + "/installation?zone=" + zoneId), jeton, null, "{\"avec\":false}")
                .andExpect(status().isOk());
        commander(jeton, 300_000 + 2_000).andExpect(status().isCreated());
    }

    @Test
    void lInstallationExigeLaLivraisonADomicile() throws Exception {
        zone(true, 0);
        jdbc.sql("update parametres_site set boutique_physique = true, boutique_rue = 'Rue 1', boutique_ville = 'Dakar', boutique_region = 'Dakar' where id = 1").update();
        Prestation prestation = prestation(45_000);
        VarianteProduit variante = variante(300_000, 5);
        relier(variante, prestation, false);
        String jeton = jeton(ajouter(null, variante, 1, true));
        String retrait = """
                {"nomComplet":"Awa Diop","telephone":"%s","email":null,"modeLivraison":"RETRAIT_MAGASIN",
                 "modePaiement":"A_LA_LIVRAISON","totalAttendu":345000}
                """.formatted(telephone());
        commander(jeton, null, cle(), retrait).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INSTALLATION_SANS_LIVRAISON"));
    }

    // ------------------------------------------------------------------ commande, facture

    @Test
    void laCommandeLieLInstallationAuProduitEtFacturePuisFigeLesPrix() throws Exception {
        jdbc.sql("update parametres_site set facture_regime_tva = 'ASSUJETTI', facture_taux_tva_bp = 1800 where id = 1").update();
        zone(true, 0);
        plafondLivraison(5_000_000);
        Prestation prestation = prestation(45_000);
        VarianteProduit variante = variante(300_000, 10);
        relier(variante, prestation, false);
        String jeton = jeton(ajouter(null, variante, 2, true));
        long total = panier(jeton).path("total").asLong();
        assertThat(total).isEqualTo(600_000 + 90_000 + 2_000);

        String numero = numero(commander(jeton, total));
        List<String> lignes = jdbc.sql("select type from ligne_commande where commande_id = :c order by id")
                .param("c", idCommande(numero)).query(String.class).list();
        assertThat(lignes).containsExactly("PRODUIT", "PRESTATION");
        var service = jdbc.sql("select l.quantite, l.prix_unitaire, l.total_ligne, l.ligne_liee_id, l.prestation_id, l.sku, "
                + "l.nom_produit, l.taux_tva_bp, p.id as produit_id from ligne_commande l, ligne_commande p "
                + "where l.commande_id = :c and l.type = 'PRESTATION' and p.id = l.ligne_liee_id")
                .param("c", idCommande(numero)).query().singleRow();
        assertThat(((Number) service.get("quantite")).intValue()).isEqualTo(2);
        assertThat(((Number) service.get("total_ligne")).longValue()).isEqualTo(90_000);
        assertThat(((Number) service.get("prestation_id")).longValue()).isEqualTo(prestation.getId());
        assertThat(((Number) service.get("taux_tva_bp")).intValue()).isEqualTo(1800);
        assertThat(service.get("nom_produit").toString()).contains("garantie d'installation 12 mois");
        assertThat(((Number) service.get("ligne_liee_id")).longValue()).isEqualTo(((Number) service.get("produit_id")).longValue());

        // Le tarif change après la commande : la commande et sa facture gardent le prix payé
        jdbc.sql("update prestation set prix = 99999, nom = 'Autre libellé' where id = :i").param("i", prestation.getId()).update();
        String admin = acces(utilisateur(Role.ADMIN));
        envoyer(post("/api/admin/commandes/{n}/confirmer", numero), null, admin, null).andExpect(status().isOk());
        envoyer(post("/api/admin/commandes/{n}/livrer", numero), null, admin,
                "{\"montantRecu\":%d,\"moyen\":\"ESPECES\"}".formatted(total)).andExpect(status().isOk());
        List<LigneArchivee> facture = factures.lignes(factures.trouverParCommande(idCommande(numero)).orElseThrow().id());
        LigneArchivee ligne = facture.stream().filter(l -> l.type() == TypeLigne.PRESTATION).findFirst().orElseThrow();
        assertThat(ligne.totalTtc()).isEqualTo(90_000);
        assertThat(ligne.designation()).contains("Installation split test").doesNotContain("Autre libellé");
        assertThat(ligne.quantite()).isEqualTo(2);
    }

    @Test
    void leDeplacementEstFactureUneSeuleFoisQuelQueSoitLeNombreDAppareils() throws Exception {
        zone(true, 5_000);
        plafondLivraison(5_000_000);
        Prestation split = prestation(45_000);
        Prestation machine = prestation(15_000);
        VarianteProduit clim = variante(300_000, 10);
        VarianteProduit lave = variante(200_000, 10);
        relier(clim, split, false);
        relier(lave, machine, false);
        String jeton = jeton(ajouter(null, clim, 2, true));
        ajouter(jeton, lave, 1, true).andExpect(status().isOk());

        JsonNode p = panier(jeton);
        assertThat(p.path("deplacement").asLong()).isEqualTo(5_000);
        assertThat(p.path("total").asLong()).isEqualTo(600_000 + 200_000 + 90_000 + 15_000 + 5_000 + 2_000);

        String numero = numero(commander(jeton, p.path("total").asLong()));
        assertThat(jdbc.sql("select count(*) from ligne_commande where commande_id = :c and type = 'FRAIS'")
                .param("c", idCommande(numero)).query(Long.class).single()).as("un seul déplacement").isEqualTo(1);
        assertThat(jdbc.sql("select count(*) from ligne_commande where commande_id = :c and type = 'PRESTATION'")
                .param("c", idCommande(numero)).query(Long.class).single()).isEqualTo(2);
        assertThat(jdbc.sql("select total from commande where id = :c").param("c", idCommande(numero))
                .query(Long.class).single()).isEqualTo(p.path("total").asLong());
    }

    @Test
    void sansInstallationChoisieAucunDeplacementNEstFacture() throws Exception {
        zone(true, 5_000);
        VarianteProduit variante = variante(50_000, 10);
        String jeton = jeton(ajouter(null, variante, 1, false));
        JsonNode p = panier(jeton);
        assertThat(p.path("deplacement").isNull()).isTrue();
        assertThat(p.path("total").asLong()).isEqualTo(52_000);
    }

    // ------------------------------------------------------------------ plafond du paiement à la livraison

    @Test
    void lePlafondDuPaiementALaLivraisonPorteSurLeTotalDeLaCommandeTousTypesConfondus() throws Exception {
        zone(true, 0);
        Prestation prestation = prestation(45_000);
        VarianteProduit variante = variante(470_000, 10);
        relier(variante, prestation, false);

        // Le produit seul (470 000 + 2 000 de livraison) passe sous le plafond de 500 000
        String sans = jeton(ajouter(null, variante, 1, false));
        commander(sans, 472_000).andExpect(status().isCreated());

        // Avec l'installation, le total (517 000) dépasse le plafond : refusé, alors que le produit seul est accepté
        String avec = jeton(ajouter(null, variante, 1, true));
        assertThat(panier(avec).path("total").asLong()).isEqualTo(517_000);
        commander(avec, 517_000).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PAIEMENT_LIVRAISON_MONTANT_MAX"));
    }
}
