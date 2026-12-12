package sn.boutique.commande;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.compte.modele.Role;
import sn.boutique.compte.modele.Utilisateur;
import sn.boutique.installation.modele.Creneau;
import sn.boutique.support.FauxStockageMedia;
import tools.jackson.databind.JsonNode;

/**
 * Après-vente depuis « Mon compte » (E7) : garantie calculée par le serveur, demande rattachée au client seul,
 * intervention planifiée puis menée par le technicien (circuit de l'installation), encaissement si payant, refus motivé.
 */
class SavDepuisLeCompteTest extends CommandeTestBase {

    private static final AtomicLong COMPTEUR = new AtomicLong(System.nanoTime() % 1_000_000 + 4_000_000);

    @Autowired
    FauxStockageMedia stockage;

    private List<Integer> joursHebdomadaires;

    @BeforeEach
    void ouvrirTousLesJours() {
        joursHebdomadaires = jdbc.sql("select jour from jour_ferme_hebdomadaire").query(Integer.class).list();
        jdbc.sql("delete from jour_ferme_hebdomadaire").update();
    }

    @AfterEach
    void remettreEnEtat() {
        joursHebdomadaires.forEach(j -> jdbc.sql("insert into jour_ferme_hebdomadaire (jour) values (:j)").param("j", j).update());
        jdbc.sql("update rendez_vous set statut = 'ANNULE', a_appeler = null, technicien_id = null").update();
        jdbc.sql("delete from encaissement_technicien").update();
    }

    private record Livree(Utilisateur client, long commandeId, String numero, long ligneId, long produitId) {
    }

    /** Commande livrée il y a {@code joursDepuisLivraison} jours, au nom d'un compte client. */
    private Livree livree(int garantieMois, int joursDepuisLivraison) throws Exception {
        VarianteProduit variante = variante(100_000, 50);
        jdbc.sql("update produit set garantie_mois = :g where id = :id").param("g", garantieMois)
                .param("id", variante.getProduit().getId()).update();
        String jeton = panierAvec(variante, 1);
        long total = corps(mockMvc.perform(get("/api/panier?zone=" + zoneId)
                .cookie(new jakarta.servlet.http.Cookie(COOKIE, jeton)))).path("total").asLong();
        String telephone = "76%07d".formatted(COMPTEUR.incrementAndGet() % 10_000_000);
        JsonNode reponse = corps(commander(jeton, null, cle(), requete(telephone, "A_LA_LIVRAISON", total, "Awa Diop", null))
                .andExpect(status().isCreated()));
        String numero = reponse.path("numero").asString();
        long id = jdbc.sql("select id from commande where numero = :n").param("n", numero).query(Long.class).single();
        Utilisateur client = utilisateur(Role.CLIENT);
        jdbc.sql("update commande set statut = 'LIVREE', expire_le = null, utilisateur_id = :u where id = :c")
                .param("u", client.getId()).param("c", id).update();
        jdbc.sql("insert into historique_statut_commande (commande_id, ancien_statut, nouveau_statut, auteur, date_creation) "
                        + "values (:c, 'EXPEDIEE', 'LIVREE', 'test', :d)").param("c", id)
                .param("d", Timestamp.from(horloge.instant().minus(joursDepuisLivraison, ChronoUnit.DAYS))).update();
        long ligne = jdbc.sql("select id from ligne_commande where commande_id = :c and type = 'PRODUIT'").param("c", id)
                .query(Long.class).single();
        return new Livree(client, id, numero, ligne, variante.getProduit().getId());
    }

    private JsonNode garantie(Livree l, String objet) throws Exception {
        return corps(envoyer(get("/api/compte/sav/garantie?commande=" + l.numero() + "&ligne=" + l.ligneId() + "&objet=" + objet),
                null, acces(l.client()), null).andExpect(status().isOk()));
    }

    @Test
    void lAppareilEstCouvertParLaGarantieDuFabricantPuisPayant() throws Exception {
        Livree sous = livree(24, 30);
        JsonNode couvert = garantie(sous, "APPAREIL");
        assertThat(couvert.path("garantie").asString()).isEqualTo("FABRICANT");
        assertThat(couvert.path("payante").asBoolean()).isFalse();
        assertThat(couvert.path("jusquAu").asString()).isNotBlank();

        Livree expiree = livree(12, 400);
        JsonNode payant = garantie(expiree, "APPAREIL");
        assertThat(payant.path("garantie").asString()).isEqualTo("HORS_GARANTIE");
        assertThat(payant.path("payante").asBoolean()).isTrue();

        // un entretien est toujours payant, et l'installation que nous n'avons pas faite n'est pas garantie
        assertThat(garantie(sous, "ENTRETIEN").path("payante").asBoolean()).isTrue();
        assertThat(garantie(sous, "INSTALLATION").path("garantie").asString()).isEqualTo("HORS_GARANTIE");
    }

