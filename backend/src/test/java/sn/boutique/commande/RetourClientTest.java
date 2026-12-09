package sn.boutique.commande;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.ResultActions;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.commande.paiement.ConfirmationPaiementService;
import sn.boutique.commande.paiement.FournisseurPaiement.Statut;
import sn.boutique.compte.modele.Role;
import tools.jackson.databind.JsonNode;

/**
 * Retour client, régularisation des écarts d'encaissement, liste et export des pièces comptables (6b, suite) :
 * avoir + remise en stock + paiement « à rembourser » en une transaction, réauthentification, accès, journal.
 */
class RetourClientTest extends CommandeTestBase {

    private static final AtomicLong COMPTEUR = new AtomicLong(System.nanoTime() % 1_000_000 + 6_000_000);

    @Autowired
    ConfirmationPaiementService confirmation;

    private static String telephone() {
        return "76%07d".formatted(COMPTEUR.incrementAndGet() % 10_000_000);
    }

    private ResultActions action(String numero, String action, String acces, String corps) throws Exception {
        return envoyer(post("/api/admin/commandes/{numero}/{action}", numero, action), null, acces, corps);
    }

    /** Commande payée en ligne (10 000 + 2 000 de livraison), puis livrée ; renvoie son numéro. */
    private String livreeEnLigne(VarianteProduit variante, int quantite) throws Exception {
        String jeton = panierAvec(variante, quantite);
        long total = variante.getPrix() * quantite + 2_000;
        String numero = corps(commander(jeton, null, cle(), requete(telephone(), "MOBILE_MONEY", total))
                .andExpect(status().isCreated())).path("numero").asString();
        long paiementId = jdbc.sql("select p.id from paiement p join commande c on c.id = p.commande_id "
                + "where c.numero = :n order by p.id desc limit 1").param("n", numero).query(Long.class).single();
        fournisseur.repondreALaVerification(jdbc.sql("select reference_externe from paiement where id = :i")
                .param("i", paiementId).query(String.class).single(), Statut.REUSSI);
        confirmation.confirmer(paiementId);
        action(numero, "livrer", acces(utilisateur(Role.ADMIN)), null).andExpect(status().isOk());
        return numero;
    }

    /** Commande à la livraison, confirmée puis livrée avec le montant donné ; renvoie son numéro. */
    private String livreeALaLivraison(VarianteProduit variante, long montantRecu) throws Exception {
        String admin = acces(utilisateur(Role.ADMIN));
        String numero = corps(commander(panierAvec(variante, 1), null, cle(),
                requete(telephone(), "A_LA_LIVRAISON", variante.getPrix() + 2_000)).andExpect(status().isCreated()))
                .path("numero").asString();
        action(numero, "confirmer", admin, null).andExpect(status().isOk());
        String corps = montantRecu >= variante.getPrix() + 2_000
                ? "{\"montantRecu\":%d,\"moyen\":\"ESPECES\"}".formatted(montantRecu)
                : "{\"montantRecu\":%d,\"moyen\":\"ESPECES\",\"motifEcart\":\"MONNAIE_MANQUANTE\"}".formatted(montantRecu);
        action(numero, "livrer", admin, corps).andExpect(status().isOk());
        return numero;
    }

    private String factureDe(String numeroCommande) {
        return jdbc.sql("select f.numero from facture f join commande c on c.id = f.commande_id where c.numero = :n")
                .param("n", numeroCommande).query(String.class).single();
    }

    private String statutCommande(String numero) {
        return jdbc.sql("select statut from commande where numero = :n").param("n", numero).query(String.class).single();
    }

    private long ecart(String numero) {
        return jdbc.sql("select ecart_encaissement from commande where numero = :n").param("n", numero)
                .query(Long.class).single();
    }

    private long lignesDuJournal(String action, String numero) {
        return jdbc.sql("select count(*) from journal_administration where action = :a and entite_id = :n")
                .param("a", action).param("n", numero).query(Long.class).single();
    }

    // ------------------------------------------------------------------ retour client

