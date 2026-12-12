package sn.boutique.commande;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import sn.boutique.catalogue.modele.VarianteProduit;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import sn.boutique.commande.facture.EncaissementService;
import sn.boutique.commande.facture.FactureDepot;
import sn.boutique.compte.modele.Role;
import sn.boutique.echeancier.LienEcheancier;
import sn.boutique.echeancier.RetardsEcheancier;
import sn.boutique.echeancier.TachesEcheancier;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.support.ClientMailpit;
import tools.jackson.databind.JsonNode;

/** Rappels, retards, prolongation, annulation et remboursement, livraison d'un paiement échelonné (E5d, E5e). */
class EcheancierRetardTest extends CommandeTestBase {

    private static final AtomicLong COMPTEUR = new AtomicLong(System.nanoTime() % 1_000_000 + 8_000_000);

    @Value("${test.mailpit.url}")
    private String urlMailpit;
    @Autowired
    private TachesEcheancier taches;
    @Autowired
    private LienEcheancier liens;
    @Autowired
    private EncaissementService encaissement;
    @Autowired
    private FactureDepot factures;

    /** Les échéances laissées par les autres tests ne doivent ni être rappelées ni être comptées en retard ici. */
    @BeforeEach
    void isoler() {
        jdbc.sql("update echeance_commande set statut = 'ANNULEE' where statut = 'A_PAYER'").update();
        jdbc.sql("update commande set retard_depuis = null where retard_depuis is not null").update();
    }

    @AfterEach
    void remettre() {
        jdbc.sql("""
                update reglage_echeancier set acompte_actif = false, echelonne_actif = false, frais_dossier = 0,
                       jours_de_grace = 5, rappel_jours_avant = 2 where id = 1
                """).update();
    }

    private record Passee(String numero, String email, long total) {
    }

    /** Commande échelonnée en trois versements dont le premier est payé (donc confirmée). */
    private Passee commandeConfirmee(VarianteProduit variante, boolean premierPaye) throws Exception {
        jdbc.sql("update reglage_echeancier set echelonne_actif = true, acompte_actif = true where id = 1").update();
        String email = "echeance" + COMPTEUR.incrementAndGet() + "@exemple.sn";
        String jeton = panierAvec(variante, 1);
        long total = totalDuPanier(jeton) + 2_000;
        String corps = requete("77%07d".formatted(COMPTEUR.incrementAndGet() % 10_000_000), "ECHELONNE", total, "Awa Diop", email)
                .replace("\"totalAttendu\"", "\"nombreEcheances\":3,\"totalAttendu\"");
        String numero = corps(commander(jeton, null, cle(), corps).andExpect(status().isCreated())).path("numero").asString();
        if (premierPaye) {
            payerManuellement(numero, 1, "TX-" + numero + "-1");
        }
        return new Passee(numero, email, total);
    }

    private void payerManuellement(String numero, int rang, String reference) throws Exception {
        long echeanceId = jdbc.sql("""
                select e.id from echeance_commande e join commande c on c.id = e.commande_id where c.numero = :n and e.rang = :r
                """).param("n", numero).param("r", rang).query(Long.class).single();
        envoyer(post("/api/admin/commandes/{n}/echeancier/versements", numero), null, acces(utilisateur(Role.ADMIN)),
                "{\"echeanceId\":%d,\"moyen\":\"WAVE\",\"reference\":\"%s\"}".formatted(echeanceId, reference))
                .andExpect(status().isOk());
    }

    private String admin() {
        return acces(utilisateur(Role.ADMIN));
    }

    // ------------------------------------------------------------------ rappels et reçu

