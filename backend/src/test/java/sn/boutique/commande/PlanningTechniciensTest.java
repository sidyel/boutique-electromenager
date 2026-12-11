package sn.boutique.commande;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.test.web.servlet.ResultActions;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.compte.modele.Role;
import sn.boutique.compte.modele.Utilisateur;
import sn.boutique.installation.modele.Creneau;
import sn.boutique.installation.modele.Prestation;
import sn.boutique.support.ClientMailpit;
import tools.jackson.databind.JsonNode;

/**
 * Planning des techniciens (E2d) : suggestion, compétences, absences, interventions à réaffecter, créneaux en
 * surcharge, e-mails au technicien et feuille de route.
 */
class PlanningTechniciensTest extends CommandeTestBase {

    private static final AtomicLong COMPTEUR = new AtomicLong(System.nanoTime() % 1_000_000 + 4_000_000);

    @Value("${test.mailpit.url}")
    String urlMailpit;

    private List<Integer> joursHebdomadaires;

    @BeforeEach
    void ouvrirTousLesJours() {
        joursHebdomadaires = jdbc.sql("select jour from jour_ferme_hebdomadaire").query(Integer.class).list();
        jdbc.sql("delete from jour_ferme_hebdomadaire").update();
        jdbc.sql("update zone_livraison set installation_disponible = true, delai_installation_jours = 2 where id = :z")
                .param("z", zoneId).update();
    }

    @AfterEach
    void remettreEnEtat() {
        joursHebdomadaires.forEach(j -> jdbc.sql("insert into jour_ferme_hebdomadaire (jour) values (:j)").param("j", j).update());
        jdbc.sql("update rendez_vous set statut = 'ANNULE', a_appeler = null, technicien_id = null").update();
        jdbc.sql("delete from absence_technicien").update();
        jdbc.sql("delete from technicien_competence").update();
        jdbc.sql("delete from technicien_zone").update();
    }

    // ------------------------------------------------------------------ données

    private record Passee(String numero, long id, long rdv, long prestation) {
    }

    /** Les surcharges du jour du test : le planning couvre aussi des jours que d'autres tests peuvent remplir. */
    private java.util.List<JsonNode> surchargesDuJour(JsonNode planning) {
        java.util.List<JsonNode> lignes = new java.util.ArrayList<>();
        planning.path("surcharges").forEach(s -> {
            if (s.path("date").asString().equals(jour().toString())) {
                lignes.add(s);
            }
        });
        return lignes;
    }

    private LocalDate jour() {
        return LocalDate.ofInstant(horloge.instant(), Creneau.DAKAR).plusDays(5);
    }

    private Passee commande() throws Exception {
        VarianteProduit variante = variante(100_000, 50);
        Prestation prestation = enTransaction(e -> {
            Prestation p = new Prestation("P-" + Long.toString(COMPTEUR.incrementAndGet(), 36).toUpperCase(),
                    "Installation cassette " + COMPTEUR.get(), 20_000);
            e.persist(p);
            return p;
        });
        jdbc.sql("update produit set prestation_id = :p, installation_obligatoire = true where id = :id")
                .param("p", prestation.getId()).param("id", variante.getProduit().getId()).update();
        String jeton = panierAvec(variante, 1);
        long total = corps(mockMvc.perform(get("/api/panier?zone=" + zoneId)
                .cookie(new jakarta.servlet.http.Cookie(COOKIE, jeton)))).path("total").asLong();
        String telephone = "75%07d".formatted(COMPTEUR.incrementAndGet() % 10_000_000);
        String corps = requete(telephone, "A_LA_LIVRAISON", total, "Awa Diop", "awa@exemple.sn").strip();
        corps = corps.substring(0, corps.length() - 1)
                + ",\"rendezVous\":{\"date\":\"%s\",\"creneau\":\"MATIN\"}}".formatted(jour());
        String numero = corps(commander(jeton, null, cle(), corps).andExpect(status().isCreated())).path("numero").asString();
        long id = jdbc.sql("select id from commande where numero = :n").param("n", numero).query(Long.class).single();
        jdbc.sql("update commande set statut = 'CONFIRMEE', expire_le = null where id = :c").param("c", id).update();
        long rdv = jdbc.sql("select id from rendez_vous where commande_id = :c").param("c", id).query(Long.class).single();
        return new Passee(numero, id, rdv, prestation.getId());
    }