    @Test
    void unRetourTotalCreeLAvoirRemetEnStockEtMetLePaiementARembourser() throws Exception {
        VarianteProduit variante = variante(10_000, 10);
        String numero = livreeEnLigne(variante, 2);
        assertThat(stock(variante)).isEqualTo(8);
        String admin = acces(utilisateur(Role.ADMIN));

        action(numero, "retour-client", admin, "{\"motif\":\"Moteur défectueux\",\"total\":true}")
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.avoir.numero").value(org.hamcrest.Matchers.startsWith("AV-")))
                .andExpect(jsonPath("$.remisEnStock").value(true))
                .andExpect(jsonPath("$.argentARendre").value(22_000))
                .andExpect(jsonPath("$.remboursement").value("PAIEMENT_A_REMBOURSER"));

        assertThat(stock(variante)).as("stock remis en vente").isEqualTo(10);
        assertThat(jdbc.sql("select count(*) from mouvement_stock m join commande c on c.id = m.commande_id "
                + "where c.numero = :n and m.type = 'RETOUR' and m.quantite = 2").param("n", numero)
                .query(Long.class).single()).isEqualTo(1);
        assertThat(statutCommande(numero)).isEqualTo("REMBOURSEE");
        var paiement = jdbc.sql("select p.statut, p.montant_a_rembourser from paiement p join commande c on c.id = p.commande_id "
                + "where c.numero = :n and p.statut <> 'ECHOUE'").param("n", numero).query().singleRow();
        assertThat(paiement.get("statut")).isEqualTo("A_REMBOURSER");
        assertThat(((Number) paiement.get("montant_a_rembourser")).longValue()).isEqualTo(22_000);
        assertThat(lignesDuJournal("RETOUR_CLIENT", numero)).isEqualTo(1);
    }

    @Test
    void unRetourPartielSansRemiseEnStockLaisseLeStockEtCumuleLeMontantARendre() throws Exception {
        VarianteProduit variante = variante(10_000, 10);
        String numero = livreeEnLigne(variante, 3);
        String admin = acces(utilisateur(Role.ADMIN));

        action(numero, "retour-client", admin,
                "{\"motif\":\"Un article abîmé\",\"lignes\":[{\"rang\":1,\"quantite\":1}],\"remettreEnStock\":false}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.remisEnStock").value(false))
                .andExpect(jsonPath("$.argentARendre").value(10_000));
        assertThat(stock(variante)).as("rien n'est remis en vente").isEqualTo(7);
        assertThat(statutCommande(numero)).as("retour partiel : la commande reste livrée").isEqualTo("LIVREE");

