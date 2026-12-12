package sn.boutique.commande;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.commande.paiement.ConfirmationPaiementService;
import sn.boutique.commande.paiement.FournisseurPaiement.Statut;
import sn.boutique.compte.modele.Role;
import sn.boutique.noyau.config.ProprietesBoutique;
import tools.jackson.databind.JsonNode;

/**
 * Tableau de bord (6g) : compteurs d'actions limités au rôle, mesurés par différence (les compteurs sont globaux et d'autres
 * tests laissent des données) ; chiffres d'une période lointaine bâtie ici de toutes pièces, donc exacts ; définitions
 * (commande passée, retenue, source, « direct ou inconnu », annulations à la livraison, taux paniers → commandes).
 */
class TableauDeBordTest extends CommandeTestBase {

    private static final AtomicLong COMPTEUR = new AtomicLong(System.nanoTime() % 1_000_000 + 9_000_000);
    private static final AtomicLong FENETRE = new AtomicLong(System.nanoTime() % 2_000);

    @Autowired
    ProprietesBoutique proprietesBoutique;

    @Autowired
    ConfirmationPaiementService confirmation;

    private ResultActions lire(String chemin, String acces) throws Exception {
        return envoyer(get(chemin), null, acces, null);
    }

    private JsonNode actions(Role role) throws Exception {
        return corps(lire("/api/admin/tableau-de-bord/actions", acces(utilisateur(role))).andExpect(status().isOk()));
    }

    private static JsonNode action(JsonNode reponse, String code) {
        for (JsonNode a : reponse.get("actions")) {
            if (code.equals(a.get("code").asString())) {
                return a;
            }
        }
        return null;
    }

    private static List<String> codes(JsonNode reponse) {
        List<String> codes = new ArrayList<>();
        reponse.get("actions").forEach(a -> codes.add(a.get("code").asString()));
        return codes;
    }

    private static long nombre(JsonNode reponse, String code) {
        return action(reponse, code).get("nombre").asLong();
    }

    // ------------------------------------------------------------------------------------------ actions et rôles

    @Test
    void chaqueRoleNeVoitQueLesCompteursDesEcransQuIlPeutOuvrir() throws Exception {
        assertThat(codes(actions(Role.SERVICE_CLIENT))).containsExactly("COMMANDES_A_CONFIRMER", "SAV_OUVERTES", "MESSAGES_A_APPELER", "AVIS_EN_ATTENTE");
        assertThat(codes(actions(Role.GESTIONNAIRE_STOCK))).containsExactly("COMMANDES_A_CONFIRMER", "STOCK_RUPTURES", "STOCK_FAIBLE");
        for (Role administration : new Role[] {Role.ADMIN, Role.SUPER_ADMIN}) {
            assertThat(codes(actions(administration))).containsExactly("COMMANDES_A_CONFIRMER", "ECARTS", "REMBOURSEMENTS_EN_LIGNE",
                    "REMBOURSEMENTS_EN_MAIN_PROPRE", "ARGENT_NON_REMIS", "PAIEMENTS_A_VERIFIER", "CONVERSIONS_EN_ECHEC", "SAV_OUVERTES", "MESSAGES_A_APPELER", "AVIS_EN_ATTENTE", "STOCK_RUPTURES", "STOCK_FAIBLE");
        }
        // Chaque compteur mène à un écran de l'administration
        for (JsonNode a : actions(Role.ADMIN).get("actions")) {
            assertThat(a.get("lien").asString()).startsWith("/admin/");
        }
    }