    @Test
    void laGarantieDInstallationCourtDouzeMoisApresLaFinDeLIntervention() throws Exception {
        Livree l = livree(0, 30);
        long rdv = jdbc.sql("""
                insert into rendez_vous (commande_id, zone_id, statut, date_rdv, creneau, duree_creneaux, date_creation, date_modification)
                values (:c, :z, 'PREVU', current_date, 'MATIN', 1, now(), now()) returning id
                """).param("c", l.commandeId()).param("z", zoneId).query(Long.class).single();
        Utilisateur tech = utilisateur(Role.TECHNICIEN);
        jdbc.sql("insert into intervention (rendez_vous_id, technicien_id, etape, terminee_le, signataire) values (:r, :t, 'TERMINEE', :d, 'Awa')")
                .param("r", rdv).param("t", tech.getId()).param("d", Timestamp.from(horloge.instant().minus(60, ChronoUnit.DAYS))).update();
        JsonNode couverte = garantie(l, "INSTALLATION");
        assertThat(couverte.path("garantie").asString()).isEqualTo("INSTALLATION");
        assertThat(couverte.path("payante").asBoolean()).isFalse();

        jdbc.sql("update intervention set terminee_le = :d where rendez_vous_id = :r")
                .param("d", Timestamp.from(horloge.instant().minus(500, ChronoUnit.DAYS))).param("r", rdv).update();
        assertThat(garantie(l, "INSTALLATION").path("payante").asBoolean()).isTrue();
    }

    @Test
    void uneDemandeSeVoitSeulementDansLeCompteDeSonAuteur() throws Exception {
        Livree l = livree(24, 10);
        String corps = "{\"commande\":\"%s\",\"ligneId\":%d,\"objet\":\"APPAREIL\",\"description\":\"Le compresseur ne démarre plus depuis hier.\"}"
                .formatted(l.numero(), l.ligneId());
        JsonNode creee = corps(envoyer(post("/api/compte/sav"), null, acces(l.client()), corps).andExpect(status().isCreated()));
        long id = creee.path("id").asLong();
        assertThat(creee.path("statut").asString()).isEqualTo("OUVERTE");
        assertThat(creee.path("garantie").asString()).isEqualTo("FABRICANT");

        Utilisateur autre = utilisateur(Role.CLIENT);
        envoyer(get("/api/compte/sav/" + id), null, acces(autre), null).andExpect(status().isNotFound());
        envoyer(post("/api/compte/sav"), null, acces(autre), corps).andExpect(status().isNotFound());
        assertThat(corps(envoyer(get("/api/compte/sav"), null, acces(autre), null)).size()).isZero();
        assertThat(corps(envoyer(get("/api/compte/sav"), null, acces(l.client()), null)).size()).isEqualTo(1);
        envoyer(get("/api/compte/sav"), null, null, null).andExpect(status().isUnauthorized());
    }

    @Test
    void lesPhotosDuClientSontPriveesEtDoiventEtreArrivees() throws Exception {
        Livree l = livree(24, 10);
        UUID cle = UUID.randomUUID();
        JsonNode signature = corps(envoyer(post("/api/compte/sav/photos/signature"), null, acces(l.client()),
                "{\"cle\":\"%s\"}".formatted(cle)).andExpect(status().isOk()));
        assertThat(signature.path("parametres").isObject()).isTrue();
        String corps = "{\"commande\":\"%s\",\"ligneId\":%d,\"objet\":\"APPAREIL\",\"description\":\"Voyant rouge allumé en permanence.\",\"photos\":[\"%s\"]}"
                .formatted(l.numero(), l.ligneId(), cle);
        // le fichier n'est pas arrivé dans le stockage : la demande est refusée
        envoyer(post("/api/compte/sav"), null, acces(l.client()), corps).andExpect(status().isConflict());
        // une fois arrivé, il est enregistré comme fichier privé, dans le dossier sav du compte
        stockage.recevoirPhotoPrivee("dev/electromenager/sav/" + l.client().getId() + "/" + cle);
        JsonNode creee = corps(envoyer(post("/api/compte/sav"), null, acces(l.client()), corps).andExpect(status().isCreated()));
        assertThat(creee.path("photos").size()).isEqualTo(1);
        assertThat(jdbc.sql("select photos_privees::text from demande_sav where id = :i").param("i", creee.path("id").asLong())
                .query(String.class).single()).contains("/sav/" + l.client().getId() + "/" + cle);
    }

