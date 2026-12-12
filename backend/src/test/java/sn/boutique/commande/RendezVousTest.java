package sn.boutique.commande;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.compte.modele.Role;
import sn.boutique.installation.modele.Creneau;
import sn.boutique.installation.modele.Prestation;
import sn.boutique.installation.service.LienRendezVous;
import sn.boutique.installation.service.TachesRendezVous;
import tools.jackson.databind.JsonNode;

/**
 * Rendez-vous d'installation (E2b) : créneaux proposés, réservation à la commande ou plus tard, capacité et exceptions,
 * jours fermés, dernière place disputée, libération à l'annulation, délais et reports du client, rappel et relance,
 * actions de l'administration tracées.
 */
class RendezVousTest extends CommandeTestBase {

    private static final AtomicLong COMPTEUR = new AtomicLong(System.nanoTime() % 1_000_000 + 7_000_000);
    private static final ZoneId DAKAR = Creneau.DAKAR;

    @Autowired
    TachesRendezVous taches;
    @Autowired
    LienRendezVous liens;
    @Autowired
    sn.boutique.commande.service.ExpirationCommandes expiration;

    private List<Integer> joursHebdomadaires;

    @BeforeEach
    void ouvrirTousLesJours() {
        // Les dates des tests partent d'aujourd'hui : aucune ne doit tomber par hasard un jour fermé
        joursHebdomadaires = jdbc.sql("select jour from jour_ferme_hebdomadaire").query(Integer.class).list();
        jdbc.sql("delete from jour_ferme_hebdomadaire").update();
        jdbc.sql("update zone_livraison set installation_disponible = true, delai_installation_jours = 2 where id = :z")
                .param("z", zoneId).update();
    }

    @AfterEach
    void remettreLesJoursFermes() {
        jdbc.sql("delete from jour_ferme_hebdomadaire").update();
        joursHebdomadaires.forEach(j -> jdbc.sql("insert into jour_ferme_hebdomadaire (jour) values (:j)").param("j", j).update());
        jdbc.sql("delete from jour_ferme").update();
        jdbc.sql("delete from capacite_exception").update();
        // plus aucun rappel ni relance en attente pour un autre test
        jdbc.sql("update rendez_vous set statut = 'ANNULE', a_appeler = null").update();
    }

    // ------------------------------------------------------------------ données

    private static String telephone() {
        return "76%07d".formatted(COMPTEUR.incrementAndGet() % 10_000_000);
    }

    private VarianteProduit appareil(int duree) {
        VarianteProduit variante = variante(100_000, 50);
        Prestation prestation = enTransaction(e -> {
            Prestation p = new Prestation("R-" + Long.toString(COMPTEUR.incrementAndGet(), 36).toUpperCase(), "Installation", 20_000);
            p.setDureeCreneaux(duree);
            e.persist(p);
            return p;
        });
        jdbc.sql("update produit set prestation_id = :p, installation_obligatoire = true where id = :id")
                .param("p", prestation.getId()).param("id", variante.getProduit().getId()).update();
        return variante;
    }

    private record Passee(String numero, long id, String suivi) {
    }

    private String panierInstallation(int duree) throws Exception {
        return panierAvec(appareil(duree), 1);
    }

    private ResultActions passer(String jeton, String email, LocalDate date, Creneau creneau) throws Exception {
        long total = corps(mockMvc.perform(get("/api/panier?zone=" + zoneId)
                .cookie(new jakarta.servlet.http.Cookie(COOKIE, jeton)))).path("total").asLong();
        String corps = requete(telephone(), "A_LA_LIVRAISON", total, "Awa Diop", email).strip();
        if (date != null) {
            corps = corps.substring(0, corps.length() - 1)
                    + ",\"rendezVous\":{\"date\":\"%s\",\"creneau\":\"%s\"}}".formatted(date, creneau);
        }
        return commander(jeton, null, cle(), corps);
    }