    @Test
    void lesCompteursMontentQuandUneActionApparaitEtLesMontantsSontExacts() throws Exception {
        JsonNode avant = actions(Role.SUPER_ADMIN);
        long jour = FENETRE.addAndGet(3);
        LocalDate date = LocalDate.of(2003, 1, 1).plusDays(jour);
        List<String> numeros = new ArrayList<>();
        try {
            // À confirmer : une commande à la livraison en attente d'appel
            long enAttente = commande(numeros, date, "A_LA_LIVRAISON", "EN_ATTENTE_CONFIRMATION", 10_000, null, null, null, null, null);
            // Écart à régulariser de 700 FCFA
            long avecEcart = commande(numeros, date, "A_LA_LIVRAISON", "LIVREE", 10_000, null, null, null, null, null);
            jdbc.sql("update commande set ecart_encaissement = 700 where id = :id").param("id", avecEcart).update();
            // Paiement en ligne à rembourser (montant à rendre 4 000 sur 9 000) et remise en main propre de 1 500
            long enLigne = commande(numeros, date, "MOBILE_MONEY", "PAYEE", 9_000, null, null, null, null, null);
            jdbc.sql("insert into paiement (commande_id, fournisseur, reference_externe, montant, statut, montant_a_rembourser) "
                    + "values (:c, 'PAYDUNYA', :r, 9000, 'A_REMBOURSER', 4000)").param("c", enLigne).param("r", "tb-" + COMPTEUR.incrementAndGet()).update();
            jdbc.sql("insert into remise_client (commande_id, avoir_numero, montant, date_creation) values (:c, :a, 1500, now())")
                    .param("c", enLigne).param("a", "AV-2003-" + COMPTEUR.incrementAndGet()).update();
            // Avis à modérer
            // Un produit à stock confortable : ni rupture ni stock faible, quel que soit le contenu de la base
            long produit = variante(1_000, 10).getProduit().getId();
            jdbc.sql("insert into avis (produit_id, nom_auteur, note, titre, commentaire, achat_verifie, statut) "
                    + "values (:p, 'Test T.', 4, 'Bien', 'Bien', false, 'EN_ATTENTE')").param("p", produit).update();
            // Demande SAV sans réponse
            jdbc.sql("insert into demande_sav (commande_id, motif, description, statut) values (:c, 'GARANTIE', 'Question', 'OUVERTE')")
                    .param("c", enAttente).update();
            // Stock : une variante en rupture, une à stock faible (1 pour un seuil de 2)
            variante(1_000, 0);
            variante(1_000, 1);

            JsonNode apres = actions(Role.SUPER_ADMIN);
            assertThat(nombre(apres, "COMMANDES_A_CONFIRMER") - nombre(avant, "COMMANDES_A_CONFIRMER")).isEqualTo(1);
            assertThat(nombre(apres, "ECARTS") - nombre(avant, "ECARTS")).isEqualTo(1);
            assertThat(montant(apres, "ECARTS") - montant(avant, "ECARTS")).isEqualTo(700);
            assertThat(nombre(apres, "REMBOURSEMENTS_EN_LIGNE") - nombre(avant, "REMBOURSEMENTS_EN_LIGNE")).isEqualTo(1);
            assertThat(montant(apres, "REMBOURSEMENTS_EN_LIGNE") - montant(avant, "REMBOURSEMENTS_EN_LIGNE")).isEqualTo(4_000);
            assertThat(nombre(apres, "REMBOURSEMENTS_EN_MAIN_PROPRE") - nombre(avant, "REMBOURSEMENTS_EN_MAIN_PROPRE")).isEqualTo(1);
            assertThat(montant(apres, "REMBOURSEMENTS_EN_MAIN_PROPRE") - montant(avant, "REMBOURSEMENTS_EN_MAIN_PROPRE")).isEqualTo(1_500);
            assertThat(nombre(apres, "AVIS_EN_ATTENTE") - nombre(avant, "AVIS_EN_ATTENTE")).isEqualTo(1);
            assertThat(nombre(apres, "SAV_OUVERTES") - nombre(avant, "SAV_OUVERTES")).isEqualTo(1);
            assertThat(action(apres, "SAV_OUVERTES").get("dont").asLong() - action(avant, "SAV_OUVERTES").get("dont").asLong()).isEqualTo(1);
            assertThat(nombre(apres, "STOCK_RUPTURES") - nombre(avant, "STOCK_RUPTURES")).isEqualTo(1);
            assertThat(nombre(apres, "STOCK_FAIBLE") - nombre(avant, "STOCK_FAIBLE")).isEqualTo(1);
            // Les commandes de 2003 sont anciennes : l'ancienneté du plus ancien à confirmer se compte en années
            assertThat(action(apres, "COMMANDES_A_CONFIRMER").get("ancienneteJours").asLong()).isGreaterThan(365);
        } finally {
            nettoyer(numeros);
            jdbc.sql("delete from avis where nom_auteur = 'Test T.' and titre = 'Bien' and statut = 'EN_ATTENTE'").update();
        }
    }