    @Test
    void interventionPlanifieePuisMeneeParLeTechnicienEtEncaisseeSiPayante() throws Exception {
        Livree l = livree(12, 400); // hors garantie : payante
        JsonNode creee = corps(envoyer(post("/api/compte/sav"), null, acces(l.client()),
                "{\"commande\":\"%s\",\"ligneId\":%d,\"objet\":\"APPAREIL\",\"description\":\"Ne refroidit plus du tout.\"}"
                        .formatted(l.numero(), l.ligneId())).andExpect(status().isCreated()));
        long id = creee.path("id").asLong();
        assertThat(creee.path("payante").asBoolean()).isTrue();

        Utilisateur equipe = utilisateur(Role.SERVICE_CLIENT);
        Utilisateur tech = utilisateur(Role.TECHNICIEN);
        LocalDate jour = LocalDate.ofInstant(horloge.instant(), Creneau.DAKAR).plusDays(2);
        JsonNode planifiee = corps(envoyer(post("/api/admin/sav/" + id + "/intervention"), null, acces(equipe),
                "{\"date\":\"%s\",\"creneau\":\"MATIN\",\"technicienId\":%d}".formatted(jour, tech.getId())).andExpect(status().isOk()));
        assertThat(planifiee.path("statut").asString()).isEqualTo("PLANIFIEE");
        assertThat(planifiee.path("passage").path("date").asString()).isEqualTo(jour.toString());
        long rdv = planifiee.path("passage").path("rendezVousId").asLong();
        // le client voit la date prévue
        assertThat(corps(envoyer(get("/api/compte/sav/" + id), null, acces(l.client()), null)).path("passage").path("date").asString())
                .isEqualTo(jour.toString());
        // une installation de la même commande reste possible : le rendez-vous SAV n'est pas un rendez-vous d'installation
        assertThat(jdbc.sql("select count(*) from rendez_vous where commande_id = :c and type = 'INSTALLATION'")
                .param("c", l.commandeId()).query(Long.class).single()).isZero();

        // le jour venu, le technicien le voit dans sa tournée et le mène à son terme
        jdbc.sql("update rendez_vous set date_rdv = :d where id = :r").param("d", java.sql.Date.valueOf(
                LocalDate.ofInstant(horloge.instant(), Creneau.DAKAR))).param("r", rdv).update();
        String jetonTech = acces(tech);
        JsonNode tournee = corps(envoyer(get("/api/technicien/interventions"), null, jetonTech, null).andExpect(status().isOk()));
        assertThat(tournee.path("interventions").size()).isEqualTo(1);
        assertThat(tournee.path("interventions").get(0).path("aEncaisser").asLong()).isGreaterThanOrEqualTo(0);
        envoyer(post("/api/technicien/interventions/" + rdv + "/actions"), null, jetonTech,
                "{\"cle\":\"%s\",\"type\":\"EN_ROUTE\"}".formatted(UUID.randomUUID())).andExpect(status().isOk());
        assertThat(statut(id)).isEqualTo("EN_COURS");
        // sans l'attestation du client, rien ne se termine
        envoyer(post("/api/technicien/interventions/" + rdv + "/actions"), null, jetonTech,
                "{\"cle\":\"%s\",\"type\":\"TERMINER\"}".formatted(UUID.randomUUID())).andExpect(status().is4xxClientError());
        envoyer(post("/api/technicien/interventions/" + rdv + "/actions"), null, jetonTech,
                ("{\"cle\":\"%s\",\"type\":\"TERMINER\",\"signataire\":\"Awa Diop\",\"atteste\":true,"
                        + "\"montantCommande\":5000,\"moyen\":\"ESPECES\"}").formatted(UUID.randomUUID())).andExpect(status().isOk());
        assertThat(statut(id)).isEqualTo("RESOLUE");
        assertThat(jdbc.sql("select sum(montant) from encaissement_technicien where rendez_vous_id = :r and nature = 'SAV'")
                .param("r", rdv).query(Long.class).single()).isEqualTo(5_000L);
        // la commande elle-même n'a pas changé de statut
        assertThat(jdbc.sql("select statut from commande where id = :c").param("c", l.commandeId()).query(String.class).single())
                .isEqualTo("LIVREE");
    }

