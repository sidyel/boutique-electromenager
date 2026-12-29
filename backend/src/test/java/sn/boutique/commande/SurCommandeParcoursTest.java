package sn.boutique.commande;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.commande.service.ExpirationCommandes;
import sn.boutique.compte.modele.Role;
import sn.boutique.echeancier.LienEcheancier;
import sn.boutique.installation.service.DisponibiliteService;
import sn.boutique.installation.service.LivraisonPrevueService;
import sn.boutique.surcommande.TachesSurCommande;
import tools.jackson.databind.JsonNode;

/**
 * Vente sur commande (C3) : vérification, demande d'acompte, date limite, annulation suspendue, versement, date
 * promise, arrivée, report et demande d'annulation, réouverture après un paiement tardif. Chaque étape vérifie
 * {@code expire_le}, seule heure que l'annulation automatique regarde.
 */
class SurCommandeParcoursTest extends CommandeTestBase {

    private static final AtomicLong COMPTEUR = new AtomicLong(System.nanoTime() % 1_000_000 + 5_000_000);
    private static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");

    @Autowired
    ExpirationCommandes expiration;
    @Autowired
    TachesSurCommande taches;
    @Autowired
    LienEcheancier liensVersements;
    @Autowired
    LivraisonPrevueService livraisonPrevue;
    @Autowired
    DisponibiliteService disponibilites;

    private record Creee(String numero, String jeton, String telephone, VarianteProduit enStock, VarianteProduit aCommander) {
    }

    private Creee creer() throws Exception {
        jdbc.sql("""
                update parametres_site set vente_sur_commande_active = true, numero_marchand_wave = '771234567',
                       numero_marchand_orange_money = null, sur_commande_acompte_pourcent = 50, sur_commande_quantite_max = 2,
                       sur_commande_delai_verification_heures = 24, sur_commande_delai_acompte_heures = 48,
                       sur_commande_delai_annulation_heures = 24
                 where id = 1
                """).update();
        VarianteProduit enStock = variante(50_000, 5);
        VarianteProduit aCommander = variante(400_001, 0);
        jdbc.sql("update variante_produit set sur_commande = true, delai_sur_commande_jours = 21 where id = :id")
                .param("id", aCommander.getId()).update();
        jdbc.sql("update produit set actif = true where id = :p").param("p", aCommander.getProduit().getId()).update();
        String jeton = panierAvec(enStock, 1);
        ajouterAuPanier(jeton, aCommander, 1).andExpect(status().isOk());
        long total = totalDuPanier(jeton) + 2_000;
        String tel = "77%07d".formatted(COMPTEUR.incrementAndGet() % 10_000_000);
        String corps = requete(tel, "ACOMPTE_SOLDE", total).replace("\"totalAttendu\"", "\"paiementComplet\":false,\"totalAttendu\"");
        var resultat = commander(jeton, null, cle(), corps).andReturn().getResponse();
        assertThat(resultat.getStatus()).as(resultat.getContentAsString()).isEqualTo(201);
        JsonNode reponse = jsonMapper.readTree(resultat.getContentAsString());
        return new Creee(reponse.get("numero").asString(), reponse.get("jetonSuivi").asString(), tel, enStock, aCommander);
    }

    private Instant expireLe(String numero) {
        OffsetDateTime d = jdbc.sql("select expire_le from commande where numero = :n").param("n", numero)
                .query(OffsetDateTime.class).optional().orElse(null);
        return d == null ? null : d.toInstant();
    }

    private String etape(String numero) {
        return jdbc.sql("select sur_commande_etape from commande where numero = :n").param("n", numero)
                .query(String.class).single();
    }

    private org.springframework.test.web.servlet.ResultActions admin(String numero, String action, Role role, String corps)
            throws Exception {
        return envoyer(post("/api/admin/commandes/{n}/sur-commande/" + action, numero), null, acces(utilisateur(role)), corps);
    }

    private long echeance(String numero, int rang) {
        return jdbc.sql("select e.id from echeance_commande e join commande c on c.id = e.commande_id where c.numero = :n and e.rang = :r")
                .param("n", numero).param("r", rang).query(Long.class).single();
    }

    private void verserAcompte(String numero) throws Exception {
        envoyer(post("/api/admin/commandes/{n}/echeancier/versements", numero), null, acces(utilisateur(Role.ADMIN)),
                "{\"echeanceId\":%d,\"moyen\":\"WAVE\",\"reference\":\"W-%s\"}".formatted(echeance(numero, 1), numero))
                .andExpect(status().isOk());
    }

    private void attendreMessage(String telephone, String texte) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            if (notifications.envois().stream().anyMatch(e -> e.telephone().equals("+221" + telephone) && e.message().contains(texte))) {
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Aucun message à " + telephone + " ne contient « " + texte + " »");
    }