    private static long montant(JsonNode reponse, String code) {
        JsonNode m = action(reponse, code).get("montant");
        return m == null || m.isNull() ? 0 : m.asLong();
    }

    // ------------------------------------------------------------------------------------------ chiffres

    @Test
    void lesChiffresDUnePeriodeAppliquentLesDefinitionsAnnoncees() throws Exception {
        long jour = FENETRE.addAndGet(3);
        LocalDate date = LocalDate.of(2004, 1, 1).plusDays(jour);
        VarianteProduit a = variante(25_000, 50);
        VarianteProduit b = variante(80_000, 50);
        VarianteProduit c = variante(10_000, 50);
        List<String> numeros = new ArrayList<>();
        List<String> jetons = new ArrayList<>();
        try {
            long o1 = commande(numeros, date, "A_LA_LIVRAISON", "CONFIRMEE", 50_000, null, " Facebook ", null, null, null);
            ligne(o1, a, 2, 50_000);
            long o2 = commande(numeros, date, "A_LA_LIVRAISON", "LIVREE", 30_000, null, null, "gclid-test", null, null);
            ligne(o2, a, 1, 30_000);
            commande(numeros, date, "A_LA_LIVRAISON", "ANNULEE", 20_000, "FAUX_NUMERO", null, null, null, null);
            commande(numeros, date, "A_LA_LIVRAISON", "ANNULEE", 10_000, null, null, null, null, null);
            commande(numeros, date, "A_LA_LIVRAISON", "ANNULEE", 10_000, "CLIENT_INJOIGNABLE", null, null, null, null);
            long o6 = commande(numeros, date, "MOBILE_MONEY", "PAYEE", 80_000, null, null, null, null, "https://www.exemple-moteur.sn/recherche?q=pc");
            ligne(o6, b, 1, 80_000);
            // Paiement en ligne jamais abouti : ni en attente, ni expiré sans paiement ne comptent
            commande(numeros, date, "MOBILE_MONEY", "EN_ATTENTE_PAIEMENT", 15_000, null, null, null, null, null);
            commande(numeros, date, "MOBILE_MONEY", "ANNULEE", 15_000, "DELAI_DEPASSE", null, null, null, null);
            // Le site lui-même comme référent, ou aucune source : « direct ou inconnu »
            long o9 = commande(numeros, date, "A_LA_LIVRAISON", "EN_ATTENTE_CONFIRMATION", 10_000, null, null, null, null,
                    proprietesBoutique.urlSiteSansBarre() + "/produit/x");
            ligne(o9, c, 1, 10_000);
            commande(numeros, date, "A_LA_LIVRAISON", "EN_ATTENTE_CONFIRMATION", 10_000, null, null, null, null, null);
            // 20 paniers modifiés ce jour-là
            for (int i = 0; i < 20; i++) {
                String jeton = "%064x".formatted(COMPTEUR.incrementAndGet());
                jetons.add(jeton);
                jdbc.sql("insert into panier (jeton_invite, date_creation, date_modification) values (:j, :d, :d)")
                        .param("j", jeton).param("d", java.sql.Timestamp.from(date.atTime(11, 0).toInstant(ZoneOffset.UTC))).update();
            }

            JsonNode r = corps(lire("/api/admin/tableau-de-bord/chiffres?du=" + date + "&au=" + date, acces(utilisateur(Role.ADMIN)))
                    .andExpect(status().isOk()));
            JsonNode cmd = r.get("commandes");
            assertThat(cmd.get("passees").asLong()).as("passées").isEqualTo(8);
            assertThat(cmd.get("annulees").asLong()).as("annulées").isEqualTo(3);
            assertThat(cmd.get("retenues").asLong()).as("retenues").isEqualTo(5);
            assertThat(cmd.get("valeurRetenues").asLong()).isEqualTo(180_000);
            assertThat(cmd.get("panierMoyen").asLong()).isEqualTo(36_000);

            // Aucun encaissement ni avoir ce jour-là : net à zéro
            assertThat(r.get("encaissements").get("net").asLong()).isZero();

            JsonNode ventes = r.get("meilleuresVentes");
            assertThat(ventes.get(0).get("sku").asString()).isEqualTo(a.getSku());
            assertThat(ventes.get(0).get("quantite").asLong()).isEqualTo(3);
            assertThat(ventes.get(0).get("chiffreAffaires").asLong()).isEqualTo(80_000);
            assertThat(ventes.get(1).get("sku").asString()).isEqualTo(b.getSku());
            assertThat(ventes.get(2).get("sku").asString()).isEqualTo(c.getSku());

            JsonNode sources = r.get("sources");
            assertThat(sources).hasSize(4);
            assertThat(sources.get(0).get("source").asString()).isEqualTo("exemple-moteur.sn");
            assertThat(sources.get(0).get("chiffreAffaires").asLong()).isEqualTo(80_000);
            assertThat(sources.get(1).get("source").asString()).isEqualTo("facebook");
            assertThat(sources.get(2).get("source").asString()).isEqualTo("google");
            assertThat(sources.get(3).get("source").asString()).isEqualTo("direct ou inconnu");
            assertThat(sources.get(3).get("directOuInconnu").asBoolean()).isTrue();
            assertThat(sources.get(3).get("commandes").asLong()).isEqualTo(2);
            assertThat(sources.get(0).get("directOuInconnu").asBoolean()).isFalse();

            JsonNode livraison = r.get("annulationsLivraison");
            assertThat(livraison.get("commandes").asLong()).isEqualTo(7);
            assertThat(livraison.get("annulees").asLong()).isEqualTo(3);
            assertThat(livraison.get("tauxBp").asInt()).isEqualTo(4_286);
            List<String> motifs = new ArrayList<>();
            livraison.get("parMotif").forEach(m -> motifs.add(m.get("motif").asString() + "=" + m.get("nombre").asLong()));
            assertThat(motifs).containsExactly("CLIENT_INJOIGNABLE=1", "FAUX_NUMERO=1", "NON_RENSEIGNE=1");
            assertThat(livraison.get("parMotif").get(1).get("libelle").asString()).isEqualTo("Faux numéro");

            JsonNode paniers = r.get("paniers");
            assertThat(paniers.get("actifs").asLong()).isEqualTo(20);
            assertThat(paniers.get("commandes").asLong()).isEqualTo(8);
            assertThat(paniers.get("tauxBp").asInt()).isEqualTo(4_000);

            assertThat(r.get("serie").get("pas").asString()).isEqualTo("JOUR");
            assertThat(r.get("serie").get("points")).hasSize(1);
            assertThat(r.get("serie").get("points").get(0).get("commandes").asLong()).isEqualTo(8);
        } finally {
            nettoyer(numeros);
            for (String jeton : jetons) {
                jdbc.sql("delete from panier where jeton_invite = :j").param("j", jeton).update();
            }
        }
    }

