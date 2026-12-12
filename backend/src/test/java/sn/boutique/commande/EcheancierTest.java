package sn.boutique.commande;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.compte.modele.Role;
import tools.jackson.databind.JsonNode;

/** Paiement en plusieurs fois (E5a) : plan, refus, éligibilité, versements saisis, reprise des acomptes de devis. */
class EcheancierTest extends CommandeTestBase {

    private static final AtomicLong COMPTEUR = new AtomicLong(System.nanoTime() % 1_000_000 + 6_000_000);

    private static String telephone() {
        return "77%07d".formatted(COMPTEUR.incrementAndGet() % 10_000_000);
    }

    @AfterEach
    void remettre() {
        jdbc.sql("""
                update reglage_echeancier set acompte_actif = false, echelonne_actif = false, acompte_pourcent = 30,
                       echelonne_des = 100000, echeances_max = 4, intervalle_jours = 15, delai_max_jours = 45,
                       jours_de_grace = 5, rappel_jours_avant = 2, frais_dossier = 0 where id = 1
                """).update();
    }

    private void activer(boolean acompte, boolean echelonne) {
        jdbc.sql("update reglage_echeancier set acompte_actif = :a, echelonne_actif = :e where id = 1")
                .param("a", acompte).param("e", echelonne).update();
    }

    private String corps(String tel, String mode, long total, Integer nombre) {
        String base = requete(tel, mode, total);
        return nombre == null ? base : base.replace("\"totalAttendu\"", "\"nombreEcheances\":" + nombre + ",\"totalAttendu\"");
    }

    /** Total de la commande : le panier plus les frais de la zone de test (2 000 FCFA). */
    private long totalCommande(String jeton) throws Exception {
        return totalDuPanier(jeton) + 2_000;
    }

    private JsonNode commande(String jeton, String mode, long total, Integer nombre) throws Exception {
        return corps(commander(jeton, null, cle(), corps(telephone(), mode, total, nombre)).andExpect(status().isCreated()));
    }

    // ------------------------------------------------------------------ ce qui est proposé

    @Test
    void rienNEstProposeTantQueLesModesNeSontPasActives() throws Exception {
        VarianteProduit variante = variante(300_000, 5);
        String jeton = panierAvec(variante, 1);
        envoyer(get("/api/commandes/echeanciers"), jeton, null, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.offres.length()").value(0));
        envoyer(post("/api/commandes"), jeton, null, "{}"); // sans effet : le panier reste intact
    }

    @Test
    void lesOffresDonnentChaqueVersementEtLaSommeExacte() throws Exception {
        activer(true, true);
        VarianteProduit variante = variante(250_001, 5);
        String jeton = panierAvec(variante, 1);
        long total = totalDuPanier(jeton);

        JsonNode offres = corps(envoyer(get("/api/commandes/echeanciers"), jeton, null, null).andExpect(status().isOk()))
                .path("offres");
        // acompte + solde, puis 2, 3 et 4 versements
        assertThat(offres).hasSize(4);
        for (JsonNode offre : offres) {
            long somme = 0;
            for (JsonNode v : offre.path("versements")) {
                somme += v.path("montant").asLong();
            }
            assertThat(somme).as(offre.path("mode").asString()).isEqualTo(total);
            assertThat(offre.path("fraisDossier").asLong()).isZero();
        }
        assertThat(offres.get(0).path("mode").asString()).isEqualTo("ACOMPTE_SOLDE");
        assertThat(offres.get(3).path("versements")).hasSize(4);
    }

    @Test
    void sousLeSeuilLePaiementEchelonneNEstPasPropose() throws Exception {
        activer(false, true);
        String jeton = panierAvec(variante(40_000, 5), 1);
        envoyer(get("/api/commandes/echeanciers"), jeton, null, null).andExpect(jsonPath("$.offres.length()").value(0));
    }

    @Test
    void sansPrestataireNiNumeroMarchandAucunModeNEstPropose() throws Exception {
        activer(true, true);
        fournisseur.configurer(false);
        jdbc.sql("update parametres_site set numero_marchand_wave = null, numero_marchand_orange_money = null where id = 1").update();
        String jeton = panierAvec(variante(300_000, 5), 1);
        envoyer(get("/api/commandes/echeanciers"), jeton, null, null).andExpect(jsonPath("$.offres.length()").value(0));
        commander(jeton, null, cle(), corps(telephone(), "ECHELONNE", totalCommande(jeton), 3))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("MODE_PAIEMENT_INDISPONIBLE"));

        // un numéro marchand suffit : le client verse dessus et l'équipe enregistre le versement
        jdbc.sql("update parametres_site set numero_marchand_wave = '77 000 11 22' where id = 1").update();
        JsonNode propositions = corps(envoyer(get("/api/commandes/echeanciers"), jeton, null, null).andExpect(status().isOk()));
        assertThat(propositions.path("offres")).isNotEmpty();
        assertThat(propositions.path("paiementManuel").asBoolean()).isTrue();
        assertThat(propositions.path("numeroWave").asString()).isEqualTo("77 000 11 22");
    }

