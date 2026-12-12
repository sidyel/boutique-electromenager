package sn.boutique.commande;

import java.time.DayOfWeek;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.compte.modele.Role;
import sn.boutique.devis.LienDevis;
import sn.boutique.devis.TachesDevis;
import sn.boutique.installation.modele.Creneau;
import sn.boutique.installation.modele.Prestation;
import tools.jackson.databind.JsonNode;

/** Devis (E4) : demande, numérotation, versions, expiration, lien client, conversion en commande et stock. */
class DevisTest extends CommandeTestBase {

    private static final AtomicLong COMPTEUR = new AtomicLong(System.nanoTime() % 1_000_000 + 3_000_000);

    @Autowired
    private LienDevis liens;
    @Autowired
    private TachesDevis taches;
    @Autowired
    private sn.boutique.installation.service.LienRendezVous liensRendezVous;

    @AfterEach
    void liberer() {
        jdbc.sql("update devis set statut = 'EXPIRE' where statut = 'ENVOYE'").update();
        jdbc.sql("update visite_technique set statut = 'ANNULEE' where statut = 'PREVUE'").update();
        jdbc.sql("update rendez_vous set statut = 'ANNULE', a_appeler = null, technicien_id = null").update();
    }

    // ------------------------------------------------------------------ données

    private String telephone() {
        return "77%07d".formatted(COMPTEUR.incrementAndGet() % 10_000_000);
    }

    /** Une adresse réseau par appel : la limite par IP ne dépend pas des autres tests. */
    private ResultActions public_(MockHttpServletRequestBuilder requete, String ip, String corps) throws Exception {
        return envoyer(requete.with(r -> {
            r.setRemoteAddr(ip);
            return r;
        }), null, null, corps);
    }

    private String ip() {
        long n = COMPTEUR.incrementAndGet();
        return "10.%d.%d.%d".formatted(n >> 16 & 255, n >> 8 & 255, n & 255);
    }

    private String demande(String telephone, String piege) {
        return """
                {"typeProjet":"CHAMBRE_FROIDE","longueurCm":300,"largeurCm":200,"hauteurCm":250,"temperature":"NEGATIVE",
                 "usage":"poisson","zoneId":%d,"ville":"Dakar","quartier":"Médina","nom":"Awa Diop","telephone":"%s",
                 "siteWeb":"%s"}
                """.formatted(zoneId, telephone, piege);
    }

    private String equipe() {
        return acces(utilisateur(Role.ADMIN));
    }

    private Prestation prestation() {
        return enTransaction(e -> {
            Prestation p = new Prestation("D-" + Long.toString(COMPTEUR.incrementAndGet(), 36).toUpperCase(),
                    "Pose chambre froide", 150_000);
            e.persist(p);
            return p;
        });
    }

    private String saisie(VarianteProduit variante, int quantite, Prestation prestation, int duree, long remise) {
        return """
                {"nom":"Awa Diop","telephone":"%s","zoneId":%d,"ville":"Dakar","quartier":"Médina",
                 "objet":"Chambre froide négative","remise":%d,"dureeCreneaux":%d,"lignes":[
                   {"type":"PRODUIT","varianteId":%d,"quantite":%d},
                   {"type":"PRESTATION","prestationId":%d,"quantite":1},
                   {"type":"LIBRE","designation":"Fournitures","prixUnitaire":50000,"quantite":1}]}
                """.formatted(telephone(), zoneId, remise, duree, variante.getId(), quantite, prestation.getId());
    }

    private JsonNode devis(VarianteProduit variante, int quantite, int duree, long remise) throws Exception {
        return corps(envoyer(post("/api/admin/devis"), null, equipe(), saisie(variante, quantite, prestation(), duree, remise))
                .andExpect(status().isCreated()));
    }

    private JsonNode envoye(VarianteProduit variante, int quantite, int duree) throws Exception {
        long id = devis(variante, quantite, duree, 0).path("id").asLong();
        return corps(envoyer(post("/api/admin/devis/{id}/envoi", id), null, equipe(), null).andExpect(status().isOk()));
    }

