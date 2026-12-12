package sn.boutique.commande;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.ResultActions;
import sn.boutique.administration.utilisateur.UtilisateurInterneService;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.commande.facture.EncaissementService;
import sn.boutique.compte.modele.Role;
import sn.boutique.compte.modele.Utilisateur;
import sn.boutique.installation.modele.Creneau;
import sn.boutique.installation.modele.Prestation;
import sn.boutique.installation.modele.Supplement;
import sn.boutique.installation.service.PurgePhotosIntervention;
import sn.boutique.marketing.service.conversion.ConversionMetaService;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.support.ClientMailpit;
import sn.boutique.support.FauxStockageMedia;
import tools.jackson.databind.JsonNode;

/**
 * Espace technicien (E2c) : accès limité à ses interventions et coupé à la désactivation, affectation sans double
 * réservation, déroulé, actions rejouées sans doublon, suppléments et facture complémentaire, photos privées, caisse.
 */
class InterventionTest extends CommandeTestBase {

    private static final AtomicLong COMPTEUR = new AtomicLong(System.nanoTime() % 1_000_000 + 9_000_000);

    @Autowired
    FauxStockageMedia stockage;
    @Autowired
    EncaissementService encaissement;
    @Autowired
    ConversionMetaService conversions;
    @Autowired
    PurgePhotosIntervention purge;
    @Autowired
    UtilisateurInterneService equipe;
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
        // plus aucun rendez-vous ni argent en attente pour un autre test
        jdbc.sql("update rendez_vous set statut = 'ANNULE', a_appeler = null, technicien_id = null").update();
        jdbc.sql("delete from encaissement_technicien").update();
        jdbc.sql("delete from remise_technicien").update();
    }

    // ------------------------------------------------------------------ données

    private record Passee(String numero, long id, long rdv, long total) {
    }

    private Passee commande(String email) throws Exception {
        VarianteProduit variante = variante(100_000, 50);
        Prestation prestation = enTransaction(e -> {
            Prestation p = new Prestation("I-" + Long.toString(COMPTEUR.incrementAndGet(), 36).toUpperCase(), "Installation split", 20_000);
            p.setInclus("3 m de liaison");
            e.persist(p);
            return p;
        });
        jdbc.sql("update produit set prestation_id = :p, installation_obligatoire = true where id = :id")
                .param("p", prestation.getId()).param("id", variante.getProduit().getId()).update();
        String jeton = panierAvec(variante, 1);
        long total = corps(mockMvc.perform(get("/api/panier?zone=" + zoneId)
                .cookie(new jakarta.servlet.http.Cookie(COOKIE, jeton)))).path("total").asLong();
        String telephone = "76%07d".formatted(COMPTEUR.incrementAndGet() % 10_000_000);
        String corps = requete(telephone, "A_LA_LIVRAISON", total, "Awa Diop", email).strip();
        corps = corps.substring(0, corps.length() - 1)
                + ",\"rendezVous\":{\"date\":\"%s\",\"creneau\":\"MATIN\"}}".formatted(aujourdhui().plusDays(5));
        JsonNode reponse = corps(commander(jeton, null, cle(), corps).andExpect(status().isCreated()));
        String numero = reponse.path("numero").asString();
        long id = jdbc.sql("select id from commande where numero = :n").param("n", numero).query(Long.class).single();
        // le jour de l'intervention est arrivé, et la commande est confirmée
        jdbc.sql("update rendez_vous set date_rdv = :d where commande_id = :c")
                .param("d", java.sql.Date.valueOf(aujourdhui())).param("c", id).update();
        jdbc.sql("update commande set statut = 'CONFIRMEE', expire_le = null where id = :c").param("c", id).update();
        long rdv = jdbc.sql("select id from rendez_vous where commande_id = :c").param("c", id).query(Long.class).single();
        return new Passee(numero, id, rdv, total);
    }

    private LocalDate aujourdhui() {
        return LocalDate.ofInstant(horloge.instant(), Creneau.DAKAR);
    }

    private Utilisateur technicien() {
        return utilisateur(Role.TECHNICIEN);
    }

    private ResultActions affecter(Passee c, Long technicienId) throws Exception {
        return envoyer(put("/api/admin/rendez-vous/" + c.numero() + "/technicien"), null,
                acces(utilisateur(Role.SERVICE_CLIENT)), "{\"technicienId\":%s,\"forcer\":true}".formatted(technicienId));
    }

    private ResultActions agir(String jeton, long rdv, UUID cle, String type, String autres) throws Exception {
        return envoyer(post("/api/technicien/interventions/" + rdv + "/actions"), null, jeton,
                "{\"cle\":\"%s\",\"type\":\"%s\"%s}".formatted(cle, type, autres));
    }

    private JsonNode tournee(String jeton) throws Exception {
        return corps(envoyer(get("/api/technicien/interventions"), null, jeton, null).andExpect(status().isOk()));
    }

    private long supplement(long prix) {
        return enTransaction(e -> {
            Supplement s = new Supplement("S-" + Long.toString(COMPTEUR.incrementAndGet(), 36).toUpperCase(),
                    "Mètre de liaison", prix);
            e.persist(s);
            return s;
        }).getId();
    }

    private static String fin(long montantCommande, String supplements, long montantSupplements) {
        return ",\"signataire\":\"Awa Diop\",\"atteste\":true,\"montantCommande\":%d,\"moyen\":\"ESPECES\",\"supplements\":[%s],\"montantSupplements\":%d"
                .formatted(montantCommande, supplements, montantSupplements);
    }

    @Test
    void surDevisLeTechnicienEncaisseToutOuPartieDuResteDu() throws Exception {
        Passee c = commande("awa@exemple.sn");
        // une commande issue d'un devis, avec un acompte déjà versé
        jdbc.sql("update commande set mode_paiement = 'SUR_DEVIS' where id = :c").param("c", c.id()).update();
        jdbc.sql("""
                insert into echeance_commande (commande_id, rang, nature, libelle, montant, date_echeance, statut,
                    date_paiement, moyen, auteur_nom)
                values (:c, 1, 'ACOMPTE', 'Acompte', 50000, current_date, 'PAYEE', now(), 'ESPECES', 'test')
                """).param("c", c.id()).update();
        Utilisateur moi = technicien();
        affecter(c, moi.getId()).andExpect(status().isNoContent());
        String jeton = acces(moi);
        long reste = c.total() - 50_000;

        assertThat(tournee(jeton).toString()).contains("\"aEncaisser\":" + reste);
        // les suppléments d'une telle commande sont ceux du devis : l'écran le dit
        assertThat(tournee(jeton).path("interventions").get(0).path("surDevis").asBoolean()).isTrue();
        agir(jeton, c.rdv(), UUID.randomUUID(), "TERMINER", fin(reste + 1, "", 0))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("MONTANT_SUPERIEUR_AU_TOTAL"));
        agir(jeton, c.rdv(), UUID.randomUUID(), "TERMINER", fin(10_000, "", 0)).andExpect(status().isOk());

        assertThat(jdbc.sql("select montant from encaissement_technicien where commande_id = :c and nature = 'COMMANDE'")
                .param("c", c.id()).query(Long.class).single()).isEqualTo(10_000);
        assertThat(jdbc.sql("select statut from commande where id = :c").param("c", c.id()).query(String.class).single())
                .isEqualTo("LIVREE");
    }

    // ------------------------------------------------------------------ accès

    @Test
    void leTechnicienNeVoitQueSesInterventionsDeLaVeilleASeptJours() throws Exception {
        Passee sienne = commande("awa@exemple.sn");
        Passee autre = commande("awa@exemple.sn");
        Passee lointaine = commande("awa@exemple.sn");
        Utilisateur moi = technicien();
        affecter(sienne, moi.getId()).andExpect(status().isNoContent());
        affecter(autre, technicien().getId()).andExpect(status().isNoContent());
        jdbc.sql("update rendez_vous set date_rdv = :d, technicien_id = :t where id = :r")
                .param("d", java.sql.Date.valueOf(aujourdhui().plusDays(8))).param("t", moi.getId()).param("r", lointaine.rdv()).update();
        String jeton = acces(moi);

        JsonNode tournee = tournee(jeton);
        assertThat(tournee.path("interventions").size()).isEqualTo(1);
        JsonNode i = tournee.path("interventions").get(0);
        assertThat(i.path("numero").asString()).isEqualTo(sienne.numero());
        assertThat(i.path("telephone").asString()).startsWith("+221");
        assertThat(i.path("aEncaisser").asLong()).isEqualTo(sienne.total());
        assertThat(i.path("prestations").get(0).path("inclus").asString()).isEqualTo("3 m de liaison");
        assertThat(tournee.toString()).doesNotContain(autre.numero()).doesNotContain(lointaine.numero());

        agir(jeton, autre.rdv(), UUID.randomUUID(), "EN_ROUTE", "").andExpect(status().isNotFound());
        envoyer(post("/api/technicien/interventions/" + autre.rdv() + "/photos"), null, jeton,
                "{\"cle\":\"%s\",\"moment\":\"AVANT\"}".formatted(UUID.randomUUID())).andExpect(status().isNotFound());
        // jamais le back-office, et personne d'autre dans l'espace technicien
        envoyer(get("/api/admin/commandes"), null, jeton, null).andExpect(status().isForbidden());
        envoyer(get("/api/technicien/interventions"), null, acces(utilisateur(Role.ADMIN)), null).andExpect(status().isForbidden());
    }

    @Test
    void unCompteDesactivePerdLAccesImmediatement() throws Exception {
        Utilisateur moi = technicien();
        String jeton = acces(moi);
        tournee(jeton);

        jdbc.sql("update utilisateur set actif = false where id = :i").param("i", moi.getId()).update();

        envoyer(get("/api/technicien/interventions"), null, jeton, null).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_INVALIDE"));
    }

    @Test
    void unTechnicienNAJamaisDeuxInterventionsSurLeMemeCreneau() throws Exception {
        Passee a = commande("awa@exemple.sn");
        Passee b = commande("awa@exemple.sn");
        Utilisateur t = technicien();
        affecter(a, t.getId()).andExpect(status().isNoContent());

        affecter(b, t.getId()).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TECHNICIEN_OCCUPE"));
        jdbc.sql("update rendez_vous set creneau = 'APRES_MIDI' where id = :r").param("r", b.rdv()).update();
        affecter(b, t.getId()).andExpect(status().isNoContent());
        // une journée entière occupe les deux créneaux
        affecter(b, null).andExpect(status().isNoContent());
        jdbc.sql("update rendez_vous set creneau = 'MATIN', duree_creneaux = 2 where id = :r").param("r", b.rdv()).update();
        jdbc.sql("update rendez_vous set creneau = 'APRES_MIDI' where id = :r").param("r", a.rdv()).update();
        affecter(b, t.getId()).andExpect(status().isConflict());
        affecter(b, utilisateur(Role.SERVICE_CLIENT).getId()).andExpect(status().isUnprocessableContent());
    }

    @Test
    void deuxAffectationsSimultaneesDuMemeTechnicienNEnLaissentPasserQuUne() throws Exception {
        List<Passee> commandes = List.of(commande(null), commande(null), commande(null));
        Utilisateur t = technicien();
        String equipe = acces(utilisateur(Role.SERVICE_CLIENT));
        ExecutorService executeur = Executors.newFixedThreadPool(commandes.size());
        CountDownLatch depart = new CountDownLatch(1);
        try {
            List<Callable<Integer>> demandes = commandes.stream().<Callable<Integer>>map(c -> () -> {
                depart.await();
                return envoyer(put("/api/admin/rendez-vous/" + c.numero() + "/technicien"), null, equipe,
                        "{\"technicienId\":%d,\"forcer\":true}".formatted(t.getId())).andReturn().getResponse().getStatus();
            }).toList();
            List<Future<Integer>> reponses = new ArrayList<>();
            demandes.forEach(d -> reponses.add(executeur.submit(d)));
            depart.countDown();
            List<Integer> statuts = new ArrayList<>();
            for (Future<Integer> r : reponses) {
                statuts.add(r.get());
            }
            assertThat(statuts).containsExactlyInAnyOrder(204, 409, 409);
        } finally {
            executeur.shutdownNow();
        }
    }

    // ------------------------------------------------------------------ déroulé

    @Test
    void deuxEnvoisDeLaMemeActionNOntQuUnEffet() throws Exception {
        Passee c = commande("route-" + COMPTEUR.incrementAndGet() + "@exemple.sn");
        Utilisateur t = technicien();
        affecter(c, t.getId()).andExpect(status().isNoContent());
        String jeton = acces(t);
        UUID depart = UUID.randomUUID();

        agir(jeton, c.rdv(), depart, "EN_ROUTE", "").andExpect(status().isOk()).andExpect(jsonPath("$.etape").value("EN_ROUTE"));
        agir(jeton, c.rdv(), depart, "EN_ROUTE", "").andExpect(status().isOk());
        assertThat(compter("select count(*) from action_technicien where rendez_vous_id = ?", c.rdv())).isEqualTo(1);
        agir(jeton, c.rdv(), depart, "ARRIVE", "").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CLE_REUTILISEE"));

        agir(jeton, c.rdv(), UUID.randomUUID(), "ARRIVE", "").andExpect(status().isOk()).andExpect(jsonPath("$.etape").value("SUR_PLACE"));
        long supplement = supplement(5_000);
        UUID cloture = UUID.randomUUID();
        String contenu = fin(c.total(), "{\"supplementId\":%d,\"quantite\":2}".formatted(supplement), 10_000);
        agir(jeton, c.rdv(), cloture, "TERMINER", contenu).andExpect(status().isOk()).andExpect(jsonPath("$.etape").value("TERMINEE"));
        agir(jeton, c.rdv(), cloture, "TERMINER", contenu).andExpect(status().isOk());
        // une autre clé ne refait pas la fin non plus
        agir(jeton, c.rdv(), UUID.randomUUID(), "TERMINER", contenu).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DEJA_TERMINEE"));

        assertThat(statut(c.numero())).isEqualTo("LIVREE");
        assertThat(compter("select count(*) from facture where commande_id = ?", c.id())).isEqualTo(2);
        assertThat(jdbc.sql("select total_ttc from facture where commande_id = :c order by complementaire")
                .param("c", c.id()).query(Long.class).list()).containsExactly(c.total(), 10_000L);
        assertThat(compter("select count(*) from ligne_commande where commande_id = ? and type = 'SUPPLEMENT'", c.id())).isEqualTo(1);
        assertThat(compter("select total from commande where id = ?", c.id())).isEqualTo(c.total() + 10_000);
        assertThat(jdbc.sql("select nature || ' ' || montant from encaissement_technicien where rendez_vous_id = :r order by nature")
                .param("r", c.rdv()).query(String.class).list())
                .containsExactly("COMMANDE " + c.total(), "SUPPLEMENTS 10000");
        // créditer la facture des suppléments ne rembourse pas la commande
        String complementaire = jdbc.sql("select numero from facture where commande_id = :c and complementaire")
                .param("c", c.id()).query(String.class).single();
        envoyer(post("/api/admin/factures/" + complementaire + "/avoirs"), null, acces(utilisateur(Role.ADMIN)),
                "{\"motif\":\"Supplément non dû\",\"total\":true}").andExpect(status().isCreated());
        assertThat(statut(c.numero())).isEqualTo("LIVREE");
        // le rendez-vous d'une installation faite ne bouge plus
        envoyer(put("/api/admin/rendez-vous/" + c.numero()), null, acces(utilisateur(Role.SERVICE_CLIENT)),
                "{\"date\":\"%s\",\"creneau\":\"MATIN\",\"forcer\":true}".formatted(aujourdhui().plusDays(3)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INTERVENTION_FAITE"));
    }

    @Test
    void leClientEstPrevenuDuDepartPuisRecoitLeRecapitulatif() throws Exception {
        String email = "recap-" + COMPTEUR.incrementAndGet() + "@exemple.sn";
        Passee c = commande(email);
        Utilisateur t = technicien();
        affecter(c, t.getId()).andExpect(status().isNoContent());
        String jeton = acces(t);
        ClientMailpit mailpit = new ClientMailpit(urlMailpit);
        mailpit.attendre(email, 1);

        agir(jeton, c.rdv(), UUID.randomUUID(), "EN_ROUTE", "").andExpect(status().isOk());
        assertThat(mailpit.attendre(email, 2)).anySatisfy(m -> {
            assertThat(m.sujet()).startsWith("Votre technicien est en route");
            assertThat(m.texte()).contains(t.getPrenom());
        });
        agir(jeton, c.rdv(), UUID.randomUUID(), "TERMINER", fin(c.total(), "", 0)).andExpect(status().isOk());
        assertThat(mailpit.attendre(email, 4)).anySatisfy(m -> {
            assertThat(m.sujet()).startsWith("Récapitulatif de votre installation");
            assertThat(m.texte()).contains("a attesté");
        });
    }

    @Test
    void laFactureComplementaireSeLitDansLeCompteEtSeCrediteSansRendreCeQuiNAPasEtePaye() throws Exception {
        Passee c = commande("awa@exemple.sn");
        Utilisateur t = technicien();
        affecter(c, t.getId()).andExpect(status().isNoContent());
        Utilisateur client = utilisateur(Role.CLIENT);
        jdbc.sql("update commande set utilisateur_id = :u where id = :c").param("u", client.getId()).param("c", c.id()).update();
        // 10 000 FCFA de suppléments, 4 000 encaissés
        agir(acces(t), c.rdv(), UUID.randomUUID(), "TERMINER",
                fin(c.total(), "{\"supplementId\":%d,\"quantite\":2}".formatted(supplement(5_000)), 4_000)
                        + ",\"motifEcart\":\"MONNAIE_MANQUANTE\"").andExpect(status().isOk());
        String numero = jdbc.sql("select numero from facture where commande_id = :c and complementaire")
                .param("c", c.id()).query(String.class).single();
        String principale = jdbc.sql("select numero from facture where commande_id = :c and not complementaire")
                .param("c", c.id()).query(String.class).single();
        String compte = acces(client);
        String base = "/api/compte/commandes/" + c.numero();

        JsonNode detail = corps(envoyer(get(base), null, compte, null).andExpect(status().isOk()));
        assertThat(detail.path("numerosFacturesComplementaires").get(0).asString()).isEqualTo(numero);
        envoyer(get(base + "/factures/" + numero), null, compte, null).andExpect(status().isOk());
        envoyer(get(base + "/factures/" + principale), null, compte, null).andExpect(status().isNotFound());
        envoyer(get(base + "/factures/" + numero), null, acces(utilisateur(Role.CLIENT)), null).andExpect(status().isNotFound());
        // le récapitulatif de CETTE intervention (l'adresse reçoit les e-mails de nombreux tests)
        assertThat(new ClientMailpit(urlMailpit).attendreContenant("awa@exemple.sn", numero).sujet()).isNotBlank();

        // premier retour : couvert par les 6 000 jamais payés, rien à rendre
        String admin = acces(utilisateur(Role.ADMIN));
        String retour = "{\"motif\":\"Mètre non posé\",\"lignes\":[{\"rang\":1,\"quantite\":1}],\"facture\":\"%s\"}"
                .formatted(numero);
        JsonNode premier = corps(envoyer(post("/api/admin/commandes/" + c.numero() + "/retour-client"), null, admin, retour)
                .andExpect(status().isCreated()));
        assertThat(premier.path("argentARendre").asLong()).isZero();
        // second : 1 000 encore dus sont absorbés, 4 000 reviennent au client
        JsonNode second = corps(envoyer(post("/api/admin/commandes/" + c.numero() + "/retour-client"), null, admin, retour)
                .andExpect(status().isCreated()));
        assertThat(second.path("argentARendre").asLong()).isEqualTo(4_000);

        assertThat(statut(c.numero())).isEqualTo("LIVREE");
        JsonNode apres = corps(envoyer(get(base), null, compte, null));
        assertThat(apres.path("numerosAvoirs").size()).isEqualTo(2);
        envoyer(get(base + "/avoirs/" + apres.path("numerosAvoirs").get(0).asString()), null, compte, null)
                .andExpect(status().isOk());
        JsonNode fiche = corps(envoyer(get("/api/admin/commandes/" + c.numero()), null, admin, null));
        assertThat(fiche.path("complementaires").get(0).path("facture").path("numero").asString()).isEqualTo(numero);
        assertThat(fiche.path("complementaires").get(0).path("avoirs").size()).isEqualTo(2);
        assertThat(fiche.path("avoirs").size()).isZero();
    }

    @Test
    void laFinExigeLAttestationEtLesPrixSontCeuxDuCatalogue() throws Exception {
        Passee c = commande("awa@exemple.sn");
        Utilisateur t = technicien();
        affecter(c, t.getId()).andExpect(status().isNoContent());
        String jeton = acces(t);
        long supplement = supplement(5_000);

        agir(jeton, c.rdv(), UUID.randomUUID(), "TERMINER", ",\"signataire\":\"Awa\",\"atteste\":false")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("ATTESTATION_REQUISE"));
        String ligne = "{\"supplementId\":%d,\"quantite\":1}".formatted(supplement);
        agir(jeton, c.rdv(), UUID.randomUUID(), "TERMINER", fin(c.total(), ligne, 6_000))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("MONTANT_SUPERIEUR_AU_TOTAL"));
        agir(jeton, c.rdv(), UUID.randomUUID(), "TERMINER", fin(c.total(), ligne, 3_000))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("MOTIF_ECART_REQUIS"));
        // un refus ne laisse rien derrière lui : ni livraison, ni facture, ni clé consommée
        assertThat(statut(c.numero())).isEqualTo("CONFIRMEE");
        assertThat(compter("select count(*) from facture where commande_id = ?", c.id())).isZero();
        assertThat(compter("select count(*) from action_technicien where rendez_vous_id = ?", c.rdv())).isZero();
    }

    @Test
    void onNePartPasPourUneCommandeNonConfirmeeEtUnEchecPasseDansLaListeAAppeler() throws Exception {
        Passee c = commande("awa@exemple.sn");
        jdbc.sql("update commande set statut = 'EN_ATTENTE_CONFIRMATION' where id = :c").param("c", c.id()).update();
        Utilisateur t = technicien();
        affecter(c, t.getId()).andExpect(status().isNoContent());
        String jeton = acces(t);

        agir(jeton, c.rdv(), UUID.randomUUID(), "EN_ROUTE", "").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("COMMANDE_NON_CONFIRMEE"));
        agir(jeton, c.rdv(), UUID.randomUUID(), "IMPOSSIBLE", ",\"motif\":\"Client absent\"").andExpect(status().isOk())
                .andExpect(jsonPath("$.etape").value("IMPOSSIBLE"));
        assertThat(jdbc.sql("select a_appeler from rendez_vous where id = :r").param("r", c.rdv()).query(String.class).single())
                .isEqualTo("IMPOSSIBLE");
    }

    // ------------------------------------------------------------------ photos

    @Test
    void lesPhotosSontPriveesEtUnEnvoiRepeteNEnCreePasDeuxFois() throws Exception {
        Passee c = commande("awa@exemple.sn");
        Utilisateur t = technicien();
        affecter(c, t.getId()).andExpect(status().isNoContent());
        String jeton = acces(t);
        UUID cle = UUID.randomUUID();
        String chemin = "/api/technicien/interventions/" + c.rdv() + "/photos";
        String demande = "{\"cle\":\"%s\",\"moment\":\"APRES\"}".formatted(cle);

        JsonNode envoi = corps(envoyer(post(chemin), null, jeton, demande).andExpect(status().isOk())).path("envoi");
        assertThat(envoi.path("parametres").path("type").asString()).isEqualTo("authenticated");
        String idPublic = envoi.path("parametres").path("public_id").asString();
        assertThat(idPublic).contains("/interventions/" + c.rdv() + "/");
        envoyer(post(chemin + "/" + cle + "/confirmation"), null, jeton, null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PHOTO_ABSENTE"));

        stockage.recevoirPhotoPrivee(idPublic);
        envoyer(post(chemin + "/" + cle + "/confirmation"), null, jeton, null).andExpect(status().isNoContent());
        envoyer(post(chemin + "/" + cle + "/confirmation"), null, jeton, null).andExpect(status().isNoContent());
        envoyer(post(chemin), null, jeton, demande).andExpect(jsonPath("$.dejaRecue").value(true));
        assertThat(compter("select count(*) from photo_intervention where rendez_vous_id = ?", c.rdv())).isEqualTo(1);
        assertThat(tournee(jeton).path("interventions").get(0).path("photos").size()).isEqualTo(1);
    }

    // ------------------------------------------------------------------ caisse

    @Test
    void laRemiseSoldeLaCaisseAvecLEcartTraceEtSousReauthentification() throws Exception {
        Passee c = commande("awa@exemple.sn");
        Utilisateur t = technicien();
        affecter(c, t.getId()).andExpect(status().isNoContent());
        agir(acces(t), c.rdv(), UUID.randomUUID(), "TERMINER", fin(c.total(), "", 0)).andExpect(status().isOk());
        Utilisateur admin = utilisateur(Role.ADMIN);
        String jeton = acces(admin);

        JsonNode caisse = corps(envoyer(get("/api/admin/caisse"), null, jeton, null).andExpect(status().isOk()));
        assertThat(caisseDe(caisse, t).path("attendu").asLong()).isEqualTo(c.total());
        assertThat(caisse.path("totalNonRemis").asLong()).isGreaterThanOrEqualTo(c.total());
        JsonNode actions = corps(envoyer(get("/api/admin/tableau-de-bord/actions"), null, jeton, null));
        assertThat(actions.toString()).contains("ARGENT_NON_REMIS");

        String chemin = "/api/admin/caisse/" + t.getId() + "/remises";
        String corps = "{\"montantAttendu\":%d,\"montantRemis\":%d%s}";
        envoyer(post(chemin), null, accesSansReauthentification(admin), corps.formatted(c.total(), c.total(), ""))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("REAUTHENTIFICATION_REQUISE"));
        envoyer(post(chemin), null, jeton, corps.formatted(c.total() - 1, c.total(), ""))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CAISSE_MODIFIEE"));
        envoyer(post(chemin), null, jeton, corps.formatted(c.total(), c.total() - 2_000, ""))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("MOTIF_ECART_REQUIS"));
        envoyer(post(chemin), null, jeton, corps.formatted(c.total(), c.total() - 2_000, ",\"motif\":\"Monnaie manquante\""))
                .andExpect(status().isNoContent());
        envoyer(post(chemin), null, jeton, corps.formatted(c.total(), c.total(), "")).andExpect(status().isConflict());

        assertThat(jdbc.sql("select ecart from remise_technicien where technicien_id = :t").param("t", t.getId())
                .query(Long.class).list()).containsExactly(2_000L);
        assertThat(caisseDe(corps(envoyer(get("/api/admin/caisse"), null, jeton, null)), t).isMissingNode()).isTrue();
        assertThat(compter("select count(*) from journal_administration where action = 'CAISSE_TECHNICIEN_REMISE' "
                + "and utilisateur_id = ?", admin.getId())).isEqualTo(1);
        envoyer(get("/api/admin/caisse"), null, acces(utilisateur(Role.SERVICE_CLIENT)), null).andExpect(status().isForbidden());
    }

    // ------------------------------------------------------------------ commande déjà livrée

    @Test
    void surUneCommandeDejaLivreeLaFinNeRefaitNiLaFactureNiLAchatPublicitaire() throws Exception {
        long avant = jdbc.sql("select coalesce(max(id), 0) from journal_conversion").query(Long.class).single();
        try {
            Passee c = commande("awa@exemple.sn");
            jdbc.sql("update commande set consentement_publicitaire = true where id = :c").param("c", c.id()).update();
            Utilisateur t = technicien();
            affecter(c, t.getId()).andExpect(status().isNoContent());
            encaissement.livrer(c.numero(), "Livreur", utilisateur(Role.ADMIN).getId(), new EncaissementService.LivraisonRequete(
                    c.total(), EncaissementService.MoyenEncaissement.ESPECES, null, "Livreur", null, null));
            String facture = jdbc.sql("select numero from facture where commande_id = :c").param("c", c.id()).query(String.class).single();
            conversions.inscrireDues();
            jdbc.sql("update journal_conversion set statut = 'ENVOYEE' where commande_id = :c").param("c", c.id()).update();

            agir(acces(t), c.rdv(), UUID.randomUUID(), "TERMINER",
                    fin(0, "{\"supplementId\":%d,\"quantite\":1}".formatted(supplement(5_000)), 5_000)).andExpect(status().isOk());
            conversions.inscrireDues();

            assertThat(jdbc.sql("select numero from facture where commande_id = :c and not complementaire")
                    .param("c", c.id()).query(String.class).list()).containsExactly(facture);
            assertThat(jdbc.sql("select evenement || ' ' || statut from journal_conversion where commande_id = :c")
                    .param("c", c.id()).query(String.class).list()).containsExactly("Purchase ENVOYEE");
            assertThat(jdbc.sql("select nature from encaissement_technicien where rendez_vous_id = :r").param("r", c.rdv())
                    .query(String.class).list()).containsExactly("SUPPLEMENTS");
        } finally {
            jdbc.sql("delete from journal_conversion where id > :i").param("i", avant).update();
        }
    }

    // ------------------------------------------------------------------ paiements mobiles

    @Test
    void unPaiementMobileExigeLeNumeroMarchandEtResteAVerifierJusquAuRapprochement() throws Exception {
        Passee c = commande("awa@exemple.sn");
        Utilisateur t = technicien();
        affecter(c, t.getId()).andExpect(status().isNoContent());
        String jeton = acces(t);
        String wave = fin(c.total(), "", 0).replace("ESPECES", "WAVE_LIVREUR");

        assertThat(tournee(jeton).path("marchands").path("wave").isNull()).isTrue();
        agir(jeton, c.rdv(), UUID.randomUUID(), "TERMINER", wave).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("NUMERO_MARCHAND_ABSENT"));
        agir(jeton, c.rdv(), UUID.randomUUID(), "TERMINER",
                fin(c.total(), "", 0).replace("\"ESPECES\"", "\"AUTRE\",\"moyenPrecision\":\"mon numéro\""))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("MOYEN_NON_AUTORISE"));

        Utilisateur admin = utilisateur(Role.ADMIN);
        String jetonAdmin = acces(admin);
        JsonNode reglages = corps(envoyer(get("/api/admin/parametres/interventions"), null, jetonAdmin, null));
        assertThat(reglages.path("conservationPhotosMois").asInt()).isEqualTo(24);
        String chemin = "/api/admin/parametres/interventions?version=" + reglages.path("version").asLong();
        String nouveaux = "{\"numeroWave\":\"77 000 11 22\",\"numeroOrangeMoney\":\"\",\"conservationPhotosMois\":24}";
        envoyer(put(chemin), null, accesSansReauthentification(admin), nouveaux).andExpect(status().isForbidden());
        envoyer(put(chemin), null, jetonAdmin, nouveaux).andExpect(status().isOk());
        assertThat(tournee(jeton).path("marchands").path("wave").asString()).isEqualTo("77 000 11 22");

        agir(jeton, c.rdv(), UUID.randomUUID(), "TERMINER", wave).andExpect(status().isOk());

        JsonNode caisse = corps(envoyer(get("/api/admin/caisse"), null, jetonAdmin, null));
        assertThat(caisseDe(caisse, t).isMissingNode()).as("rien à remettre pour un paiement mobile").isTrue();
        assertThat(aVerifier(caisse, c.numero())).hasSize(1);
        long id = aVerifier(caisse, c.numero()).getFirst().path("id").asLong();
        assertThat(corps(envoyer(get("/api/admin/tableau-de-bord/actions"), null, jetonAdmin, null)).toString())
                .contains("PAIEMENTS_A_VERIFIER");
        envoyer(post("/api/admin/caisse/" + t.getId() + "/remises"), null, jetonAdmin,
                "{\"montantAttendu\":%d,\"montantRemis\":%d}".formatted(c.total(), c.total())).andExpect(status().isConflict());

        String rapprochement = "/api/admin/caisse/encaissements/" + id + "/rapprochement";
        envoyer(post(rapprochement), null, accesSansReauthentification(admin), "{\"reference\":\"TX-1\"}")
                .andExpect(status().isForbidden());
        envoyer(post(rapprochement), null, jetonAdmin, "{\"reference\":\" \"}").andExpect(status().isBadRequest());
        envoyer(post(rapprochement), null, jetonAdmin, "{\"reference\":\"TX-1\"}").andExpect(status().isNoContent());
        envoyer(post(rapprochement), null, jetonAdmin, "{\"reference\":\"TX-1\"}").andExpect(status().isConflict());
        assertThat(aVerifier(corps(envoyer(get("/api/admin/caisse"), null, jetonAdmin, null)), c.numero())).isEmpty();
        assertThat(compter("select count(*) from journal_administration where action = 'PAIEMENT_TECHNICIEN_RAPPROCHE' "
                + "and utilisateur_id = ?", admin.getId())).isEqualTo(1);
    }

    // ------------------------------------------------------------------ conservation des photos

    @Test
    void lesPhotosExpireesSontSupprimeesDuStockagePuisDeLaBaseAvecUneTrace() throws Exception {
        Passee c = commande("awa@exemple.sn");
        Utilisateur t = technicien();
        affecter(c, t.getId()).andExpect(status().isNoContent());
        String jeton = acces(t);
        String chemin = "/api/technicien/interventions/" + c.rdv() + "/photos";
        UUID ancienne = UUID.randomUUID();
        UUID recente = UUID.randomUUID();
        for (UUID cle : List.of(ancienne, recente)) {
            envoyer(post(chemin), null, jeton, "{\"cle\":\"%s\",\"moment\":\"AVANT\"}".formatted(cle)).andExpect(status().isOk());
        }
        jdbc.sql("update photo_intervention set date_creation = :d where cle = :c")
                .param("d", java.time.OffsetDateTime.ofInstant(horloge.instant(), java.time.ZoneOffset.UTC).minusMonths(24).minusDays(1))
                .param("c", ancienne).update();
        String idPublic = jdbc.sql("select id_public from photo_intervention where cle = :c").param("c", ancienne)
                .query(String.class).single();

        // une photo d'un autre environnement (base recopiée) n'est jamais touchée
        UUID ailleurs = UUID.randomUUID();
        jdbc.sql("""
                        insert into photo_intervention (cle, rendez_vous_id, technicien_id, moment, id_public, date_creation)
                        select :c, rendez_vous_id, technicien_id, moment, :p, date_creation from photo_intervention where cle = :a
                        """).param("c", ailleurs).param("p", "electromenager/interventions/" + ailleurs).param("a", ancienne).update();

        // le stockage refuse : la ligne reste, pour un nouvel essai
        stockage.provoquerEchecs(1);
        purge.purger();
        assertThat(compter("select count(*) from photo_intervention where rendez_vous_id = ?", c.rdv())).isEqualTo(3);

        assertThat(purge.purger()).isPositive();
        assertThat(stockage.suppressions()).contains(idPublic);
        assertThat(jdbc.sql("select cle from photo_intervention where rendez_vous_id = :r").param("r", c.rdv())
                .query(UUID.class).list()).containsExactlyInAnyOrder(recente, ailleurs);
        assertThat(jdbc.sql("select count(*) from journal_administration where action = 'PHOTO_INTERVENTION_SUPPRIMEE' "
                + "and entite_id = :e").param("e", ancienne.toString()).query(Long.class).single()).isEqualTo(1);
    }

    // ------------------------------------------------------------------ version de repli (ADR 0017)

    @Test
    void aucunTechnicienNEstCreeTantQueLaVersionDeRepliNeSaitPasLeLire() {
        ReflectionTestUtils.setField(equipe, "repliMigration", "49");
        try {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> equipe.inviter(
                    "repli-" + COMPTEUR.incrementAndGet() + "@exemple.sn", "Moussa", "Fall", Role.TECHNICIEN))
                    .isInstanceOf(ConflitException.class).hasMessageContaining("version de repli");
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> equipe.changerRole(
                    utilisateur(Role.SUPER_ADMIN).getId(), utilisateur(Role.SERVICE_CLIENT).getId(), Role.TECHNICIEN))
                    .isInstanceOf(ConflitException.class);
            ReflectionTestUtils.setField(equipe, "repliMigration", "50");
            Utilisateur cible = utilisateur(Role.SERVICE_CLIENT);
            assertThat(equipe.changerRole(utilisateur(Role.SUPER_ADMIN).getId(), cible.getId(), Role.TECHNICIEN).getRole())
                    .isEqualTo(Role.TECHNICIEN);
        } finally {
            ReflectionTestUtils.setField(equipe, "repliMigration", "");
        }
    }

    private static JsonNode caisseDe(JsonNode vue, Utilisateur technicien) {
        for (JsonNode caisse : vue.path("caisses")) {
            if (caisse.path("technicienId").asLong() == technicien.getId()) {
                return caisse;
            }
        }
        return tools.jackson.databind.node.MissingNode.getInstance();
    }

    private static List<JsonNode> aVerifier(JsonNode vue, String numero) {
        List<JsonNode> lignes = new java.util.ArrayList<>();
        vue.path("aVerifier").forEach(ligne -> {
            if (ligne.path("numero").asString().equals(numero)) {
                lignes.add(ligne);
            }
        });
        return lignes;
    }
}