    // ------------------------------------------------------------------ demande d'acompte et date limite

    @Test
    void demandeDAcompteFixeLaLimiteEtLAnnulationVingtQuatreHeuresPlusTard() throws Exception {
        Creee c = creer();
        assertThat(expireLe(c.numero())).as("à vérifier : aucune heure limite").isNull();

        // Rien ne se paie en ligne avant la vérification
        fournisseur.configurer(true);
        envoyer(post("/api/echeancier/{j}/paiement", liensVersements.jeton(
                        jdbc.sql("select id from commande where numero = :n").param("n", c.numero()).query(Long.class).single())),
                null, null, null)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("VERIFICATION_EN_COURS"));

        // La gestion du stock ne suit pas les commandes ; la relation client, si
        admin(c.numero(), "demande-acompte", Role.GESTIONNAIRE_STOCK, null).andExpect(status().isForbidden());
        Instant avant = horloge.instant();
        admin(c.numero(), "demande-acompte", Role.SERVICE_CLIENT, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.etape").value("ACOMPTE_DEMANDE"))
                .andExpect(jsonPath("$.premierVersement").value(226_001));
        assertThat(etape(c.numero())).isEqualTo("ACOMPTE_DEMANDE");
        assertThat(expireLe(c.numero())).isEqualTo(avant.plus(Duration.ofHours(72)));
        attendreMessage(c.telephone(), "versez l'acompte de 226");
        attendreMessage(c.telephone(), "Wave au 771234567");
        admin(c.numero(), "demande-acompte", Role.SERVICE_CLIENT, null).andExpect(status().isConflict());

        // Limite passée : client et équipe prévenus une seule fois, la commande n'est pas encore annulée
        horloge.avancer(Duration.ofHours(49));
        assertThat(taches.prevenirLimitesDepassees()).isGreaterThanOrEqualTo(1);
        assertThat(taches.prevenirLimitesDepassees()).isZero();
        attendreMessage(c.telephone(), "Le délai pour verser l'acompte");
        expiration.expirer();
        assertThat(statut(c.numero())).isEqualTo("EN_ATTENTE_PAIEMENT");

        // 24 h après la limite, sans « Paiement à vérifier » : annulée
        horloge.avancer(Duration.ofHours(24));
        expiration.expirer();
        assertThat(statut(c.numero())).isEqualTo("ANNULEE");
        assertThat(expireLe(c.numero())).isNull();
        assertThat(stock(c.enStock())).as("article en stock remis en vente").isEqualTo(5);
    }