    private static String chemin(JsonNode devis) {
        String lien = devis.path("lien").asString();
        return "/api/mon-devis/" + lien.substring(lien.lastIndexOf('/') + 1);
    }

    private ResultActions accepter(JsonNode devis) throws Exception {
        return public_(post(chemin(devis) + "/acceptation"), ip(), "{\"nom\":\"Awa Diop\",\"accepte\":true}");
    }

    private void verserLAcompte(String numero, String admin) throws Exception {
        envoyer(post("/api/admin/commandes/{n}/reglements", numero), null, admin,
                "{\"nature\":\"ACOMPTE\",\"montant\":100000,\"moyen\":\"ESPECES\"}").andExpect(status().isOk());
    }

    // ------------------------------------------------------------------ demande

    @Test
    void laDemandePubliqueEnregistreEtLeChampPiegeNEcritRien() throws Exception {
        String tel = telephone();
        JsonNode recue = corps(public_(post("/api/demandes-devis"), ip(), demande(tel, "")).andExpect(status().isCreated()));
        assertThat(recue.path("jetonPhotos").asString()).isNotBlank();
        assertThat(compter("select count(*) from demande_devis where telephone_client = ?", "+221" + tel)).isEqualTo(1);

        String robot = telephone();
        public_(post("/api/demandes-devis"), ip(), demande(robot, "http://spam.example")).andExpect(status().isCreated());
        assertThat(compter("select count(*) from demande_devis where telephone_client = ?", "+221" + robot)).isZero();
    }

    @Test
    void leTelephoneEstObligatoireEtLimiteATroisDemandesParJour() throws Exception {
        public_(post("/api/demandes-devis"), ip(), demande("", "")).andExpect(status().isBadRequest());
        String tel = telephone();
        for (int i = 0; i < 3; i++) {
            public_(post("/api/demandes-devis"), ip(), demande(tel, "")).andExpect(status().isCreated());
        }
        public_(post("/api/demandes-devis"), ip(), demande(tel, "")).andExpect(status().isTooManyRequests());
    }

    @Test
    void lesPhotosSontPriveesEtExigentLeJetonDeLaDemande() throws Exception {
        JsonNode recue = corps(public_(post("/api/demandes-devis"), ip(), demande(telephone(), "")));
        String chemin = "/api/demandes-devis/" + recue.path("reference").asString() + "/photos/" + java.util.UUID.randomUUID();
        envoyer(post(chemin).header("X-Jeton-Photos", "faux"), null, null, null).andExpect(status().isNotFound());
        JsonNode signature = corps(envoyer(post(chemin).header("X-Jeton-Photos", recue.path("jetonPhotos").asString()),
                null, null, null).andExpect(status().isOk()));
        assertThat(signature.path("parametres").path("type").asString()).isEqualTo("authenticated");
        assertThat(signature.path("parametres").path("public_id").asString()).contains("/devis/");
    }

    // ------------------------------------------------------------------ numérotation, versions

    @Test
    void laNumerotationSeSuitEtModifierUnDevisEnvoyeCreeUneVersion() throws Exception {
        VarianteProduit variante = variante(1_000_000, 10);
        String premier = devis(variante, 1, 4, 0).path("numero").asString();
        JsonNode second = devis(variante, 1, 4, 0);
        assertThat(premier).matches("DEV-\\d{4}-\\d{6}");
        long suite = Long.parseLong(premier.substring(9));
        assertThat(second.path("numero").asString()).endsWith("%06d".formatted(suite + 1));
        assertThat(second.path("total").asLong()).isEqualTo(1_200_000);
        assertThat(second.path("acompte").asLong()).isEqualTo(600_000);

        JsonNode v1 = corps(envoyer(post("/api/admin/devis/{id}/envoi", second.path("id").asLong()), null, equipe(), null));
        JsonNode v2 = corps(envoyer(put("/api/admin/devis/{id}", v1.path("id").asLong()), null, equipe(),
                saisie(variante, 2, prestation(), 4, 100_000)).andExpect(status().isOk()));

        assertThat(v2.path("numero").asString()).isEqualTo(v1.path("numero").asString() + "-v2");
        assertThat(v2.path("statut").asString()).isEqualTo("BROUILLON");
        assertThat(v2.path("total").asLong()).isEqualTo(2_100_000);
        assertThat(v2.path("versions").size()).isEqualTo(2);
        // l'ancienne reste lisible mais ne s'accepte plus
        public_(get(chemin(v1)), ip(), null).andExpect(status().isOk()).andExpect(jsonPath("$.remplace").value(true))
                .andExpect(jsonPath("$.peutRepondre").value(false));
        accepter(v1).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DEVIS_REMPLACE"));
    }