    private Utilisateur technicien(long... competences) {
        Utilisateur t = utilisateur(Role.TECHNICIEN);
        for (long p : competences) {
            jdbc.sql("insert into technicien_competence (technicien_id, prestation_id) values (:t, :p)")
                    .param("t", t.getId()).param("p", p).update();
        }
        return t;
    }

    private String equipe() {
        return acces(utilisateur(Role.SERVICE_CLIENT));
    }

    private ResultActions affecter(Passee c, Utilisateur t, boolean forcer) throws Exception {
        return envoyer(put("/api/admin/rendez-vous/" + c.numero() + "/technicien"), null, equipe(),
                "{\"technicienId\":%d,\"forcer\":%s}".formatted(t.getId(), forcer));
    }

    private ResultActions absence(Utilisateur t, LocalDate du, LocalDate au) throws Exception {
        return envoyer(post("/api/admin/techniciens/" + t.getId() + "/absences"), null, acces(utilisateur(Role.ADMIN)),
                "{\"du\":\"%s\",\"au\":\"%s\",\"motif\":\"MALADIE\"}".formatted(du, au));
    }

    private JsonNode planning() throws Exception {
        return corps(envoyer(get("/api/admin/rendez-vous/planning?du=" + jour() + "&jours=1"), null, equipe(), null)
                .andExpect(status().isOk()));
    }

    private JsonNode candidat(JsonNode suggestions, Utilisateur t) {
        for (JsonNode n : suggestions) {
            if (n.path("id").asLong() == t.getId()) {
                return n;
            }
        }
        throw new AssertionError("technicien absent des suggestions : " + t.getId());
    }

    private static List<Long> proposes(JsonNode suggestions, Utilisateur... parmi) {
        var attendus = java.util.Arrays.stream(parmi).map(Utilisateur::getId).toList();
        return suggestions.valueStream().filter(n -> n.path("propose").asBoolean()).map(n -> n.path("id").asLong())
                .filter(attendus::contains).toList();
    }

    // ------------------------------------------------------------------ suggestion et compétences

    @Test
    void lesLibresEtCompetentsSontProposesZoneCouverteEtChargeDAbord() throws Exception {
        Passee c = commande();
        Passee autre = commande();
        jdbc.sql("update rendez_vous set creneau = 'APRES_MIDI' where id = :r").param("r", autre.rdv()).update();
        Passee memeCreneau = commande();
        Utilisateur horsZone = technicien(c.prestation());
        Utilisateur dansZoneCharge = technicien(c.prestation(), autre.prestation());
        Utilisateur dansZoneLibre = technicien(c.prestation());
        Utilisateur incompetent = technicien();
        Utilisateur absent = technicien(c.prestation());
        Utilisateur occupe = technicien(c.prestation(), memeCreneau.prestation());
        for (Utilisateur t : List.of(dansZoneCharge, dansZoneLibre)) {
            jdbc.sql("insert into technicien_zone (technicien_id, zone_id) values (:t, :z)").param("t", t.getId())
                    .param("z", zoneId).update();
        }
        affecter(autre, dansZoneCharge, false).andExpect(status().isNoContent());
        affecter(memeCreneau, occupe, false).andExpect(status().isNoContent());
        absence(absent, jour(), jour()).andExpect(status().isNoContent());

        JsonNode s = corps(envoyer(get("/api/admin/rendez-vous/" + c.numero() + "/suggestions"), null, equipe(), null)
                .andExpect(status().isOk()));

        assertThat(proposes(s, horsZone, dansZoneCharge, dansZoneLibre, incompetent, absent, occupe))
                .containsExactly(dansZoneLibre.getId(), dansZoneCharge.getId(), horsZone.getId());
        assertThat(candidat(s, incompetent).path("competencesManquantes").get(0).asString()).startsWith("Installation cassette");
        assertThat(candidat(s, absent).path("absent").asBoolean()).isTrue();
        assertThat(candidat(s, occupe).path("occupePar").asString()).isEqualTo(memeCreneau.numero());
    }