    private Passee commande(int duree, String email, LocalDate date, Creneau creneau) throws Exception {
        JsonNode reponse = corps(passer(panierInstallation(duree), email, date, creneau).andExpect(status().isCreated()));
        String numero = reponse.path("numero").asString();
        long id = jdbc.sql("select id from commande where numero = :n").param("n", numero).query(Long.class).single();
        return new Passee(numero, id, reponse.path("jetonSuivi").asString());
    }

    private LocalDate aujourdhui() {
        return LocalDate.ofInstant(horloge.instant(), DAKAR);
    }

    /** Un jour assez lointain pour être toujours proposé. */
    private LocalDate dans(int jours) {
        return aujourdhui().plusDays(jours);
    }

    private void capacite(int places) {
        jdbc.sql("update zone_livraison set capacite_creneau = :c where id = :z").param("c", places).param("z", zoneId).update();
    }

    private JsonNode creneauxDuPanier(String jeton) throws Exception {
        return corps(mockMvc.perform(get("/api/panier/creneaux?zone=" + zoneId)
                .cookie(new jakarta.servlet.http.Cookie(COOKIE, jeton))).andExpect(status().isOk()));
    }

    private static JsonNode jour(JsonNode creneaux, LocalDate date) {
        for (JsonNode jour : creneaux.path("jours")) {
            if (jour.path("date").asString().equals(date.toString())) {
                return jour;
            }
        }
        return null;
    }

    private static Boolean disponible(JsonNode creneaux, LocalDate date, Creneau creneau) {
        JsonNode jour = jour(creneaux, date);
        if (jour != null) {
            for (JsonNode c : jour.path("creneaux")) {
                if (c.path("creneau").asString().equals(creneau.name())) {
                    return c.path("disponible").asBoolean();
                }
            }
        }
        return null;
    }

    private ResultActions choisir(String chemin, LocalDate date, Creneau creneau) throws Exception {
        return envoyer(put(chemin), null, null, "{\"date\":\"%s\",\"creneau\":\"%s\"}".formatted(date, creneau));
    }

    private static String suivi(Passee c) {
        return "/api/commandes/suivi/" + c.suivi() + "/rendez-vous";
    }

    private String etat(long commandeId) {
        return jdbc.sql("select statut || ' ' || coalesce(date_rdv::text, '-') || ' ' || coalesce(creneau, '-') || ' ' "
                        + "|| coalesce(a_appeler, '-') from rendez_vous where commande_id = :c")
                .param("c", commandeId).query(String.class).single();
    }

    // ------------------------------------------------------------------ choix

    @Test
    void leCreneauChoisiDansLeTunnelEstReserveEtSinonLaCommandeEstAFixer() throws Exception {
        Passee avec = commande(1, "awa@exemple.sn", dans(5), Creneau.APRES_MIDI);
        Passee plusTard = commande(1, "awa@exemple.sn", null, null);

        assertThat(etat(avec.id())).isEqualTo("PREVU " + dans(5) + " APRES_MIDI -");
        assertThat(etat(plusTard.id())).isEqualTo("A_FIXER - - -");

        String serviceClient = acces(utilisateur(Role.SERVICE_CLIENT));
        JsonNode aFixer = corps(envoyer(get("/api/admin/rendez-vous/a-fixer"), null, serviceClient, null)
                .andExpect(status().isOk()));
        assertThat(aFixer.toString()).contains(plusTard.numero()).doesNotContain(avec.numero());

        // Plus tard, depuis le lien de suivi, puis le lien signé des e-mails
        mockMvc.perform(get(suivi(plusTard))).andExpect(status().isOk())
                .andExpect(jsonPath("$.rendezVous.statut").value("A_FIXER"))
                .andExpect(jsonPath("$.rendezVous.peutChoisir").value(true))
                .andExpect(jsonPath("$.creneaux[0].creneaux[0].disponible").value(true))
                .andExpect(jsonPath("$.creneaux[0].creneaux[0].places").doesNotExist());
        choisir("/api/rendez-vous/" + liens.jeton(plusTard.id()), dans(6), Creneau.MATIN).andExpect(status().isOk())
                .andExpect(jsonPath("$.rendezVous.statut").value("PREVU"));
        mockMvc.perform(get("/api/rendez-vous/" + plusTard.id() + ".signature-inventee")).andExpect(status().isNotFound());
    }