    @Test
    void lesPrixDuDevisNeSuiventPasLeCatalogue() throws Exception {
        VarianteProduit variante = variante(1_000_000, 5);
        JsonNode d = envoye(variante, 1, 1);
        jdbc.sql("update variante_produit set prix = 1500000 where id = :v").param("v", variante.getId()).update();

        accepter(d).andExpect(status().isOk());

        assertThat(jdbc.sql("""
                select l.prix_unitaire from ligne_commande l join devis x on x.commande_id = l.commande_id
                 where x.id = :d and l.type = 'PRODUIT'
                """).param("d", d.path("id").asLong()).query(Long.class).single()).isEqualTo(1_000_000);
    }

    @Test
    void lEditeurTrouveProduitsEtPrestations() throws Exception {
        Prestation pose = prestation();
        envoyer(get("/api/admin/devis/choix").param("q", pose.getCode()), null, equipe(), null).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].type").value("PRESTATION"));
    }

    // ------------------------------------------------------------------ lien et expiration

    @Test
    void leLienEstSigneEtUnBrouillonNExistePasPourLeClient() throws Exception {
        long brouillon = devis(variante(100_000, 5), 1, 1, 0).path("id").asLong();
        public_(get("/api/mon-devis/" + liens.jeton(brouillon)), ip(), null).andExpect(status().isNotFound());
        public_(get("/api/mon-devis/" + brouillon + ".signature-inventee"), ip(), null).andExpect(status().isNotFound());
    }

    @Test
    void aLaFinDeLaValiditeLeDevisExpireEtLeLienNeLeMontrePlus() throws Exception {
        JsonNode d = envoye(variante(100_000, 5), 1, 1);
        long id = d.path("id").asLong();
        horloge.avancer(Duration.ofDays(30));
        taches.expirer();
        public_(get(chemin(d)), ip(), null).andExpect(status().isOk());

        horloge.avancer(Duration.ofDays(1));
        public_(get(chemin(d)), ip(), null).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DEVIS_EXPIRE"));
        accepter(d).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DEVIS_EXPIRE"));
        taches.expirer();
        assertThat(jdbc.sql("select statut from devis where id = :d").param("d", id).query(String.class).single())
                .isEqualTo("EXPIRE");
    }

    @Test
    void laRelancePartUneSeuleFoisCinqJoursAvantLaFin() throws Exception {
        long id = envoye(variante(100_000, 5), 1, 1).path("id").asLong();
        horloge.avancer(Duration.ofDays(24));
        taches.relancer();
        assertThat(relance(id)).isFalse();
        horloge.avancer(Duration.ofDays(1));
        taches.relancer();
        assertThat(relance(id)).isTrue();
        assertThat(taches.relancer()).isZero();
    }

    private boolean relance(long devisId) {
        return jdbc.sql("select relance_envoyee_le is not null from devis where id = :d").param("d", devisId)
                .query(Boolean.class).single();
    }

    // ------------------------------------------------------------------ conversion, stock, règlements

    @Test
    void lAcceptationCreeUneCommandeUneSeuleFoisAvecStockEtRendezVous() throws Exception {
        VarianteProduit variante = variante(1_000_000, 5);
        JsonNode d = envoye(variante, 2, 6);

        public_(post(chemin(d) + "/acceptation"), ip(), "{\"nom\":\"Awa Diop\",\"accepte\":false}")
                .andExpect(status().isBadRequest());
        String numero = corps(accepter(d).andExpect(status().isOk())).path("commandeNumero").asString();
        accepter(d).andExpect(status().isOk()).andExpect(jsonPath("$.commandeNumero").value(numero));

        assertThat(stock(variante)).isEqualTo(3);
        assertThat(jdbc.sql("select statut || ' ' || mode_paiement || ' ' || total || ' ' || (expire_le is null) from commande "
                + "where numero = :n").param("n", numero).query(String.class).single())
                .isEqualTo("EN_ATTENTE_CONFIRMATION SUR_DEVIS 2200000 true");
        assertThat(jdbc.sql("select r.duree_creneaux from rendez_vous r join commande c on c.id = r.commande_id "
                + "where c.numero = :n").param("n", numero).query(Integer.class).single()).isEqualTo(6);
        assertThat(compter("select count(*) from journal_administration where action = 'DEVIS_ACCEPTE' and entite_id = ?",
                String.valueOf(d.path("id").asLong()))).isEqualTo(1);
    }

    @Test
    void leClientChoisitSaDateSeulementApresLAcompteMaisLEquipePeutLaFixer() throws Exception {
        String numero = corps(accepter(envoye(variante(500_000, 5), 1, 1))).path("commandeNumero").asString();
        String client = "/api/rendez-vous/" + liensRendezVous.jeton(rendezVous(numero));
        LocalDate date = LocalDate.ofInstant(horloge.instant(), Creneau.DAKAR).plusDays(9);
        if (date.getDayOfWeek() == DayOfWeek.SUNDAY) {
            date = date.plusDays(1);
        }
        String choix = "{\"date\":\"%s\",\"creneau\":\"MATIN\"}".formatted(date);

        envoyer(get(client), null, null, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.rendezVous.peutChoisir").value(false))
                .andExpect(jsonPath("$.rendezVous.message").value("Vous pourrez choisir votre date dès réception de l'acompte."))
                .andExpect(jsonPath("$.creneaux").isEmpty());
        envoyer(put(client), null, null, choix).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("ACOMPTE_ATTENDU"));
        String admin = equipe();
        envoyer(put("/api/admin/rendez-vous/{n}", numero), null, admin,
                "{\"date\":\"%s\",\"creneau\":\"MATIN\",\"forcer\":true}".formatted(date)).andExpect(status().is2xxSuccessful());

        verserLAcompte(numero, admin);
        envoyer(get(client), null, null, null).andExpect(jsonPath("$.rendezVous.peutChoisir").value(true));
    }

    @Test
    void sansAcompteDemandeLaDateSeChoisitDesLAcceptation() throws Exception {
        JsonNode brouillon = devis(variante(500_000, 5), 1, 1, 0);
        jdbc.sql("update devis set acompte_pourcent = 0 where id = :i").param("i", brouillon.path("id").asLong()).update();
        JsonNode d = corps(envoyer(post("/api/admin/devis/{id}/envoi", brouillon.path("id").asLong()), null, equipe(), null));
        String numero = corps(accepter(d)).path("commandeNumero").asString();

        envoyer(get("/api/rendez-vous/" + liensRendezVous.jeton(rendezVous(numero))), null, null, null)
                .andExpect(jsonPath("$.rendezVous.peutChoisir").value(true));
    }

    /** Le lien du rendez-vous se signe avec l'identifiant de la COMMANDE (pas celui du rendez-vous). */
    private long rendezVous(String numero) {
        return jdbc.sql("select id from commande where numero = :n").param("n", numero).query(Long.class).single();
    }

    @Test
    void leStockManquantNeBloquePasLAcceptationMaisBloqueLaLivraison() throws Exception {
        VarianteProduit variante = variante(500_000, 1);
        String numero = corps(accepter(envoye(variante, 3, 1)).andExpect(status().isOk())).path("commandeNumero").asString();
        assertThat(stock(variante)).isEqualTo(1);
        String admin = equipe();

        verserLAcompte(numero, admin);
        envoyer(post("/api/admin/commandes/{n}/expedier", numero), null, admin, null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STOCK_A_RESERVER"));
        envoyer(post("/api/admin/commandes/{n}/reservation-stock", numero), null, admin, null)
                .andExpect(status().isConflict());

        jdbc.sql("update variante_produit set stock = 4 where id = :v").param("v", variante.getId()).update();
        envoyer(post("/api/admin/commandes/{n}/reservation-stock", numero), null, admin, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.stockAReserver").isEmpty());
        assertThat(stock(variante)).isEqualTo(1);
        envoyer(post("/api/admin/commandes/{n}/expedier", numero), null, admin, null).andExpect(status().isOk());
    }

    @Test
    void lAnnulationNeRendQueLeStockReellementPris() throws Exception {
        VarianteProduit variante = variante(500_000, 1);
        String numero = corps(accepter(envoye(variante, 3, 1))).path("commandeNumero").asString();

        envoyer(post("/api/admin/commandes/{n}/annuler", numero), null, equipe(), "{\"motif\":\"CLIENT_A_ANNULE\"}")
                .andExpect(status().isOk());

        assertThat(stock(variante)).isEqualTo(1);
    }

    @Test
    void lAcompteConfirmeLaCommandeEtLeSoldeNeDepassePasLeReste() throws Exception {
        String numero = corps(accepter(envoye(variante(1_000_000, 5), 1, 1))).path("commandeNumero").asString();
        String admin = equipe();
        String chemin = "/api/admin/commandes/" + numero + "/reglements";
        String acompte = "{\"nature\":\"ACOMPTE\",\"montant\":600000,\"moyen\":\"WAVE\",\"reference\":\"TX-1\"}";

        envoyer(post(chemin), null, accesSansReauthentification(utilisateur(Role.ADMIN)), acompte).andExpect(status().isForbidden());
        envoyer(post(chemin), null, acces(utilisateur(Role.SERVICE_CLIENT)), acompte).andExpect(status().isForbidden());
        envoyer(post(chemin), null, admin, "{\"nature\":\"ACOMPTE\",\"montant\":600000,\"moyen\":\"WAVE\"}")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("REFERENCE_REQUISE"));
        envoyer(get("/api/admin/commandes/{n}", numero), null, admin, null).andExpect(jsonPath("$.acompteAttendu").value(true));
        // sans acompte, un appel ne suffit pas à confirmer
        envoyer(post("/api/admin/commandes/{n}/confirmer", numero), null, admin, null)
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("ACOMPTE_ATTENDU"));
        envoyer(post(chemin), null, admin, acompte).andExpect(status().isOk()).andExpect(jsonPath("$.resteDu").value(600_000));
        envoyer(get("/api/admin/commandes/{n}", numero), null, admin, null).andExpect(jsonPath("$.acompteAttendu").value(false));
        assertThat(jdbc.sql("select statut from commande where numero = :n").param("n", numero).query(String.class).single())
                .isEqualTo("CONFIRMEE");
        envoyer(post(chemin), null, admin, "{\"nature\":\"SOLDE\",\"montant\":600001,\"moyen\":\"ESPECES\"}")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("MONTANT_SUPERIEUR_AU_TOTAL"));

        envoyer(post("/api/admin/commandes/{n}/livrer", numero), null, admin, "{}").andExpect(status().isOk());
        assertThat(jdbc.sql("select f.total_ttc from facture f join commande c on c.id = f.commande_id where c.numero = :n")
                .param("n", numero).query(Long.class).single()).isEqualTo(1_200_000);
    }

    @Test
    void laRemiseDuDevisEstRepartieSurToutesLesLignesDeLaFacture() throws Exception {
        VarianteProduit variante = variante(1_000_000, 5);
        long id = devis(variante, 1, 1, 120_000).path("id").asLong();
        JsonNode d = corps(envoyer(post("/api/admin/devis/{id}/envoi", id), null, equipe(), null));
        String numero = corps(accepter(d)).path("commandeNumero").asString();
        String admin = equipe();
        verserLAcompte(numero, admin);
        envoyer(post("/api/admin/commandes/{n}/livrer", numero), null, admin, "{}").andExpect(status().isOk());

        var lignes = jdbc.sql("""
                        select l.remise_ttc from ligne_facture l join facture f on f.id = l.facture_id
                          join commande c on c.id = f.commande_id where c.numero = :n order by l.id
                        """).param("n", numero).query(Long.class).list();
        assertThat(lignes).containsExactly(100_000L, 15_000L, 5_000L);
    }

    @Test
    void leRefusGardeLeMotif() throws Exception {
        JsonNode d = envoye(variante(100_000, 5), 1, 1);
        public_(post(chemin(d) + "/refus"), ip(), "{\"motif\":\"Trop cher\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.statut").value("REFUSE"));
        accepter(d).andExpect(status().isConflict());
    }

    @Test
    void leDevisSeTelechargeEnPdf() throws Exception {
        JsonNode d = envoye(variante(100_000, 5), 1, 1);
        byte[] pdf = public_(get(chemin(d) + "/pdf"), ip(), null).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsByteArray();
        assertThat(new String(pdf, 0, 4, java.nio.charset.StandardCharsets.US_ASCII)).isEqualTo("%PDF");
    }

    @Test
    void unProduitSurDevisNeVaPasAuPanier() throws Exception {
        VarianteProduit variante = variante(2_000_000, 3);
        jdbc.sql("update produit set sur_devis = true where id = :p").param("p", variante.getProduit().getId()).update();

        envoyer(post("/api/panier/lignes"), null, null, "{\"varianteId\":%d,\"quantite\":1}".formatted(variante.getId()))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("PRODUIT_SUR_DEVIS"));
        envoyer(get("/api/produits/" + variante.getProduit().getSlug()), null, null, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.surDevis").value(true));
    }

    // ------------------------------------------------------------------ visite technique, longue pose

    @Test
    void laVisiteOccupeUnCreneauEtSonPrixDeductibleCompteDansLaCommande() throws Exception {
        JsonNode recue = corps(public_(post("/api/demandes-devis"), ip(), demande(telephone(), "")));
        long demande = jdbc.sql("select id from demande_devis where reference = :r")
                .param("r", recue.path("reference").asString()).query(Long.class).single();
        jdbc.sql("update zone_livraison set capacite_creneau = 1 where id = :z").param("z", zoneId).update();
        var ancien = jdbc.sql("select visite_prix from reglage_devis where id = 1").query(Long.class).single();
        jdbc.sql("update reglage_devis set visite_prix = 15000 where id = 1").update();
        try {
            String admin = equipe();
            LocalDate jour = LocalDate.ofInstant(horloge.instant(), Creneau.DAKAR).plusDays(10);
            String planification = "{\"date\":\"" + jour + "\",\"creneau\":\"MATIN\",\"forcer\":false}";
            jdbc.sql("delete from jour_ferme_hebdomadaire where jour = :j").param("j", jour.getDayOfWeek().getValue()).update();
            long visite = corps(envoyer(post("/api/admin/demandes-devis/{d}/visite", demande), null, admin, planification)
                    .andExpect(status().isOk())).path("id").asLong();
            JsonNode autre = corps(public_(post("/api/demandes-devis"), ip(), demande(telephone(), "")));
            long autreId = jdbc.sql("select id from demande_devis where reference = :r")
                    .param("r", autre.path("reference").asString()).query(Long.class).single();
            envoyer(post("/api/admin/demandes-devis/{d}/visite", autreId), null, admin, planification)
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CRENEAU_COMPLET"));

            envoyer(post("/api/admin/visites/{v}/reglement", visite), null, admin, "{\"moyen\":\"ESPECES\"}")
                    .andExpect(status().isOk());
            VarianteProduit variante = variante(100_000, 5);
            String saisie = saisie(variante, 1, prestation(), 1, 0).replaceFirst("\\{", "{\"demandeId\":" + demande + ",");
            long id = corps(envoyer(post("/api/admin/devis"), null, admin, saisie)).path("id").asLong();
            String numero = corps(accepter(corps(envoyer(post("/api/admin/devis/{id}/envoi", id), null, admin, null))))
                    .path("commandeNumero").asString();

            envoyer(get("/api/admin/commandes/{n}/reglements", numero), null, admin, null).andExpect(status().isOk())
                    .andExpect(jsonPath("$.regle").value(15_000)).andExpect(jsonPath("$.reglements[0].nature").value("VISITE"));
        } finally {
            jdbc.sql("update reglage_devis set visite_prix = :p where id = 1").param("p", ancien).update();
        }
    }
}