    @Test
    void unRappelPartAvantEtLeJourDeLEcheanceEtJamaisDeuxFois() throws Exception {
        Passee p = commandeConfirmee(variante(300_000, 5), true);
        var mailpit = new ClientMailpit(urlMailpit);
        // le reçu du premier versement est envoyé tout de suite, avec le lien « mes versements »
        assertThat(mailpit.attendreContenant(p.email(), "Nous avons bien reçu votre versement").html()).contains("/mes-versements/");

        horloge.avancer(Duration.ofDays(10));
        assertThat(taches.rappeler()).as("trop tôt : l'échéance est dans 5 jours").isZero();
        horloge.avancer(Duration.ofDays(4));   // la veille de l'échéance
        assertThat(taches.rappeler()).isEqualTo(1);
        assertThat(taches.rappeler()).as("un seul rappel avant l'échéance").isZero();
        assertThat(mailpit.attendreContenant(p.email(), "est attendu le").sujet()).contains("Versement à venir");
        horloge.avancer(Duration.ofDays(1));   // le jour même
        assertThat(taches.rappeler()).isEqualTo(1);
        assertThat(taches.rappeler()).isZero();
        assertThat(mailpit.attendreContenant(p.email(), "attendu aujourd'hui").sujet()).contains("attendu aujourd'hui");
    }