    @Test
    void sansPaniersLeTauxNeDepassePasCentPourCentEtUneLonguePeriodeSeRegroupeParSemaine() throws Exception {
        LocalDate debut = LocalDate.of(1901, 1, 7).plusDays(7 * FENETRE.addAndGet(11));
        List<String> numeros = new ArrayList<>();
        try {
            commande(numeros, debut.plusDays(1), "A_LA_LIVRAISON", "EN_ATTENTE_CONFIRMATION", 10_000, null, null, null, null, null);
            commande(numeros, debut.plusDays(9), "A_LA_LIVRAISON", "EN_ATTENTE_CONFIRMATION", 10_000, null, null, null, null, null);
            commande(numeros, debut.plusDays(9), "A_LA_LIVRAISON", "EN_ATTENTE_CONFIRMATION", 10_000, null, null, null, null, null);
            JsonNode r = corps(lire("/api/admin/tableau-de-bord/chiffres?du=" + debut + "&au=" + debut.plusDays(69), acces(utilisateur(Role.ADMIN)))
                    .andExpect(status().isOk()));
            assertThat(r.get("paniers").get("tauxBp").asInt()).isEqualTo(10_000);
            assertThat(r.get("serie").get("pas").asString()).isEqualTo("SEMAINE");
            // Semaines pleines commençant un lundi (le 7 janvier 1901 est un lundi ; si loin dans le passé, aucun autre test n'écrit dans la fenêtre) : 10 semaines pour 70 jours
            assertThat(r.get("serie").get("points")).hasSize(10);
            assertThat(r.get("serie").get("points").get(0).get("debut").asString()).isEqualTo(debut.toString());
            assertThat(r.get("serie").get("points").get(0).get("commandes").asLong()).isEqualTo(1);
            assertThat(r.get("serie").get("points").get(1).get("commandes").asLong()).isEqualTo(2);
        } finally {
            nettoyer(numeros);
        }
    }