        action(numero, "retour-client", admin,
                "{\"motif\":\"Un second article\",\"lignes\":[{\"rang\":1,\"quantite\":1}]}")
                .andExpect(status().isCreated()).andExpect(jsonPath("$.remisEnStock").value(true));
        assertThat(stock(variante)).as("seul le second retour remet en vente").isEqualTo(8);
        assertThat(jdbc.sql("select p.montant_a_rembourser from paiement p join commande c on c.id = p.commande_id "
                + "where c.numero = :n and p.statut = 'A_REMBOURSER'").param("n", numero).query(Long.class).single())
                .as("les deux retours s'additionnent tant que le premier n'est pas remboursé").isEqualTo(20_000);
    }

    @Test
    void laFicheMontreLesLignesRestantesAcrediterEtLesAvoirs() throws Exception {
        VarianteProduit variante = variante(10_000, 10);
        String numero = livreeEnLigne(variante, 3);
        String admin = acces(utilisateur(Role.ADMIN));
        action(numero, "retour-client", admin,
                "{\"motif\":\"Un article abîmé\",\"lignes\":[{\"rang\":1,\"quantite\":2}]}").andExpect(status().isCreated());

        mockMvc.perform(get("/api/admin/commandes/{n}", numero).header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.facture.lignes[0].quantite").value(3))
                .andExpect(jsonPath("$.facture.lignes[0].deja").value(2))
                .andExpect(jsonPath("$.facture.lignes[0].restante").value(1))
                .andExpect(jsonPath("$.avoirs.length()").value(1))
                .andExpect(jsonPath("$.paiements[0].statut").value("A_REMBOURSER"));
    }

    @Test
    void unRetourExigeLAdministrationLaReauthentificationEtUneCommandeLivree() throws Exception {
        VarianteProduit variante = variante(10_000, 10);
        String numero = livreeEnLigne(variante, 1);
        String corps = "{\"motif\":\"Retour\",\"total\":true}";

        action(numero, "retour-client", acces(utilisateur(Role.SERVICE_CLIENT)), corps).andExpect(status().isForbidden());
        action(numero, "retour-client", accesSansReauthentification(utilisateur(Role.ADMIN)), corps)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("REAUTHENTIFICATION_REQUISE"));
        assertThat(stock(variante)).as("rien n'a bougé").isEqualTo(9);

        String admin = acces(utilisateur(Role.ADMIN));
        String nonLivree = corps(commander(panierAvec(variante(10_000, 5), 1), null, cle(),
                requete(telephone(), "A_LA_LIVRAISON", 12_000)).andExpect(status().isCreated())).path("numero").asString();
        action(nonLivree, "retour-client", admin, corps).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STATUT_INVALIDE"));
        action(numero, "retour-client", admin, "{\"total\":true}").andExpect(status().isBadRequest());
    }

    @Test
    void apresUnRetourTotalLaCommandeNePeutPlusEtreRetournee() throws Exception {
        String numero = livreeEnLigne(variante(10_000, 10), 1);
        String admin = acces(utilisateur(Role.ADMIN));
        action(numero, "retour-client", admin, "{\"motif\":\"Retour\",\"total\":true}").andExpect(status().isCreated());
        action(numero, "retour-client", admin, "{\"motif\":\"Encore\",\"total\":true}").andExpect(status().isConflict());
    }

    @Test
    void unRetourSurUneCommandePayeeALaLivraisonIndiqueLArgentAremettreAuClient() throws Exception {
        VarianteProduit variante = variante(10_000, 10);
        String numero = livreeALaLivraison(variante, 12_000);
        String admin = acces(utilisateur(Role.ADMIN));
        action(numero, "retour-client", admin, "{\"motif\":\"Ne convient pas\",\"lignes\":[{\"rang\":1,\"quantite\":1}]}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.remboursement").value("A_REMETTRE_AU_CLIENT"))
                .andExpect(jsonPath("$.argentARendre").value(10_000))
                .andExpect(jsonPath("$.paiementId").doesNotExist());
        assertThat(stock(variante)).isEqualTo(10);
    }

    // ------------------------------------------------------------------ écarts d'encaissement

    @Test
    void laListeDesEcartsMontreLeMontantAttenduRecuEtLeMotif() throws Exception {
        String numero = livreeALaLivraison(variante(10_000, 10), 10_000);
        String admin = acces(utilisateur(Role.ADMIN));

        JsonNode liste = corps(mockMvc.perform(get("/api/admin/ecarts-encaissement")
                .header(HttpHeaders.AUTHORIZATION, admin)).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store"))));
        JsonNode ligne = null;
        for (JsonNode l : liste) {
            if (l.path("numero").asString().equals(numero)) {
                ligne = l;
            }
        }
        assertThat(ligne).as("la commande figure dans la liste").isNotNull();
        assertThat(ligne.path("total").asLong()).isEqualTo(12_000);
        assertThat(ligne.path("montantRecu").asLong()).isEqualTo(10_000);
        assertThat(ligne.path("ecart").asLong()).isEqualTo(2_000);
        assertThat(ligne.path("motif").asString()).isEqualTo("MONNAIE_MANQUANTE");

        mockMvc.perform(get("/api/admin/ecarts-encaissement")
                .header(HttpHeaders.AUTHORIZATION, acces(utilisateur(Role.SERVICE_CLIENT)))).andExpect(status().isForbidden());
    }

    @Test
    void unEncaissementComplementaireReduitLEcartPuisLeSolde() throws Exception {
        String numero = livreeALaLivraison(variante(10_000, 10), 10_000);
        String admin = acces(utilisateur(Role.ADMIN));
        String corps = "{\"montant\":%d,\"moyen\":\"WAVE_LIVREUR\",\"encaissePar\":\"Mamadou\"}";

        action(numero, "ecart/encaissement", accesSansReauthentification(utilisateur(Role.ADMIN)), corps.formatted(500))
                .andExpect(status().isForbidden());
        action(numero, "ecart/encaissement", admin, corps.formatted(3_000)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MONTANT_SUPERIEUR_A_L_ECART"));
        action(numero, "ecart/encaissement", admin, corps.formatted(500)).andExpect(status().isOk())
                .andExpect(jsonPath("$.ecartRestant").value(1_500)).andExpect(jsonPath("$.regularise").value(false));
        assertThat(ecart(numero)).isEqualTo(1_500);

        action(numero, "ecart/encaissement", admin, corps.formatted(1_500)).andExpect(status().isOk())
                .andExpect(jsonPath("$.ecartRestant").value(0)).andExpect(jsonPath("$.regularise").value(true));
        assertThat(jdbc.sql("select ecart_regularise_le is not null from commande where numero = :n").param("n", numero)
                .query(Boolean.class).single()).isTrue();
        assertThat(jdbc.sql("select sum(montant) from encaissement e join commande c on c.id = e.commande_id "
                + "where c.numero = :n").param("n", numero).query(Long.class).single()).isEqualTo(12_000);
        assertThat(lignesDuJournal("ECART_REGULARISE_ENCAISSEMENT", numero)).isEqualTo(2);

        action(numero, "ecart/encaissement", admin, corps.formatted(100)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AUCUN_ECART"));
        for (JsonNode l : corps(mockMvc.perform(get("/api/admin/ecarts-encaissement")
                .header(HttpHeaders.AUTHORIZATION, admin)).andExpect(status().isOk()))) {
            assertThat(l.path("numero").asString()).isNotEqualTo(numero);
        }
    }

    @Test
    void unAvoirSurLaLivraisonRegulariseLEcartSansRemettreEnStock() throws Exception {
        VarianteProduit variante = variante(10_000, 10);
        String numero = livreeALaLivraison(variante, 10_000);
        String admin = acces(utilisateur(Role.ADMIN));

        action(numero, "ecart/avoir", admin, "{\"motif\":\"Livraison offerte au client\",\"lignes\":[{\"rang\":2,\"quantite\":1}]}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ecartRestant").value(0)).andExpect(jsonPath("$.regularise").value(true))
                .andExpect(jsonPath("$.surplusARendre").value(0))
                .andExpect(jsonPath("$.avoir.totalTtc").value(2_000));
        assertThat(stock(variante)).as("un avoir de régularisation ne remet rien en stock").isEqualTo(9);
        assertThat(lignesDuJournal("ECART_REGULARISE_AVOIR", numero)).isEqualTo(1);
    }

    @Test
    void unRetourSurUneCommandeAvecEcartAbsorbeLEcartAvantDeRendreDeLArgent() throws Exception {
        VarianteProduit variante = variante(10_000, 10);
        String numero = livreeALaLivraison(variante, 10_000); // 2 000 FCFA non encaissés
        String admin = acces(utilisateur(Role.ADMIN));

        action(numero, "retour-client", admin, "{\"motif\":\"Tout est rendu\",\"total\":true}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.argentARendre").value(10_000))
                .andExpect(jsonPath("$.ecartRestant").value(0));
        assertThat(ecart(numero)).isZero();
    }

    // ------------------------------------------------------------------ factures, avoirs et export

    @Test
    void laListeDesPiecesSeRechercheParNumeroClientEtPeriodeEtCompteLesAvoirsEnNegatif() throws Exception {
        String numero = livreeEnLigne(variante(10_000, 10), 1);
        String facture = factureDe(numero);
        String admin = acces(utilisateur(Role.ADMIN));
        action(numero, "retour-client", admin, "{\"motif\":\"Retour\",\"lignes\":[{\"rang\":1,\"quantite\":1}]}")
                .andExpect(status().isCreated());
        String aujourdhui = LocalDate.ofInstant(horloge.instant(), ZoneOffset.UTC).toString();

        JsonNode resultat = corps(mockMvc.perform(get("/api/admin/factures").param("q", facture)
                .header(HttpHeaders.AUTHORIZATION, admin)).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store"))));
        assertThat(resultat.path("elements").size()).isEqualTo(1);
        assertThat(resultat.path("elements").get(0).path("type").asString()).isEqualTo("FACTURE");
        assertThat(resultat.path("totalFactures").asLong()).isEqualTo(12_000);

        // Recherche par numéro de commande : la facture ET son avoir
        JsonNode parCommande = corps(mockMvc.perform(get("/api/admin/factures").param("q", numero)
                .param("du", aujourdhui).param("au", aujourdhui).header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isOk()));
        assertThat(parCommande.path("totalElements").asLong()).isEqualTo(2);
        assertThat(parCommande.path("totalAvoirs").asLong()).isEqualTo(-10_000);

        JsonNode seulementAvoirs = corps(mockMvc.perform(get("/api/admin/factures").param("q", numero)
                .param("type", "AVOIR").header(HttpHeaders.AUTHORIZATION, admin)).andExpect(status().isOk()));
        assertThat(seulementAvoirs.path("elements").get(0).path("totalTtc").asLong()).isEqualTo(-10_000);
        assertThat(seulementAvoirs.path("elements").get(0).path("factureOrigine").asString()).isEqualTo(facture);

        JsonNode horsPeriode = corps(mockMvc.perform(get("/api/admin/factures").param("q", numero)
                .param("du", "2001-01-01").param("au", "2001-01-31").header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isOk()));
        assertThat(horsPeriode.path("totalElements").asLong()).isZero();

        mockMvc.perform(get("/api/admin/factures").header(HttpHeaders.AUTHORIZATION, acces(utilisateur(Role.SERVICE_CLIENT))))
                .andExpect(status().isForbidden());
    }

    @Test
    void lExportCsvExigeLaReauthentificationUnePeriodeBorneeEtNeContientAucuneCoordonneeDuClient() throws Exception {
        String numero = livreeEnLigne(variante(10_000, 10), 1);
        String aujourdhui = LocalDate.ofInstant(horloge.instant(), ZoneOffset.UTC).toString();
        String telephone = jdbc.sql("select telephone_client from commande where numero = :n").param("n", numero)
                .query(String.class).single();

        mockMvc.perform(get("/api/admin/factures/export.csv").param("du", aujourdhui).param("au", aujourdhui)
                .header(HttpHeaders.AUTHORIZATION, accesSansReauthentification(utilisateur(Role.ADMIN))))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("REAUTHENTIFICATION_REQUISE"));
        mockMvc.perform(get("/api/admin/factures/export.csv").param("du", aujourdhui).param("au", aujourdhui)
                .header(HttpHeaders.AUTHORIZATION, acces(utilisateur(Role.SERVICE_CLIENT)))).andExpect(status().isForbidden());

        String admin = acces(utilisateur(Role.ADMIN));
        mockMvc.perform(get("/api/admin/factures/export.csv").header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("PERIODE_REQUISE"));
        mockMvc.perform(get("/api/admin/factures/export.csv").param("du", "2020-01-01").param("au", aujourdhui)
                .header(HttpHeaders.AUTHORIZATION, admin)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PERIODE_TROP_LONGUE"));

        byte[] octets = mockMvc.perform(get("/api/admin/factures/export.csv").param("du", aujourdhui).param("au", aujourdhui)
                        .header(HttpHeaders.AUTHORIZATION, admin)).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("attachment")))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andReturn().getResponse().getContentAsByteArray();
        String csv = new String(octets, StandardCharsets.UTF_8);
        assertThat(csv).startsWith("﻿Type;Numéro;Date;Commande");
        assertThat(csv).contains(factureDe(numero)).contains(numero).contains("12000");
        assertThat(csv).as("aucune coordonnée du client dans l'export").doesNotContain(telephone).doesNotContain("@");
        assertThat(jdbc.sql("select count(*) from journal_administration where action = 'EXPORT_PIECES_COMPTABLES'")
                .query(Long.class).single()).isGreaterThanOrEqualTo(1);
    }

    // ------------------------------------------------------------------ clôture en perte

    @Test
    void unEcartSeClotureEnPerteAvecMotifEtCodeSansAvoirPuisSortDeLaListeActive() throws Exception {
        String numero = livreeALaLivraison(variante(10_000, 10), 10_000); // 2 000 FCFA non encaissés
        String admin = acces(utilisateur(Role.ADMIN));
        String aujourdhui = LocalDate.ofInstant(horloge.instant(), ZoneOffset.UTC).toString();

        action(numero, "ecart/perte", accesSansReauthentification(utilisateur(Role.ADMIN)), "{\"motif\":\"Monnaie\"}")
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("REAUTHENTIFICATION_REQUISE"));
        action(numero, "ecart/perte", acces(utilisateur(Role.SERVICE_CLIENT)), "{\"motif\":\"Monnaie\"}")
                .andExpect(status().isForbidden());
        action(numero, "ecart/perte", admin, "{\"motif\":\"  \"}").andExpect(status().isBadRequest());
        action(numero, "ecart/perte", admin, "{\"motif\":\"Petite monnaie, client fidèle\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.ecartRestant").value(0)).andExpect(jsonPath("$.regularise").value(true));

        assertThat(ecart(numero)).isZero();
        assertThat(jdbc.sql("select count(*) from avoir a join facture f on f.id = a.facture_id "
                + "join commande c on c.id = f.commande_id where c.numero = :n").param("n", numero)
                .query(Long.class).single()).as("aucun avoir").isZero();
        assertThat(lignesDuJournal("ECART_CLOTURE_PERTE", numero)).isEqualTo(1);
        for (JsonNode l : corps(mockMvc.perform(get("/api/admin/ecarts-encaissement")
                .header(HttpHeaders.AUTHORIZATION, admin)).andExpect(status().isOk()))) {
            assertThat(l.path("numero").asString()).isNotEqualTo(numero);
        }
        JsonNode cloture = null;
        for (JsonNode l : corps(mockMvc.perform(get("/api/admin/ecarts-encaissement/clotures")
                .header(HttpHeaders.AUTHORIZATION, admin)).andExpect(status().isOk()))) {
            if (l.path("numero").asString().equals(numero)) {
                cloture = l;
            }
        }
        assertThat(cloture).as("l'écart clôturé reste consultable").isNotNull();
        assertThat(cloture.path("perte").asLong()).isEqualTo(2_000);
        assertThat(cloture.path("motif").asString()).contains("fidèle");

        action(numero, "ecart/perte", admin, "{\"motif\":\"Encore\"}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AUCUN_ECART"));

        String csv = new String(mockMvc.perform(get("/api/admin/factures/export.csv").param("du", aujourdhui)
                .param("au", aujourdhui).header(HttpHeaders.AUTHORIZATION, admin)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        assertThat(csv).contains("Écart clôturé en perte").contains("-2000").contains("Petite monnaie, client fidèle");
    }

    // ------------------------------------------------------------------ remises en main propre

    private long remiseDe(String numeroCommande) {
        return jdbc.sql("select r.id from remise_client r join commande c on c.id = r.commande_id where c.numero = :n")
                .param("n", numeroCommande).query(Long.class).single();
    }

    @Test
    void unRetourSurUneCommandeALaLivraisonCreeUneRemiseQuOnMarqueRemiseAvecCode() throws Exception {
        String numero = livreeALaLivraison(variante(10_000, 10), 12_000);
        String admin = acces(utilisateur(Role.ADMIN));
        action(numero, "retour-client", admin, "{\"motif\":\"Ne convient pas\",\"lignes\":[{\"rang\":1,\"quantite\":1}]}")
                .andExpect(status().isCreated());
        long id = remiseDe(numero);

        mockMvc.perform(get("/api/admin/commandes/{n}", numero).header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(jsonPath("$.remises[0].montant").value(10_000))
                .andExpect(jsonPath("$.remises[0].statut").value("A_REMETTRE"));
        JsonNode liste = corps(mockMvc.perform(get("/api/admin/remises-client").header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isOk()).andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store"))));
        boolean presente = false;
        for (JsonNode r : liste) {
            presente |= r.path("id").asLong() == id;
        }
        assertThat(presente).isTrue();

        String corps = "{\"montant\":%d,\"moyen\":\"ESPECES\",\"remisPar\":\"Awa (caisse)\"}";
        String url = "/api/admin/remises-client/{id}/marquer-remis";
        envoyer(post(url, id), null, acces(utilisateur(Role.SERVICE_CLIENT)), corps.formatted(10_000))
                .andExpect(status().isForbidden());
        envoyer(post(url, id), null, accesSansReauthentification(utilisateur(Role.ADMIN)), corps.formatted(10_000))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("REAUTHENTIFICATION_REQUISE"));
        envoyer(post(url, id), null, admin, corps.formatted(9_000)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MONTANT_DIFFERENT"));
        envoyer(post(url, id), null, admin, "{\"montant\":10000,\"moyen\":\"AUTRE\",\"remisPar\":\"Awa\"}")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("MOYEN_A_PRECISER"));
        envoyer(post(url, id), null, admin,
                "{\"montant\":10000,\"moyen\":\"WAVE\",\"remisPar\":\"Awa\",\"remisLe\":\"2999-01-01T00:00:00Z\"}")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("DATE_FUTURE"));

        envoyer(post(url, id), null, admin, corps.formatted(10_000)).andExpect(status().isOk())
                .andExpect(jsonPath("$.statut").value("REMIS")).andExpect(jsonPath("$.montantRemis").value(10_000))
                .andExpect(jsonPath("$.moyen").value("ESPECES")).andExpect(jsonPath("$.remisPar").value("Awa (caisse)"));
        envoyer(post(url, id), null, admin, corps.formatted(10_000)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DEJA_REMISE"));
        assertThat(lignesDuJournal("REMISE_CLIENT_FAITE", String.valueOf(id))).isEqualTo(1);

        for (JsonNode r : corps(mockMvc.perform(get("/api/admin/remises-client").header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isOk()))) {
            assertThat(r.path("id").asLong()).isNotEqualTo(id);
        }
        boolean trouvee = false;
        for (JsonNode r : corps(mockMvc.perform(get("/api/admin/remises-client").param("etat", "REMIS")
                .header(HttpHeaders.AUTHORIZATION, admin)).andExpect(status().isOk()))) {
            trouvee |= r.path("id").asLong() == id;
        }
        assertThat(trouvee).as("la remise faite reste consultable").isTrue();
        mockMvc.perform(get("/api/admin/remises-client")
                .header(HttpHeaders.AUTHORIZATION, acces(utilisateur(Role.SERVICE_CLIENT)))).andExpect(status().isForbidden());
    }

    @Test
    void unAvoirDeRegularisationQuiDepasseLEcartCreeUneRemiseDuSurplus() throws Exception {
        String numero = livreeALaLivraison(variante(10_000, 10), 10_000); // écart de 2 000
        String admin = acces(utilisateur(Role.ADMIN));
        action(numero, "ecart/avoir", admin, "{\"motif\":\"Article offert\",\"lignes\":[{\"rang\":1,\"quantite\":1}]}")
                .andExpect(status().isCreated()).andExpect(jsonPath("$.surplusARendre").value(8_000));
        assertThat(jdbc.sql("select montant from remise_client where id = :i").param("i", remiseDe(numero))
                .query(Long.class).single()).isEqualTo(8_000);
    }
}