    @Test
    void lesLiensSignesDonnentLEcheancierEtLeRecuPdfDeLaSeuleCommande() throws Exception {
        Passee p = commandeConfirmee(variante(300_000, 5), true);
        long id = jdbc.sql("select id from commande where numero = :n").param("n", p.numero()).query(Long.class).single();
        String jeton = liens.jeton(id);

        JsonNode etat = corps(envoyer(get("/api/echeancier/{j}", jeton), null, null, null).andExpect(status().isOk()));
        assertThat(etat.path("versements")).hasSize(3);
        assertThat(etat.path("verse").asLong()).isEqualTo(p.total() / 3);
        String recu = etat.path("versements").get(0).path("recu").asString();
        assertThat(recu).matches("REC-\\d{4}-\\d{6}");
        byte[] pdf = envoyer(get("/api/echeancier/{j}/recus/{r}", jeton, recu), null, null, null).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(pdf, 0, 5, java.nio.charset.StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
        // un jeton falsifié, ou le reçu d'une autre commande, ne donne rien
        envoyer(get("/api/echeancier/{j}", jeton + "x"), null, null, null).andExpect(status().isNotFound());
        envoyer(get("/api/echeancier/{j}/recus/{r}", jeton, "REC-2026-999999"), null, null, null).andExpect(status().isNotFound());
        Passee autre = commandeConfirmee(variante(300_000, 5), false);
        long idAutre = jdbc.sql("select id from commande where numero = :n").param("n", autre.numero()).query(Long.class).single();
        envoyer(get("/api/echeancier/{j}/recus/{r}", liens.jeton(idAutre), recu), null, null, null).andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------------ retard

    @Test
    void sansAucuneSommeVerseeLaCommandeEstAnnuleeApresLeDelaiDeGrace() throws Exception {
        VarianteProduit variante = variante(300_000, 5);
        Passee p = commandeConfirmee(variante, false);
        assertThat(stock(variante)).isEqualTo(4);
        horloge.avancer(Duration.ofDays(6));
        taches.constaterLesRetards();
        assertThat(statut(p.numero())).isEqualTo("ANNULEE");
        assertThat(stock(variante)).isEqualTo(5);
    }

    @Test
    void avecUneSommeVerseeLaCommandeNEstJamaisAnnuleeAutomatiquementMaisPasseEnRetardATraiter() throws Exception {
        VarianteProduit variante = variante(300_000, 5);
        Passee p = commandeConfirmee(variante, true);
        horloge.avancer(Duration.ofDays(15 + 5));   // échéance n°2 + délai de grâce : pas encore en retard
        assertThat(taches.constaterLesRetards()).isZero();
        horloge.avancer(Duration.ofDays(1));
        assertThat(taches.constaterLesRetards()).isEqualTo(1);
        assertThat(taches.constaterLesRetards()).as("constaté une seule fois").isZero();
        horloge.avancer(Duration.ofDays(60));
        taches.constaterLesRetards();

        assertThat(statut(p.numero())).as("jamais annulée toute seule").isEqualTo("CONFIRMEE");
        assertThat(stock(variante)).isEqualTo(4);
        JsonNode retards = corps(envoyer(get("/api/admin/echeancier/retards"), null, admin(), null).andExpect(status().isOk()));
        assertThat(retards).hasSize(1);
        assertThat(retards.get(0).path("numero").asString()).isEqualTo(p.numero());
        assertThat(retards.get(0).path("verse").asLong()).isEqualTo(p.total() / 3);
        assertThat(retards.get(0).path("rang").asInt()).isEqualTo(2);
        assertThat(retards.get(0).path("telephone").asString()).isNotBlank();
    }

    @Test
    void lAdministrationProlongeLEcheanceEtLeRetardEstLeve() throws Exception {
        Passee p = commandeConfirmee(variante(300_000, 5), true);
        horloge.avancer(Duration.ofDays(21));
        taches.constaterLesRetards();
        long echeanceId = jdbc.sql("select e.id from echeance_commande e join commande c on c.id = e.commande_id "
                + "where c.numero = :n and e.rang = 2").param("n", p.numero()).query(Long.class).single();
        String chemin = "/api/admin/commandes/" + p.numero() + "/echeancier/prolongation";
        String nouvelle = horloge.instant().atZone(java.time.ZoneId.of("Africa/Dakar")).toLocalDate().plusDays(10).toString();

        // décision de l'administration : double authentification et motif obligatoires
        envoyer(post(chemin), null, accesSansReauthentification(utilisateur(Role.ADMIN)),
                "{\"echeanceId\":%d,\"nouvelleDate\":\"%s\",\"motif\":\"Le client attend sa paie\"}".formatted(echeanceId, nouvelle))
                .andExpect(status().isForbidden());
        envoyer(post(chemin), null, acces(utilisateur(Role.SERVICE_CLIENT)),
                "{\"echeanceId\":%d,\"nouvelleDate\":\"%s\",\"motif\":\"x\"}".formatted(echeanceId, nouvelle)).andExpect(status().isForbidden());
        envoyer(post(chemin), null, admin(), "{\"echeanceId\":%d,\"nouvelleDate\":\"%s\"}".formatted(echeanceId, nouvelle))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("MOTIF_REQUIS"));
        envoyer(post(chemin), null, admin(), "{\"echeanceId\":%d,\"nouvelleDate\":\"2020-01-01\",\"motif\":\"x\"}".formatted(echeanceId))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("DATE_INVALIDE"));
        envoyer(post(chemin), null, admin(),
                "{\"echeanceId\":%d,\"nouvelleDate\":\"%s\",\"motif\":\"Le client attend sa paie\"}".formatted(echeanceId, nouvelle))
                .andExpect(status().isNoContent());

        assertThat(jdbc.sql("select retard_depuis from commande where numero = :n").param("n", p.numero()).query(String.class)
                .optional().orElse(null)).isNull();
        assertThat(corps(envoyer(get("/api/admin/echeancier/retards"), null, admin(), null)).findValuesAsString("numero"))
                .doesNotContain(p.numero());
        assertThat(jdbc.sql("select count(*) from journal_administration where action = 'PROLONGATION_ECHEANCE' "
                + "and entite_id = :n").param("n", p.numero()).query(Long.class).single()).isEqualTo(1);
        // la nouvelle date rouvre le délai : plus de retard tout de suite
        assertThat(taches.constaterLesRetards()).isZero();
    }