    @Test
    void lArgentEncaisseNetDAvoirsSuitLesEncaissementsLesPaiementsEnLigneEtLesAvoirs() throws Exception {
        String admin = acces(utilisateur(Role.ADMIN));
        LocalDate aujourdhui = horloge.instant().atZone(ZoneOffset.UTC).toLocalDate();
        String chemin = "/api/admin/tableau-de-bord/chiffres?du=" + aujourdhui + "&au=" + aujourdhui;
        JsonNode avant = corps(lire(chemin, admin).andExpect(status().isOk()));
        long encaisse = avant.get("encaissements").get("livraison").asLong();
        long enLigne = avant.get("encaissements").get("enLigne").asLong();
        long avoirs = avant.get("encaissements").get("avoirs").asLong();

        // Une vente à la livraison encaissée 12 000, puis une vente en ligne de 22 000 intégralement retournée (avoir de 22 000)
        VarianteProduit v = variante(10_000, 20);
        String numeroLivraison = corps(commander(panierAvec(v, 1), null, cle(), requete(telephoneUnique(), "A_LA_LIVRAISON", 12_000))
                .andExpect(status().isCreated())).path("numero").asString();
        envoyer(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/admin/commandes/{n}/confirmer", numeroLivraison),
                null, admin, null).andExpect(status().isOk());
        envoyer(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/admin/commandes/{n}/livrer", numeroLivraison),
                null, admin, "{\"montantRecu\":12000,\"moyen\":\"ESPECES\"}").andExpect(status().isOk());

        JsonNode apres = corps(lire(chemin, admin).andExpect(status().isOk()));
        JsonNode e = apres.get("encaissements");
        assertThat(e.get("livraison").asLong() - encaisse).isEqualTo(12_000);
        assertThat(e.get("enLigne").asLong()).isEqualTo(enLigne);
        assertThat(e.get("avoirs").asLong()).isEqualTo(avoirs);
        assertThat(e.get("net").asLong()).isEqualTo(e.get("livraison").asLong() + e.get("enLigne").asLong() - e.get("avoirs").asLong());
    }

    /** Date UTC d'un instant de l'horloge de test. */
    private LocalDate jourDeLHorloge() {
        return horloge.instant().atZone(ZoneOffset.UTC).toLocalDate();
    }

    private JsonNode chiffresDuJour(LocalDate jour) throws Exception {
        return corps(lire("/api/admin/tableau-de-bord/chiffres?du=" + jour + "&au=" + jour, acces(utilisateur(Role.ADMIN)))
                .andExpect(status().isOk()));
    }