    @Test
    void paiementAVerifierOuJAiPayeSuspendentLAnnulation() throws Exception {
        Creee equipe = creer();
        admin(equipe.numero(), "demande-acompte", Role.SERVICE_CLIENT, null).andExpect(status().isOk());
        admin(equipe.numero(), "paiement-a-verifier", Role.SERVICE_CLIENT, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.paiementAVerifierLe").isNotEmpty());
        assertThat(expireLe(equipe.numero())).isNull();

        Creee client = creer();
        admin(client.numero(), "demande-acompte", Role.SERVICE_CLIENT, null).andExpect(status().isOk());
        envoyer(post("/api/commandes/suivi/{j}/sur-commande/paiement-declare", client.jeton()), null, null, "{\"texte\":\"\"}")
                .andExpect(status().isUnprocessableContent());
        envoyer(post("/api/commandes/suivi/{j}/sur-commande/paiement-declare", client.jeton()), null, null,
                "{\"texte\":\"WAVE-123456\"}").andExpect(status().isNoContent());
        assertThat(expireLe(client.numero())).isNull();
        JsonNode suivi = corps(mockMvc.perform(get("/api/commandes/suivi/{j}/sur-commande", client.jeton())).andExpect(status().isOk()));
        assertThat(suivi.get("paiementDeclare").asBoolean()).isTrue();

        horloge.avancer(Duration.ofDays(10));
        assertThat(taches.prevenirLimitesDepassees()).as("paiement à vérifier : pas de relance").isZero();
        expiration.expirer();
        assertThat(statut(equipe.numero())).isEqualTo("EN_ATTENTE_PAIEMENT");
        assertThat(statut(client.numero())).isEqualTo("EN_ATTENTE_PAIEMENT");
    }

    @Test
    void laVerificationEnRetardAlerteLEquipeUneSeuleFois() throws Exception {
        Creee c = creer();
        horloge.avancer(Duration.ofHours(25));
        assertThat(taches.alerterVerificationsEnRetard()).isGreaterThanOrEqualTo(1);
        assertThat(jdbc.sql("select sur_commande_alerte_le is not null from commande where numero = :n").param("n", c.numero())
                .query(Boolean.class).single()).isTrue();
        assertThat(taches.alerterVerificationsEnRetard()).isZero();
        assertThat(statut(c.numero())).isEqualTo("EN_ATTENTE_PAIEMENT");
    }

    // ------------------------------------------------------------------ versement, date promise, arrivée, report

    @Test
    void lAcompteConfirmeEtLaDatePromiseSuitLeDelaiPuisLArriveeEtLeReport() throws Exception {
        Creee c = creer();
        admin(c.numero(), "demande-acompte", Role.SERVICE_CLIENT, null).andExpect(status().isOk());
        verserAcompte(c.numero());
        assertThat(statut(c.numero())).isEqualTo("CONFIRMEE");
        assertThat(etape(c.numero())).isEqualTo("ACOMPTE_RECU");
        assertThat(expireLe(c.numero())).isNull();

        long id = jdbc.sql("select id from commande where numero = :n").param("n", c.numero()).query(Long.class).single();
        LocalDate attendue = disponibilites.livraisonEstimee(horloge.instant().atZone(DAKAR).toLocalDate().plusDays(21), 0);
        assertThat(livraisonPrevue.lire(id)).hasValueSatisfying(l -> assertThat(l.date()).isEqualTo(attendue));

        // La préparation attend l'appareil
        envoyer(post("/api/admin/commandes/{n}/preparer", c.numero()), null, acces(utilisateur(Role.SERVICE_CLIENT)), null)
                .andExpect(status().isConflict());

        // Report du fournisseur : le client peut demander l'annulation
        JsonNode suivi = corps(mockMvc.perform(get("/api/commandes/suivi/{j}/sur-commande", c.jeton())).andExpect(status().isOk()));
        assertThat(suivi.get("peutDemanderAnnulation").asBoolean()).isFalse();
        envoyer(post("/api/commandes/suivi/{j}/sur-commande/demande-annulation", c.jeton()), null, null, null)
                .andExpect(status().isConflict());
        jdbc.sql("update commande set date_livraison_prevue = :d where id = :i")
                .param("d", java.sql.Date.valueOf(attendue.plusDays(10))).param("i", id).update();
        suivi = corps(mockMvc.perform(get("/api/commandes/suivi/{j}/sur-commande", c.jeton())).andExpect(status().isOk()));
        assertThat(suivi.get("peutDemanderAnnulation").asBoolean()).isTrue();
        envoyer(post("/api/commandes/suivi/{j}/sur-commande/demande-annulation", c.jeton()), null, null, null)
                .andExpect(status().isNoContent());
        assertThat(jdbc.sql("select annulation_demandee_le is not null from commande where id = :i").param("i", id)
                .query(Boolean.class).single()).isTrue();

        // Annulation avec remboursement intégral (aucun frais), réservée à l'administration
        admin(c.numero(), "annulation-remboursement", Role.SERVICE_CLIENT, "{\"texte\":\"Retard fournisseur\"}")
                .andExpect(status().isForbidden());
        admin(c.numero(), "annulation-remboursement", Role.ADMIN, "{\"texte\":\"Retard fournisseur\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.fraisRetenus").value(0))
                .andExpect(jsonPath("$.aRembourser").value(226_001));
        assertThat(statut(c.numero())).isEqualTo("ANNULEE");
    }