    @Test
    void lAnnulationRemetLeStockEnVenteEtInscritCeQuiEstARembourserMoinsLesFrais() throws Exception {
        jdbc.sql("update reglage_echeancier set frais_dossier = 5000 where id = 1").update();
        VarianteProduit variante = variante(300_000, 5);
        Passee p = commandeConfirmee(variante, true);
        long verse = p.total() / 3;
        horloge.avancer(Duration.ofDays(21));
        taches.constaterLesRetards();
        String chemin = "/api/admin/commandes/" + p.numero() + "/echeancier/annulation";

        envoyer(post(chemin), null, accesSansReauthentification(utilisateur(Role.ADMIN)), "{\"motif\":\"Client injoignable\"}")
                .andExpect(status().isForbidden());
        envoyer(post(chemin), null, admin(), "{\"motif\":\"\"}").andExpect(status().isUnprocessableContent());
        envoyer(post(chemin), null, admin(), "{\"motif\":\"Le client renonce\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.verse").value(verse)).andExpect(jsonPath("$.fraisRetenus").value(5_000))
                .andExpect(jsonPath("$.aRembourser").value(verse - 5_000)).andExpect(jsonPath("$.statut").value("A_FAIRE"));
        assertThat(statut(p.numero())).isEqualTo("ANNULEE");
        assertThat(stock(variante)).isEqualTo(5);
        assertThat(compter("select count(*) from echeance_commande e join commande c on c.id = e.commande_id "
                + "where c.numero = ? and e.statut = 'A_PAYER'", p.numero())).isZero();
        // plus de retard à traiter, et la même décision ne se rejoue pas
        assertThat(corps(envoyer(get("/api/admin/echeancier/retards"), null, admin(), null))).isEmpty();
        envoyer(post(chemin), null, admin(), "{\"motif\":\"encore\"}").andExpect(status().isConflict());

        long id = corps(envoyer(get("/api/admin/echeancier/remboursements"), null, admin(), null)).get(0).path("id").asLong();
        String fait = "/api/admin/echeancier/remboursements/" + id + "/fait";
        envoyer(post(fait), null, admin(), "{\"reference\":\"\"}").andExpect(status().isUnprocessableContent());
        envoyer(post(fait), null, admin(), "{\"reference\":\"WAVE-REMB-1\"}").andExpect(status().isNoContent());
        envoyer(post(fait), null, admin(), "{\"reference\":\"WAVE-REMB-2\"}").andExpect(status().isConflict());
        assertThat(jdbc.sql("select statut || reference from remboursement_echeancier where id = :i").param("i", id)
                .query(String.class).single()).isEqualTo("FAITWAVE-REMB-1");
    }

    // ------------------------------------------------------------------ livraison

    @Test
    void uneCommandeEchelonneeNeSeLivreQueQuandToutEstPaye() throws Exception {
        Passee p = commandeConfirmee(variante(300_000, 5), true);
        assertThatThrownBy(() -> encaissement.livrer(p.numero(), "equipe", null, null))
                .isInstanceOf(ConflitException.class).hasMessageContaining("tous les versements");
        payerManuellement(p.numero(), 2, "TX-" + p.numero() + "-2");
        assertThatThrownBy(() -> encaissement.livrer(p.numero(), "equipe", null, null)).isInstanceOf(ConflitException.class);
        payerManuellement(p.numero(), 3, "TX-" + p.numero() + "-3");

        var resultat = encaissement.livrer(p.numero(), "equipe", null, null);
        assertThat(resultat.numeroFacture()).startsWith("FAC-");
        assertThat(statut(p.numero())).isEqualTo("LIVREE");

        // la facture finale rappelle chaque versement avec son reçu, et le reste dû
        byte[] pdf = factures.pdf(resultat.numeroFacture()).orElseThrow();
        String texte;
        try (var document = Loader.loadPDF(pdf)) {
            texte = new PDFTextStripper().getText(document).replaceAll("\s+", " ");
        }
        assertThat(texte).contains("Versements déjà reçus").contains("Total déjà versé").contains("facture soldée");
        var recus = jdbc.sql("select e.recu_numero from echeance_commande e join commande c on c.id = e.commande_id where c.numero = :n order by e.rang")
                .param("n", p.numero()).query(String.class).list();
        assertThat(recus).hasSize(3).allSatisfy(r -> assertThat(texte).contains(r));
    }
}