    @Test
    void uneCommandeSansInstallationNaPasDeRendezVous() throws Exception {
        String jeton = panierAvec(variante(40_000, 10), 1);
        assertThat(creneauxDuPanier(jeton).path("jours").size()).isZero();
        JsonNode reponse = corps(passer(jeton, "awa@exemple.sn", null, null).andExpect(status().isCreated()));
        mockMvc.perform(get("/api/commandes/suivi/" + reponse.path("jetonSuivi").asString() + "/rendez-vous"))
                .andExpect(status().isNoContent());
    }

    @Test
    void aucunCreneauAvant48HeuresNiAvantLaLivraisonPrevueNiUnJourFerme() throws Exception {
        String jeton = panierInstallation(1);
        JsonNode creneaux = creneauxDuPanier(jeton);
        // 48 h au moins : rien aujourd'hui ni demain
        assertThat(jour(creneaux, dans(0))).isNull();
        assertThat(jour(creneaux, dans(1))).isNull();
        assertThat(jour(creneaux, dans(3))).isNotNull();

        // Livraison prévue dans 6 jours : pas d'installation avant
        jdbc.sql("update zone_livraison set delai_jours = 6 where id = :z").param("z", zoneId).update();
        assertThat(creneauxDuPanier(jeton).path("jours").get(0).path("date").asString()).isEqualTo(dans(6).toString());
        passer(jeton, "awa@exemple.sn", dans(5), Creneau.MATIN).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CRENEAU_NON_PROPOSE"));

        // Jour fermé de la liste et jour hebdomadaire
        jdbc.sql("insert into jour_ferme (date_jour, libelle) values (:d, 'Tabaski')").param("d", java.sql.Date.valueOf(dans(8))).update();
        DayOfWeek ferme = dans(9).getDayOfWeek();
        jdbc.sql("insert into jour_ferme_hebdomadaire (jour) values (:j)").param("j", ferme.getValue()).update();
        creneaux = creneauxDuPanier(jeton);
        assertThat(jour(creneaux, dans(8))).isNull();
        assertThat(jour(creneaux, dans(9))).isNull();
        passer(jeton, "awa@exemple.sn", dans(8), Creneau.MATIN).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("JOUR_FERME"));
    }

    private String premiereDateDuPanier(String jeton) throws Exception {
        return creneauxDuPanier(jeton).path("jours").get(0).path("date").asString();
    }

    @Test
    void leDelaiDeLivraisonSeCompteSansLesJoursFermes() throws Exception {
        jdbc.sql("update zone_livraison set delai_jours = 3, delai_installation_jours = 0 where id = :z").param("z", zoneId).update();
        String jeton = panierInstallation(1);
        assertThat(premiereDateDuPanier(jeton)).isEqualTo(dans(3).toString());

        // un jour fermé chaque semaine et un jour de la liste dans l'intervalle : la livraison recule d'autant
        jdbc.sql("insert into jour_ferme_hebdomadaire (jour) values (:j)").param("j", dans(1).getDayOfWeek().getValue()).update();
        jdbc.sql("insert into jour_ferme (date_jour, libelle) values (:d, 'Magal')").param("d", java.sql.Date.valueOf(dans(2))).update();
        assertThat(premiereDateDuPanier(jeton)).isEqualTo(dans(5).toString());
        passer(jeton, "awa@exemple.sn", dans(4), Creneau.MATIN).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CRENEAU_NON_PROPOSE"));
    }

    @Test
    void laDateDeLivraisonFixeeParLEquipeBorneLeRendezVous() throws Exception {
        Passee c = commande(1, "awa@exemple.sn", dans(5), Creneau.MATIN);
        String serviceClient = acces(utilisateur(Role.SERVICE_CLIENT));
        String chemin = "/api/admin/rendez-vous/" + c.numero();

        livrer(chemin, serviceClient, dans(9)).andExpect(status().isNoContent());
        // le rendez-vous d'avant la livraison reste, mais le client est à appeler
        assertThat(etat(c.id())).isEqualTo("PREVU " + dans(5) + " MATIN LIVRAISON_APRES");
        assertThat(corps(mockMvc.perform(get(suivi(c)))).path("creneaux").get(0).path("date").asString())
                .isEqualTo(dans(9).toString());
        choisir(suivi(c), dans(8), Creneau.MATIN).andExpect(status().isConflict());
        fixer(chemin, serviceClient, dans(8), true).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CRENEAU_NON_PROPOSE"));
        choisir(suivi(c), dans(9), Creneau.MATIN).andExpect(status().isOk());
        assertThat(etat(c.id())).endsWith(" -");

        // avancée : les dates plus proches redeviennent possibles
        livrer(chemin, serviceClient, dans(3)).andExpect(status().isNoContent());
        assertThat(corps(mockMvc.perform(get(suivi(c)))).path("creneaux").get(0).path("date").asString())
                .isEqualTo(dans(3).toString());
        livrer(chemin, serviceClient, dans(-1)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("DATE_LIVRAISON_INVALIDE"));
        assertThat(jdbc.sql("select count(*) from journal_administration where action = 'DATE_LIVRAISON_MODIFIEE' "
                + "and entite_id = :n").param("n", c.numero()).query(Long.class).single()).isEqualTo(2);
    }

    private ResultActions livrer(String chemin, String jeton, LocalDate date) throws Exception {
        return envoyer(put(chemin + "/livraison"), null, jeton, "{\"date\":\"%s\"}".formatted(date));
    }

    private ResultActions fixer(String chemin, String jeton, LocalDate date, boolean forcer) throws Exception {
        return envoyer(put(chemin), null, jeton,
                "{\"date\":\"%s\",\"creneau\":\"MATIN\",\"forcer\":%s}".formatted(date, forcer));
    }

    @Test
    void lEquipeForceUnCreneauCompletOuSousLeDelaiApresConfirmationEtPasLeClient() throws Exception {
        capacite(1);
        jdbc.sql("update zone_livraison set delai_jours = 1, delai_installation_jours = 0 where id = :z").param("z", zoneId).update();
        commande(1, "awa@exemple.sn", dans(5), Creneau.MATIN);
        Passee c = commande(1, "awa@exemple.sn", null, null);
        String serviceClient = acces(utilisateur(Role.SERVICE_CLIENT));
        String chemin = "/api/admin/rendez-vous/" + c.numero();

        fixer(chemin, serviceClient, dans(5), false).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DEROGATION_REQUISE"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("dépasse la capacité")));
        fixer(chemin, serviceClient, dans(1), false).andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("délai inférieur à 48 h")));
        choisir(suivi(c), dans(5), Creneau.MATIN).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CRENEAU_COMPLET"));
        choisir(suivi(c), dans(1), Creneau.MATIN).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CRENEAU_NON_PROPOSE"));
        assertThat(etat(c.id())).startsWith("A_FIXER");

        fixer(chemin, serviceClient, dans(5), true).andExpect(status().isNoContent());
        fixer(chemin, serviceClient, dans(1), true).andExpect(status().isNoContent());
        assertThat(etat(c.id())).isEqualTo("PREVU " + dans(1) + " MATIN -");
        assertThat(jdbc.sql("select apres::text from journal_administration where action = 'RENDEZ_VOUS_FORCE' "
                + "and entite_id = :n order by id").param("n", c.numero()).query(String.class).list())
                .hasSize(2).satisfies(l -> {
                    assertThat(l.get(0)).contains("dépasse la capacité");
                    assertThat(l.get(1)).contains("délai inférieur à 48 h");
                });
    }

    @Test
    void uneCommandeAncienneEncoreAFixerProposeToujoursDesDatesAVenir() throws Exception {
        Passee c = commande(1, "awa@exemple.sn", null, null);
        jdbc.sql("update commande set statut = 'LIVREE', expire_le = null, date_creation = date_creation - interval '60 days' "
                + "where id = :c").param("c", c.id()).update();

        JsonNode fiche = corps(mockMvc.perform(get(suivi(c))).andExpect(status().isOk()));
        String premiere = fiche.path("creneaux").get(0).path("date").asString();
        // jamais dans le passé, ni à moins de 24 h
        assertThat(LocalDate.parse(premiere)).isAfter(aujourdhui());
        choisir(suivi(c), LocalDate.parse(premiere), Creneau.APRES_MIDI).andExpect(status().isOk());
        choisir(suivi(commande(1, null, null, null)), dans(0), Creneau.APRES_MIDI).andExpect(status().isConflict());
    }

    // ------------------------------------------------------------------ capacité

    @Test
    void laCapaciteSuitLesExceptionsEtUneVisiteDeDeuxCreneauxCompteDansLesDeux() throws Exception {
        capacite(1);
        commande(2, "awa@exemple.sn", dans(5), Creneau.MATIN);
        String jeton = panierInstallation(1);
        JsonNode creneaux = creneauxDuPanier(jeton);
        assertThat(disponible(creneaux, dans(5), Creneau.MATIN)).isFalse();
        assertThat(disponible(creneaux, dans(5), Creneau.APRES_MIDI)).isFalse();
        // une visite de deux créneaux ne commence que le matin
        assertThat(disponible(creneauxDuPanier(panierInstallation(2)), dans(6), Creneau.APRES_MIDI)).isNull();

        String admin = acces(utilisateur(Role.ADMIN));
        envoyer(put("/api/admin/disponibilites/exceptions"), null, admin,
                "{\"zoneId\":%d,\"date\":\"%s\",\"creneau\":\"APRES_MIDI\",\"capacite\":2,\"motif\":\"renfort\"}"
                        .formatted(zoneId, dans(5))).andExpect(status().isNoContent());
        envoyer(put("/api/admin/disponibilites/exceptions"), null, admin,
                "{\"zoneId\":%d,\"date\":\"%s\",\"capacite\":0,\"motif\":\"gros chantier\"}".formatted(zoneId, dans(6)))
                .andExpect(status().isNoContent());
        creneaux = creneauxDuPanier(jeton);
        assertThat(disponible(creneaux, dans(5), Creneau.APRES_MIDI)).isTrue();
        assertThat(disponible(creneaux, dans(5), Creneau.MATIN)).isFalse();
        assertThat(disponible(creneaux, dans(6), Creneau.MATIN)).as("journée fermée par exception").isFalse();
        passer(jeton, "awa@exemple.sn", dans(6), Creneau.MATIN).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CRENEAU_COMPLET"));

        JsonNode planning = corps(envoyer(get("/api/admin/rendez-vous?zone=" + zoneId), null, admin, null)
                .andExpect(status().isOk()));
        assertThat(planning.path("occupations").toString())
                .contains("\"creneau\":\"APRES_MIDI\",\"prises\":1,\"capacite\":2");
        assertThat(jdbc.sql("select apres::text from journal_administration where action = 'CAPACITE_EXCEPTION_ENREGISTREE' "
                        + "and entite_id = :z order by id desc limit 1").param("z", String.valueOf(zoneId))
                .query(String.class).single()).contains("JOURNEE");
    }

    @Test
    void deuxClientsNePrennentPasLaDernierePlaceEnMemeTemps() throws Exception {
        capacite(1);
        List<Passee> commandes = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            commandes.add(commande(1, null, null, null));
        }
        CountDownLatch depart = new CountDownLatch(1);
        ExecutorService executeur = Executors.newFixedThreadPool(commandes.size());
        try {
            List<Callable<Integer>> essais = commandes.stream().<Callable<Integer>>map(c -> () -> {
                depart.await();
                return choisir(suivi(c), dans(7), Creneau.MATIN).andReturn().getResponse().getStatus();
            }).toList();
            List<Future<Integer>> resultats = essais.stream().map(executeur::submit).toList();
            depart.countDown();
            List<Integer> statuts = new ArrayList<>();
            for (Future<Integer> resultat : resultats) {
                statuts.add(resultat.get());
            }
            assertThat(statuts).filteredOn(s -> s == 200).hasSize(1);
            assertThat(statuts).filteredOn(s -> s == 409).hasSize(commandes.size() - 1);
        } finally {
            executeur.shutdownNow();
        }
        assertThat(compter("select count(*) from rendez_vous where zone_id = ? and statut = 'PREVU'", zoneId)).isEqualTo(1);
    }

    @Test
    void lAnnulationAutomatiqueDUneCommandeNonConfirmeeLibereLeCreneau() throws Exception {
        capacite(1);
        Passee premiere = commande(1, "awa@exemple.sn", dans(7), Creneau.MATIN);
        assertThat(disponible(creneauxDuPanier(panierInstallation(1)), dans(7), Creneau.MATIN)).isFalse();

        horloge.avancer(Duration.ofHours(25));
        expiration.expirer();

        assertThat(statut(premiere.numero())).isEqualTo("ANNULEE");
        assertThat(etat(premiere.id())).startsWith("ANNULE ");
        assertThat(disponible(creneauxDuPanier(panierInstallation(1)), dans(7), Creneau.MATIN)).isTrue();
        mockMvc.perform(get(suivi(premiere))).andExpect(status().isNoContent());
    }

    // ------------------------------------------------------------------ report et annulation par le client

    @Test
    void leClientReporteDeuxFoisAuPlusEtPlusDu24HeuresAvant() throws Exception {
        Passee c = commande(1, "awa@exemple.sn", dans(5), Creneau.MATIN);
        choisir(suivi(c), dans(6), Creneau.MATIN).andExpect(status().isOk())
                .andExpect(jsonPath("$.rendezVous.reportsRestants").value(1));
        envoyer(delete(suivi(c)), null, null, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.rendezVous.statut").value("A_FIXER"))
                .andExpect(jsonPath("$.rendezVous.blocage").value("REPORTS_EPUISES"));
        choisir(suivi(c), dans(7), Creneau.MATIN).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("REPORTS_EPUISES"));

        Passee proche = commande(1, "awa@exemple.sn", dans(4), Creneau.MATIN);
        horloge.avancer(Duration.between(horloge.instant(), Creneau.MATIN.debutLe(dans(4)).minus(Duration.ofHours(23))));
        mockMvc.perform(get(suivi(proche))).andExpect(jsonPath("$.rendezVous.peutChoisir").value(false))
                .andExpect(jsonPath("$.rendezVous.blocage").value("RENDEZ_VOUS_TROP_PROCHE"));
        envoyer(delete(suivi(proche)), null, null, null).andExpect(status().isUnprocessableContent());
    }

    // ------------------------------------------------------------------ rappel, relance, administration

    @Test
    void leRappelPartLaVeilleUneSeuleFoisEtSansEmailLeClientEstAAppeler() throws Exception {
        Passee avecEmail = commande(1, "awa@exemple.sn", dans(5), Creneau.MATIN);
        Passee sansEmail = commande(1, null, dans(5), Creneau.MATIN);
        // La tâche traite tous les rendez-vous de la base : on ne vérifie que les deux nôtres
        taches.rappeler();
        assertThat(rappele(avecEmail.id())).as("pas encore la veille").isFalse();

        horloge.avancer(Duration.ofDays(4));
        assertThat(taches.rappeler()).isGreaterThanOrEqualTo(2);
        assertThat(rappele(avecEmail.id())).isTrue();
        assertThat(rappele(sansEmail.id())).isTrue();
        assertThat(taches.rappeler()).as("une seule fois").isZero();
        assertThat(etat(avecEmail.id())).endsWith(" -");
        assertThat(etat(sansEmail.id())).endsWith(" RAPPEL");

        String serviceClient = acces(utilisateur(Role.SERVICE_CLIENT));
        envoyer(get("/api/admin/rendez-vous/a-appeler"), null, serviceClient, null).andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.numero == '" + sansEmail.numero() + "')]").exists())
                .andExpect(jsonPath("$[?(@.numero == '" + avecEmail.numero() + "')]").doesNotExist());
        envoyer(post("/api/admin/rendez-vous/" + sansEmail.numero() + "/appele"), null, serviceClient, null)
                .andExpect(status().isNoContent());
        assertThat(etat(sansEmail.id())).endsWith(" -");
    }

    @Test
    void troisJoursApresLaLivraisonSansRendezVousLeClientEstRelanceEtAAppeler() throws Exception {
        Passee c = commande(1, "awa@exemple.sn", null, null);
        jdbc.sql("update commande set statut = 'LIVREE', expire_le = null where id = :c").param("c", c.id()).update();
        jdbc.sql("insert into historique_statut_commande (commande_id, nouveau_statut, auteur, date_creation, date_modification) "
                        + "values (:c, 'LIVREE', 'test', :m, :m)").param("c", c.id())
                .param("m", horloge.instant().atOffset(java.time.ZoneOffset.UTC)).update();

        // La tâche traite toutes les commandes livrées, y compris celles d'autres tests : on ne vérifie que la nôtre
        horloge.avancer(Duration.ofDays(2));
        taches.relancer();
        assertThat(relancee(c.id())).isFalse();
        horloge.avancer(Duration.ofDays(2));
        assertThat(taches.relancer()).isPositive();
        assertThat(relancee(c.id())).isTrue();
        assertThat(taches.relancer()).isZero();
        assertThat(etat(c.id())).isEqualTo("A_FIXER - - SANS_RENDEZ_VOUS");
    }

    private boolean rappele(long commandeId) {
        return jdbc.sql("select rappel_envoye_le is not null from rendez_vous where commande_id = :c")
                .param("c", commandeId).query(Boolean.class).single();
    }

    private boolean relancee(long commandeId) {
        return jdbc.sql("select relance_envoyee_le is not null from rendez_vous where commande_id = :c")
                .param("c", commandeId).query(Boolean.class).single();
    }

    @Test
    void lAdministrationFixeDeplaceEtAnnuleAvecTraceDansLeJournal() throws Exception {
        Passee c = commande(1, "awa@exemple.sn", null, null);
        String serviceClient = acces(utilisateur(Role.SERVICE_CLIENT));
        String chemin = "/api/admin/rendez-vous/" + c.numero();

        envoyer(put(chemin), null, serviceClient, "{\"date\":\"%s\",\"creneau\":\"MATIN\"}".formatted(dans(5)))
                .andExpect(status().isNoContent());
        envoyer(put(chemin), null, serviceClient, "{\"date\":\"%s\",\"creneau\":\"APRES_MIDI\"}".formatted(dans(6)))
                .andExpect(status().isNoContent());
        envoyer(delete(chemin), null, serviceClient, null).andExpect(status().isNoContent());

        List<String> journal = jdbc.sql("select action from journal_administration where entite_type = 'RendezVous' "
                + "and entite_id = :n order by id").param("n", c.numero()).query(String.class).list();
        assertThat(journal).containsExactly("RENDEZ_VOUS_FIXE", "RENDEZ_VOUS_DEPLACE", "RENDEZ_VOUS_ANNULE");
        // les actions de l'équipe ne consomment pas les reports du client
        mockMvc.perform(get(suivi(c))).andExpect(jsonPath("$.rendezVous.reportsRestants").value(2));
        // capacités et jours fermés : pas pour le service client
        envoyer(get("/api/admin/disponibilites"), null, serviceClient, null).andExpect(status().isForbidden());
    }
}