    // ------------------------------------------------------------------ éligibilité

    @Test
    void unProduitOuUneCategorieExclusNeSontPasProposes() throws Exception {
        activer(true, true);
        VarianteProduit variante = variante(300_000, 5);
        String jeton = panierAvec(variante, 1);
        long total = totalCommande(jeton);
        String admin = acces(utilisateur(Role.ADMIN));
        long produitId = variante.getProduit().getId();

        envoyer(put("/api/admin/echeancier/eligibilite/produits/{id}", produitId), null, admin, "{\"autorise\":false}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.produitsExclus[0].id").value(produitId));
        envoyer(get("/api/commandes/echeanciers"), jeton, null, null).andExpect(jsonPath("$.offres.length()").value(0));
        commander(jeton, null, cle(), corps(telephone(), "ACOMPTE_SOLDE", total, null))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("MODE_PAIEMENT_INDISPONIBLE"));
        envoyer(put("/api/admin/echeancier/eligibilite/produits/{id}", produitId), null, admin, "{\"autorise\":true}")
                .andExpect(status().isOk());

        envoyer(put("/api/admin/echeancier/eligibilite/categories/{id}", categorie.getId()), null, admin, "{\"autorise\":false}")
                .andExpect(status().isOk());
        try {
            envoyer(get("/api/commandes/echeanciers"), jeton, null, null).andExpect(jsonPath("$.offres.length()").value(0));
        } finally {
            envoyer(put("/api/admin/echeancier/eligibilite/categories/{id}", categorie.getId()), null, admin, "{\"autorise\":true}")
                    .andExpect(status().isOk());
        }
        envoyer(get("/api/commandes/echeanciers"), jeton, null, null).andExpect(jsonPath("$.offres.length()").value(4));
    }

    // ------------------------------------------------------------------ commande et versements

    @Test
    void uneCommandeEchelonneeCreeSonPlanEtLeDernierVersementAbsorbeLArrondi() throws Exception {
        activer(false, true);
        VarianteProduit variante = variante(250_000, 5);
        String jeton = panierAvec(variante, 1);
        long total = totalCommande(jeton);   // 252 000 avec la livraison

        JsonNode reponse = commande(jeton, "ECHELONNE", total, 4);
        String numero = reponse.path("numero").asString();
        assertThat(reponse.path("statut").asString()).isEqualTo("EN_ATTENTE_PAIEMENT");
        assertThat(compter("select count(*) from echeance_commande where commande_id = (select id from commande where numero = ?)",
                numero)).isEqualTo(4);
        assertThat(jdbc.sql("""
                select sum(montant) from echeance_commande where commande_id = (select id from commande where numero = :n)
                """).param("n", numero).query(Long.class).single()).isEqualTo(total);
        // la première échéance est à la commande, les autres tous les 15 jours
        assertThat(jdbc.sql("""
                select max(date_echeance) - min(date_echeance) from echeance_commande
                 where commande_id = (select id from commande where numero = :n)
                """).param("n", numero).query(Integer.class).single()).isEqualTo(45);
        // réservation du stock gardée 24 h seulement sans premier versement
        assertThat(stock(variante)).isEqualTo(4);
        assertThat(jdbc.sql("select expire_le - date_creation from commande where numero = :n").param("n", numero)
                .query(String.class).single()).isEqualTo("1 day");
    }

    @Test
    void unNombreDeVersementsNonProposeEstRefuse() throws Exception {
        activer(false, true);
        String jeton = panierAvec(variante(300_000, 5), 1);
        long total = totalCommande(jeton);
        commander(jeton, null, cle(), corps(telephone(), "ECHELONNE", total, null))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("ECHEANCIER_INVALIDE"));
        jdbc.sql("update reglage_echeancier set echeances_max = 3 where id = 1").update();
        commander(jeton, null, cle(), corps(telephone(), "ECHELONNE", total, 4))
                .andExpect(status().isUnprocessableContent());
        // un acompte + solde non activé est refusé
        commander(jeton, null, cle(), corps(telephone(), "ACOMPTE_SOLDE", total, null))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("MODE_PAIEMENT_INDISPONIBLE"));
        assertThat(compter("select count(*) from commande where telephone_client = ?", "+221" + "0")).isZero();
    }

    @Test
    void lePremierVersementConfirmeLaCommandeEtLesSuivantsReduisentLeResteDu() throws Exception {
        activer(true, false);
        String jeton = panierAvec(variante(500_000, 5), 1);
        long total = totalCommande(jeton);
        String numero = commande(jeton, "ACOMPTE_SOLDE", total, null).path("numero").asString();
        String admin = acces(utilisateur(Role.ADMIN));
        JsonNode etat = corps(envoyer(get("/api/admin/commandes/{n}/echeancier", numero), null, admin, null).andExpect(status().isOk()));
        long acompteId = etat.path("versements").get(0).path("id").asLong();
        long soldeId = etat.path("versements").get(1).path("id").asLong();
        assertThat(etat.path("versements").get(0).path("montant").asLong()).isEqualTo(Math.round(total * 0.30));

        String chemin = "/api/admin/commandes/" + numero + "/echeancier/versements";
        // le versement est une écriture de l'équipe : réauthentification, référence de transaction obligatoire
        envoyer(post(chemin), null, accesSansReauthentification(utilisateur(Role.ADMIN)),
                "{\"echeanceId\":%d,\"moyen\":\"WAVE\",\"reference\":\"TX-1\"}".formatted(acompteId)).andExpect(status().isForbidden());
        envoyer(post(chemin), null, acces(utilisateur(Role.SERVICE_CLIENT)),
                "{\"echeanceId\":%d,\"moyen\":\"WAVE\",\"reference\":\"TX-1\"}".formatted(acompteId)).andExpect(status().isForbidden());
        envoyer(post(chemin), null, admin, "{\"echeanceId\":%d,\"moyen\":\"WAVE\"}".formatted(acompteId))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("REFERENCE_REQUISE"));
        assertThat(statut(numero)).isEqualTo("EN_ATTENTE_PAIEMENT");

        envoyer(post(chemin), null, admin, "{\"echeanceId\":%d,\"moyen\":\"WAVE\",\"reference\":\"TX-1\"}".formatted(acompteId))
                .andExpect(status().isOk()).andExpect(jsonPath("$.verse").value(Math.round(total * 0.30)))
                .andExpect(jsonPath("$.versements[0].recu").exists());
        assertThat(statut(numero)).isEqualTo("CONFIRMEE");
        assertThat(jdbc.sql("select expire_le from commande where numero = :n").param("n", numero).query(String.class)
                .optional().orElse(null)).isNull();
        // un versement ne se paie pas deux fois, une référence ne sert qu'une fois
        envoyer(post(chemin), null, admin, "{\"echeanceId\":%d,\"moyen\":\"WAVE\",\"reference\":\"TX-2\"}".formatted(acompteId))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ECHEANCE_DEJA_PAYEE"));
        envoyer(post(chemin), null, admin, "{\"echeanceId\":%d,\"moyen\":\"WAVE\",\"reference\":\"TX-1\"}".formatted(soldeId))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REFERENCE_DEJA_SAISIE"));
        envoyer(post(chemin), null, admin, "{\"echeanceId\":%d,\"moyen\":\"ESPECES\"}".formatted(soldeId))
                .andExpect(status().isOk()).andExpect(jsonPath("$.resteDu").value(0));
        // les numéros de reçu se suivent, sans doublon
        assertThat(jdbc.sql("select count(distinct recu_numero) from echeance_commande where commande_id = "
                + "(select id from commande where numero = :n) and recu_numero like 'REC-%'").param("n", numero)
                .query(Long.class).single()).isEqualTo(2);
    }

    // ------------------------------------------------------------------ reprise des acomptes de devis

    @Test
    void lesAcomptesDeDevisAnterieursDeviennentDesEcheancesPayeesUneSeuleFois() throws Exception {
        String jeton = panierAvec(variante(400_000, 5), 1);
        String numero = commande(jeton, "A_LA_LIVRAISON", totalCommande(jeton), null).path("numero").asString();
        long commandeId = jdbc.sql("select id from commande where numero = :n").param("n", numero).query(Long.class).single();
        jdbc.sql("update commande set mode_paiement = 'SUR_DEVIS' where id = :c").param("c", commandeId).update();
        jdbc.sql("""
                insert into reglement_commande (commande_id, nature, montant, moyen, reference, auteur_nom, date_reglement)
                values (:c, 'ACOMPTE', 100000, 'WAVE', 'OLD-1', 'équipe', now() - interval '3 days'),
                       (:c, 'SOLDE', 50000, 'ESPECES', null, 'équipe', now() - interval '1 day'),
                       (:c, 'VISITE', 15000, 'ESPECES', null, 'visite technique', now() - interval '5 days')
                """).param("c", commandeId).update();

        String migration = new String(getClass().getResourceAsStream("/db/migration/V57__acomptes_de_devis_en_echeances.sql")
                .readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        jdbc.sql(migration).update();
        jdbc.sql(migration).update();   // rejouable : aucune ligne en double

        assertThat(compter("select count(*) from echeance_commande where commande_id = ?", commandeId)).isEqualTo(2);
        assertThat(jdbc.sql("select sum(montant) from echeance_commande where commande_id = :c and statut = 'PAYEE'")
                .param("c", commandeId).query(Long.class).single()).isEqualTo(150_000);
        assertThat(jdbc.sql("select count(*) from echeance_commande where commande_id = :c and recu_numero like 'REC-%'")
                .param("c", commandeId).query(Long.class).single()).isEqualTo(2);
        // la visite reste dans l'ancienne table : le reste dû tient compte des deux
        String admin = acces(utilisateur(Role.ADMIN));
        envoyer(get("/api/admin/commandes/{n}/reglements", numero), null, admin, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.regle").value(165_000)).andExpect(jsonPath("$.reglements.length()").value(3));
    }
}