    @Test
    void uneInterventionSousGarantieNEncaisseRien() throws Exception {
        Livree l = livree(24, 10);
        long id = corps(envoyer(post("/api/compte/sav"), null, acces(l.client()),
                "{\"commande\":\"%s\",\"ligneId\":%d,\"objet\":\"APPAREIL\",\"description\":\"Bruit anormal au démarrage.\"}"
                        .formatted(l.numero(), l.ligneId())).andExpect(status().isCreated())).path("id").asLong();
        Utilisateur tech = utilisateur(Role.TECHNICIEN);
        LocalDate jour = LocalDate.ofInstant(horloge.instant(), Creneau.DAKAR).plusDays(2);
        JsonNode planifiee = corps(envoyer(post("/api/admin/sav/" + id + "/intervention"), null, acces(utilisateur(Role.SERVICE_CLIENT)),
                "{\"date\":\"%s\",\"creneau\":\"APRES_MIDI\",\"technicienId\":%d}".formatted(jour, tech.getId())).andExpect(status().isOk()));
        long rdv = planifiee.path("passage").path("rendezVousId").asLong();
        // sous garantie : un montant déclaré est refusé, la fin sans montant est acceptée
        jdbc.sql("update rendez_vous set date_rdv = :d where id = :r").param("d", java.sql.Date.valueOf(
                LocalDate.ofInstant(horloge.instant(), Creneau.DAKAR))).param("r", rdv).update();
        envoyer(post("/api/technicien/interventions/" + rdv + "/actions"), null, acces(tech),
                ("{\"cle\":\"%s\",\"type\":\"TERMINER\",\"signataire\":\"Awa Diop\",\"atteste\":true,"
                        + "\"montantCommande\":5000,\"moyen\":\"ESPECES\"}").formatted(UUID.randomUUID())).andExpect(status().is4xxClientError());
        assertThat(jdbc.sql("select count(*) from encaissement_technicien where rendez_vous_id = :r").param("r", rdv)
                .query(Long.class).single()).isZero();
        envoyer(post("/api/technicien/interventions/" + rdv + "/actions"), null, acces(tech),
                ("{\"cle\":\"%s\",\"type\":\"TERMINER\",\"signataire\":\"Awa Diop\",\"atteste\":true}").formatted(UUID.randomUUID()))
                .andExpect(status().isOk());
        assertThat(statut(id)).isEqualTo("RESOLUE");
    }

    @Test
    void unRefusExigeUnMotifQuiEstCommuniqueAuClient() throws Exception {
        Livree l = livree(24, 10);
        long id = corps(envoyer(post("/api/compte/sav"), null, acces(l.client()),
                "{\"commande\":\"%s\",\"ligneId\":%d,\"objet\":\"APPAREIL\",\"description\":\"Rayure sur la porte du réfrigérateur.\"}"
                        .formatted(l.numero(), l.ligneId())).andExpect(status().isCreated())).path("id").asLong();
        String admin = acces(utilisateur(Role.SERVICE_CLIENT));
        long version = corps(envoyer(get("/api/admin/sav/" + id), null, admin, null)).path("version").asLong();
        envoyer(put("/api/admin/sav/" + id + "/statut"), null, admin, "{\"version\":%d,\"statut\":\"REFUSEE\"}".formatted(version))
                .andExpect(status().isUnprocessableEntity());
        envoyer(put("/api/admin/sav/" + id + "/statut"), null, admin, "{\"version\":%d,\"statut\":\"PLANIFIEE\"}".formatted(version))
                .andExpect(status().isUnprocessableEntity());
        JsonNode refusee = corps(envoyer(put("/api/admin/sav/" + id + "/statut"), null, admin,
                "{\"version\":%d,\"statut\":\"REFUSEE\",\"motif\":\"Dommage esthétique non couvert par la garantie.\"}".formatted(version))
                .andExpect(status().isOk()));
        assertThat(refusee.path("motifRefus").asString()).contains("esthétique");
        assertThat(corps(envoyer(get("/api/compte/sav/" + id), null, acces(l.client()), null)).path("motifRefus").asString())
                .contains("esthétique");
        // filtres de la liste
        assertThat(corps(envoyer(get("/api/admin/sav?statut=REFUSEE&objet=APPAREIL&payante=false&garantie=FABRICANT"), null, admin, null))
                .path("elements").size()).isGreaterThanOrEqualTo(1);
        envoyer(get("/api/admin/sav?objet=INCONNU"), null, admin, null).andExpect(status().isBadRequest());
        // annuler une intervention absente
        envoyer(delete("/api/admin/sav/" + id + "/intervention"), null, admin, null).andExpect(status().isConflict());
    }

    private String statut(long id) {
        return jdbc.sql("select statut from demande_sav where id = :i").param("i", id).query(String.class).single();
    }
}