    @Test
    void unPaiementEnLigneEstDateDeSaConfirmationEtNonDeSonInitiation() throws Exception {
        LocalDate jourInitiation = jourDeLHorloge();
        LocalDate jourConfirmation = jourInitiation.plusDays(1);
        JsonNode initiationAvant = chiffresDuJour(jourInitiation);
        JsonNode confirmationAvant = chiffresDuJour(jourConfirmation);
        try {
            // Commande initiée le jour J (paiement en attente, 10 000 + livraison)…
            VarianteProduit v = variante(10_000, 5);
            String numero = corps(commander(panierAvec(v, 1), null, cle(), requete(telephoneUnique(), "MOBILE_MONEY", 12_000))
                    .andExpect(status().isCreated())).path("numero").asString();
            long paiementId = jdbc.sql("select p.id from paiement p join commande c on c.id = p.commande_id where c.numero = :n "
                    + "order by p.id desc limit 1").param("n", numero).query(Long.class).single();
            assertThat(jdbc.sql("select date_confirmation is null from paiement where id = :i").param("i", paiementId)
                    .query(Boolean.class).single()).as("pas encore confirmé").isTrue();
            // Pas d'argent reçu tant que le paiement n'est pas confirmé
            assertThat(chiffresDuJour(jourInitiation).get("encaissements").get("enLigne").asLong())
                    .isEqualTo(initiationAvant.get("encaissements").get("enLigne").asLong());

            // …payée le lendemain (passage à PAYEE)
            horloge.avancer(java.time.Duration.ofDays(1));
            fournisseur.repondreALaVerification(jdbc.sql("select reference_externe from paiement where id = :i")
                    .param("i", paiementId).query(String.class).single(), Statut.REUSSI);
            confirmation.confirmer(paiementId);

            assertThat(jdbc.sql("select statut from commande where numero = :n").param("n", numero).query(String.class).single())
                    .isEqualTo("PAYEE");
            LocalDate jourEnBase = jdbc.sql("select (date_confirmation at time zone 'UTC')::date from paiement where id = :i")
                    .param("i", paiementId).query(LocalDate.class).single();
            assertThat(jourEnBase).as("date de confirmation en base").isEqualTo(jourConfirmation);
            assertThat(jdbc.sql("select (date_creation at time zone 'UTC')::date from paiement where id = :i")
                    .param("i", paiementId).query(LocalDate.class).single()).as("date d'initiation inchangée").isEqualTo(jourInitiation);

            JsonNode initiationApres = chiffresDuJour(jourInitiation);
            JsonNode confirmationApres = chiffresDuJour(jourConfirmation);
            assertThat(initiationApres.get("encaissements").get("enLigne").asLong())
                    .as("rien le jour de l'initiation").isEqualTo(initiationAvant.get("encaissements").get("enLigne").asLong());
            assertThat(confirmationApres.get("encaissements").get("enLigne").asLong()
                    - confirmationAvant.get("encaissements").get("enLigne").asLong()).as("12 000 le jour de la confirmation").isEqualTo(12_000);
            assertThat(confirmationApres.get("encaissements").get("net").asLong()
                    - confirmationAvant.get("encaissements").get("net").asLong()).isEqualTo(12_000);

            // Même chose sur une période de deux jours : le point de la série est celui du lendemain
            JsonNode serie = corps(lire("/api/admin/tableau-de-bord/chiffres?du=" + jourInitiation + "&au=" + jourConfirmation,
                    acces(utilisateur(Role.ADMIN))).andExpect(status().isOk())).get("serie").get("points");
            assertThat(serie).hasSize(2);
            assertThat(serie.get(1).get("encaisseNet").asLong() - confirmationAvant.get("serie").get("points").get(0).get("encaisseNet").asLong())
                    .isEqualTo(12_000);
        } finally {
            horloge.reinitialiser();
        }
    }

    private static String telephoneUnique() {
        return "75%07d".formatted(COMPTEUR.incrementAndGet() % 10_000_000);
    }