    @Test
    void lArriveeReserveLeStockAttendu() throws Exception {
        Creee c = creer();
        admin(c.numero(), "demande-acompte", Role.SERVICE_CLIENT, null).andExpect(status().isOk());
        verserAcompte(c.numero());
        jdbc.sql("update variante_produit set stock = 3 where id = :v").param("v", c.aCommander().getId()).update();
        admin(c.numero(), "arrivee", Role.SERVICE_CLIENT, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.attendAppareil").value(false));
        assertThat(stock(c.aCommander())).isEqualTo(2);
        admin(c.numero(), "arrivee", Role.SERVICE_CLIENT, null).andExpect(status().isConflict());
        attendreMessage(c.telephone(), "Votre appareil est arrivé");
    }

    // ------------------------------------------------------------------ annulation et réouverture

    @Test
    void indisponibleChezLeFournisseurLaCommandeEstAnnuleeSansRienDevoir() throws Exception {
        Creee c = creer();
        assertThat(stock(c.enStock())).isEqualTo(4);
        admin(c.numero(), "annulation", Role.SERVICE_CLIENT, "{\"texte\":\"Modèle arrêté par le fabricant\"}")
                .andExpect(status().isNoContent());
        assertThat(statut(c.numero())).isEqualTo("ANNULEE");
        assertThat(stock(c.enStock())).isEqualTo(5);
        assertThat(compter("""
                select count(*) from echeance_commande e join commande c on c.id = e.commande_id
                 where c.numero = ? and e.statut = 'A_PAYER'""", c.numero())).isZero();
        attendreMessage(c.telephone(), "demandez-nous un devis");
    }

    @Test
    void unPaiementTardifPermetDeRouvrirLaCommande() throws Exception {
        Creee c = creer();
        admin(c.numero(), "demande-acompte", Role.SERVICE_CLIENT, null).andExpect(status().isOk());
        horloge.avancer(Duration.ofHours(73));
        expiration.expirer();
        assertThat(statut(c.numero())).isEqualTo("ANNULEE");
        assertThat(stock(c.enStock())).isEqualTo(5);

        admin(c.numero(), "reouverture", Role.SERVICE_CLIENT, null).andExpect(status().isForbidden());
        admin(c.numero(), "reouverture", Role.ADMIN, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.etape").value("ACOMPTE_DEMANDE"));
        assertThat(statut(c.numero())).isEqualTo("EN_ATTENTE_PAIEMENT");
        assertThat(expireLe(c.numero())).as("réouverte : plus d'annulation automatique").isNull();
        assertThat(stock(c.enStock())).isEqualTo(4);
        verserAcompte(c.numero());
        assertThat(statut(c.numero())).isEqualTo("CONFIRMEE");
    }

    // ------------------------------------------------------------------ à acheter chez le fournisseur (C4)

    private JsonNode aAcheter(Role role, String numero) throws Exception {
        JsonNode liste = corps(envoyer(get("/api/admin/sur-commande/a-acheter"), null, acces(utilisateur(role)), null)
                .andExpect(status().isOk()));
        for (JsonNode l : liste) {
            if (l.get("numero").asString().equals(numero)) {
                return l;
            }
        }
        return null;
    }

    @Test
    void laListeAAcheterMontreLeRetardEtCacheLePrixDAchatHorsAdministration() throws Exception {
        Creee c = creer();
        JsonNode ligne = aAcheter(Role.GESTIONNAIRE_STOCK, c.numero());
        assertThat(ligne.get("etape").asString()).isEqualTo("A_VERIFIER");
        assertThat(ligne.get("acompteRecuLe").isNull()).isTrue();
        long ligneId = ligne.get("ligneId").asLong();

        admin(c.numero(), "demande-acompte", Role.SERVICE_CLIENT, null).andExpect(status().isOk());
        verserAcompte(c.numero());
        ligne = aAcheter(Role.SERVICE_CLIENT, c.numero());
        assertThat(ligne.get("sku").asString()).isEqualTo(c.aCommander().getSku());
        assertThat(ligne.get("delaiJours").asInt()).isEqualTo(21);
        assertThat(ligne.get("joursRetard").asInt()).isZero();
        LocalDate promise = LocalDate.parse(ligne.get("datePromise").asString());

        // Prix d'achat et fournisseur : administration seulement, en lecture comme en écriture
        String achat = "{\"prixAchat\":310000,\"fournisseur\":\"Grossiste Dakar\"}";
        for (Role role : new Role[] {Role.SERVICE_CLIENT, Role.GESTIONNAIRE_STOCK}) {
            envoyer(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                    "/api/admin/sur-commande/lignes/{id}/achat", ligneId), null, acces(utilisateur(role)), achat)
                    .andExpect(status().isForbidden());
        }
        envoyer(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                "/api/admin/sur-commande/lignes/{id}/achat", ligneId), null, acces(utilisateur(Role.ADMIN)),
                "{\"prixAchat\":-1}").andExpect(status().isUnprocessableContent());
        envoyer(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                "/api/admin/sur-commande/lignes/{id}/achat", ligneId), null, acces(utilisateur(Role.ADMIN)), achat)
                .andExpect(status().isOk()).andExpect(jsonPath("$.prixAchat").value(310_000));
        assertThat(aAcheter(Role.ADMIN, c.numero()).get("fournisseur").asString()).isEqualTo("Grossiste Dakar");
        JsonNode vueStock = aAcheter(Role.GESTIONNAIRE_STOCK, c.numero());
        assertThat(vueStock.get("prixAchat").isNull()).isTrue();
        assertThat(vueStock.get("fournisseur").isNull()).isTrue();

        // Date promise dépassée : le retard se compte en jours
        long jours = java.time.temporal.ChronoUnit.DAYS.between(horloge.instant().atZone(DAKAR).toLocalDate(), promise) + 3;
        horloge.avancer(Duration.ofDays(jours));
        assertThat(aAcheter(Role.SERVICE_CLIENT, c.numero()).get("joursRetard").asInt()).isEqualTo(3);

        // Arrivé : la ligne sort de la liste
        jdbc.sql("update variante_produit set stock = 1 where id = :v").param("v", c.aCommander().getId()).update();
        admin(c.numero(), "arrivee", Role.SERVICE_CLIENT, null).andExpect(status().isOk());
        assertThat(aAcheter(Role.SERVICE_CLIENT, c.numero())).isNull();
    }
}