    @Test
    void sansLaCompetenceIlFautForcerEtCEstTraceUnAbsentNEstJamaisAffecte() throws Exception {
        Passee c = commande();
        Utilisateur t = technicien();

        affecter(c, t, false).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("COMPETENCE_MANQUANTE"));
        affecter(c, t, true).andExpect(status().isNoContent());
        assertThat(jdbc.sql("select count(*) from journal_administration where action = 'TECHNICIEN_AFFECTE_SANS_COMPETENCE' and entite_id = :n")
                .param("n", c.numero()).query(Long.class).single()).isEqualTo(1);

        Utilisateur absent = technicien(c.prestation());
        absence(absent, jour().minusDays(1), jour().plusDays(1)).andExpect(status().isNoContent());
        affecter(c, absent, true).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TECHNICIEN_ABSENT"));
    }

    // ------------------------------------------------------------------ absences et alertes

    @Test
    void uneAbsenceMetLesInterventionsAReaffecterEtSignaleLeCreneauSansTechnicien() throws Exception {
        Passee c = commande();
        Utilisateur t = technicien(c.prestation());
        affecter(c, t, false).andExpect(status().isNoContent());
        assertThat(planning().path("aReaffecter").toString()).doesNotContain(c.numero());

        // plus personne ce jour-là : les techniciens laissés par d'autres tests sont absents aussi
        jdbc.sql("""
                        insert into absence_technicien (technicien_id, date_debut, date_fin, motif, date_creation)
                        select id, :d, :d, 'CONGE', now() from utilisateur where role = 'TECHNICIEN' and actif and id <> :t
                        """).param("d", java.sql.Date.valueOf(jour())).param("t", t.getId()).update();
        absence(t, jour(), jour()).andExpect(status().isNoContent());

        JsonNode p = planning();
        assertThat(p.path("aReaffecter").toString()).contains(c.numero()).contains("ABSENT");
        assertThat(surchargesDuJour(p)).hasSize(1).allSatisfy(s -> {
            assertThat(s.path("creneau").asString()).isEqualTo("MATIN");
            assertThat(s.path("disponibles").asInt()).isZero();
        });
        assertThat(corps(envoyer(get("/api/admin/tableau-de-bord/actions"), null, equipe(), null)).toString())
                .contains("INTERVENTIONS_A_REAFFECTER").contains("CRENEAUX_SURCHARGES");

        long id = jdbc.sql("select id from absence_technicien where technicien_id = :t").param("t", t.getId())
                .query(Long.class).single();
        envoyer(delete("/api/admin/techniciens/" + t.getId() + "/absences/" + id), null, acces(utilisateur(Role.ADMIN)), null)
                .andExpect(status().isNoContent());
        p = planning();
        assertThat(p.path("aReaffecter").toString()).doesNotContain(c.numero());
        assertThat(surchargesDuJour(p)).isEmpty();
    }

    @Test
    void laGestionDuStockNeVoitNiLesAbsencesNiLePlanningEtSeulLAdminLesSaisit() throws Exception {
        Utilisateur t = technicien();
        String stock = acces(utilisateur(Role.GESTIONNAIRE_STOCK));
        envoyer(get("/api/admin/techniciens"), null, stock, null).andExpect(status().isForbidden());
        envoyer(get("/api/admin/rendez-vous/planning"), null, stock, null).andExpect(status().isForbidden());
        envoyer(get("/api/admin/techniciens"), null, equipe(), null).andExpect(status().isOk());
        envoyer(put("/api/admin/techniciens/" + t.getId() + "/profil"), null, equipe(), "{\"prestationIds\":[],\"zoneIds\":[]}")
                .andExpect(status().isForbidden());
        envoyer(put("/api/admin/techniciens/" + t.getId() + "/profil"), null, acces(utilisateur(Role.ADMIN)),
                "{\"prestationIds\":[],\"zoneIds\":[%d]}".formatted(zoneId)).andExpect(status().isNoContent());
    }

    // ------------------------------------------------------------------ e-mails

    @Test
    void leTechnicienEstPrevenuDUneAffectationDUnDeplacementEtDUnRetrait() throws Exception {
        Passee c = commande();
        Utilisateur t = technicien(c.prestation());
        ClientMailpit mailpit = new ClientMailpit(urlMailpit);

        affecter(c, t, false).andExpect(status().isNoContent());
        assertThat(mailpit.attendre(t.getEmail(), 1).getFirst().sujet()).startsWith("Nouvelle intervention");

        // libre au nouveau créneau : il la garde
        envoyer(put("/api/admin/rendez-vous/" + c.numero()), null, equipe(),
                "{\"date\":\"%s\",\"creneau\":\"APRES_MIDI\",\"forcer\":true}".formatted(jour().plusDays(1)))
                .andExpect(status().isNoContent());
        assertThat(mailpit.attendre(t.getEmail(), 2)).anySatisfy(m -> assertThat(m.sujet()).startsWith("Intervention déplacée"));
        assertThat(technicienDe(c)).isEqualTo(t.getId());

        // pris ailleurs au créneau suivant : elle lui est retirée
        Passee autre = commande();
        jdbc.sql("update technicien_competence set prestation_id = :p where technicien_id = :t")
                .param("p", autre.prestation()).param("t", t.getId()).update();
        affecter(autre, t, false).andExpect(status().isNoContent());
        envoyer(put("/api/admin/rendez-vous/" + c.numero()), null, equipe(),
                "{\"date\":\"%s\",\"creneau\":\"MATIN\",\"forcer\":true}".formatted(jour())).andExpect(status().isNoContent());

        assertThat(technicienDe(c)).isNull();
        var recus = mailpit.attendre(t.getEmail(), 4);
        assertThat(recus).anySatisfy(m -> assertThat(m.sujet()).startsWith("Intervention retirée"));
        // les coordonnées du client ne partent pas par e-mail
        assertThat(recus).allSatisfy(m -> assertThat(m.texte()).doesNotContain("Rue 10").doesNotContain("+221"));

        envoyer(delete("/api/admin/rendez-vous/" + autre.numero()), null, equipe(), null).andExpect(status().isNoContent());
        assertThat(mailpit.attendre(t.getEmail(), 5).stream().filter(m -> m.sujet().startsWith("Intervention retirée")))
                .hasSize(2);
    }

    private Long technicienDe(Passee c) {
        return jdbc.sql("select technicien_id from rendez_vous where id = :r").param("r", c.rdv())
                .query((rs, i) -> (Long) rs.getObject(1, Long.class)).list().getFirst();
    }

    // ------------------------------------------------------------------ feuille de route

    @Test
    void laFeuilleDeRouteDonneLesInterventionsDansLOrdreAvecAdresseEtTelephone() throws Exception {
        Passee apresMidi = commande();
        jdbc.sql("update rendez_vous set creneau = 'APRES_MIDI' where id = :r").param("r", apresMidi.rdv()).update();
        Passee matin = commande();
        Utilisateur t = technicien(matin.prestation(), apresMidi.prestation());
        affecter(apresMidi, t, false).andExpect(status().isNoContent());
        affecter(matin, t, false).andExpect(status().isNoContent());

        JsonNode f = corps(envoyer(get("/api/admin/rendez-vous/planning/feuille-de-route?technicien=" + t.getId()
                + "&date=" + jour()), null, equipe(), null).andExpect(status().isOk()));

        assertThat(f.path("interventions").size()).isEqualTo(2);
        assertThat(f.path("interventions").get(0).path("numero").asString()).isEqualTo(matin.numero());
        assertThat(f.path("interventions").get(1).path("numero").asString()).isEqualTo(apresMidi.numero());
        assertThat(f.path("interventions").get(0).path("telephone").asString()).startsWith("+221");
        assertThat(f.path("interventions").get(0).path("adresse").asString()).contains("Médina");
        assertThat(f.path("interventions").get(0).path("prestations").get(0).path("nom").asString()).startsWith("Installation");
    }
}