    // ------------------------------------------------------------------------------------------ période et accès

    @Test
    void laPeriodeEstValideeEtLesChiffresSontReservesAAdministration() throws Exception {
        String admin = acces(utilisateur(Role.ADMIN));
        lire("/api/admin/tableau-de-bord/chiffres?du=2025-02-10&au=2025-02-01", admin).andExpect(status().isBadRequest());
        lire("/api/admin/tableau-de-bord/chiffres?du=2020-01-01&au=2025-02-01", admin).andExpect(status().isBadRequest());
        lire("/api/admin/tableau-de-bord/chiffres?du=pas-une-date", admin).andExpect(status().isBadRequest());
        // Sans paramètres : les 30 derniers jours, aujourd'hui compris
        JsonNode defaut = corps(lire("/api/admin/tableau-de-bord/chiffres", admin).andExpect(status().isOk()));
        assertThat(LocalDate.parse(defaut.get("au").asString()).toEpochDay() - LocalDate.parse(defaut.get("du").asString()).toEpochDay()).isEqualTo(29);

        lire("/api/admin/tableau-de-bord/chiffres", acces(utilisateur(Role.SERVICE_CLIENT))).andExpect(status().isForbidden());
        lire("/api/admin/tableau-de-bord/chiffres", acces(utilisateur(Role.GESTIONNAIRE_STOCK))).andExpect(status().isForbidden());
        lire("/api/admin/tableau-de-bord/actions", null).andExpect(status().isUnauthorized());
    }

    // ------------------------------------------------------------------------------------------ aides de données

    private long commande(List<String> numeros, LocalDate jour, String mode, String statut, long total, String motif, String utm,
                          String gclid, String fbclid, String referent) {
        String numero = "CMD-%04d-%06d".formatted(jour.getYear(), 100_000 + COMPTEUR.incrementAndGet() % 800_000);
        numeros.add(numero);
        return jdbc.sql("""
                insert into commande (numero, telephone_client, mode_livraison, sous_total, total, mode_paiement, statut, motif_annulation, utm_source,
                                      gclid, fbclid, referent, date_creation, date_modification)
                values (:numero, '+221770000000', 'RETRAIT_MAGASIN', :total, :total, :mode, :statut, :motif, :utm, :gclid, :fbclid, :referent, :date, :date)
                returning id
                """).param("numero", numero).param("total", total).param("mode", mode).param("statut", statut).param("motif", motif)
                .param("utm", utm).param("gclid", gclid).param("fbclid", fbclid).param("referent", referent)
                .param("date", java.sql.Timestamp.from(jour.atTime(10, 0).toInstant(ZoneOffset.UTC))).query(Long.class).single();
    }

    private void ligne(long commandeId, VarianteProduit variante, int quantite, long totalLigne) {
        jdbc.sql("""
                insert into ligne_commande (commande_id, variante_id, nom_produit, sku, libelle_variante, prix_unitaire, quantite, total_ligne)
                values (:c, :v, 'Produit de test', :sku, 'Standard', :pu, :q, :t)
                """).param("c", commandeId).param("v", variante.getId()).param("sku", variante.getSku())
                .param("pu", totalLigne / quantite).param("q", quantite).param("t", totalLigne).update();
    }

    private void nettoyer(List<String> numeros) {
        for (String numero : numeros) {
            Long id = jdbc.sql("select id from commande where numero = :n").param("n", numero).query(Long.class).optional().orElse(null);
            if (id == null) {
                continue;
            }
            jdbc.sql("delete from remise_client where commande_id = :id").param("id", id).update();
            jdbc.sql("delete from paiement where commande_id = :id").param("id", id).update();
            jdbc.sql("delete from demande_sav where commande_id = :id").param("id", id).update();
            jdbc.sql("delete from ligne_commande where commande_id = :id").param("id", id).update();
            jdbc.sql("delete from commande where id = :id").param("id", id).update();
        }
    }
}
