package sn.boutique.commande;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.ResultActions;
import sn.boutique.compte.modele.Role;
import sn.boutique.support.ClientMailpit;
import sn.boutique.support.FauxNotificationClient;
import tools.jackson.databind.JsonNode;

/**
 * Évier de confirmation des commandes à la livraison (6b) : historique du numéro de téléphone, motifs d'annulation,
 * liens d'appel et WhatsApp, file d'attente actualisée par ETag, informations au client, e-mail à l'équipe.
 */
class ConfirmationCommandesTest extends CommandeTestBase {

    private static final AtomicLong COMPTEUR = new AtomicLong(System.nanoTime() % 1_000_000 + 7_000_000);

    @Value("${test.mailpit.url}")
    String urlMailpit;

    private static String telephone() {
        return "77%07d".formatted(COMPTEUR.incrementAndGet() % 10_000_000);
    }

    private String commande(String tel) throws Exception {
        String panier = panierAvec(variante(10_000, 10), 1);
        return corps(commander(panier, null, cle(), requete(tel, "A_LA_LIVRAISON", 12_000))
                .andExpect(status().isCreated())).path("numero").asString();
    }

    private ResultActions action(String numero, String action, String acces, String corps) throws Exception {
        return envoyer(post("/api/admin/commandes/{numero}/{action}", numero, action), null, acces, corps);
    }

    private ResultActions lire(String chemin, String acces) throws Exception {
        return mockMvc.perform(get(chemin).header(HttpHeaders.AUTHORIZATION, acces));
    }

    private FauxNotificationClient.Envoi attendreEnvoiContenant(String telephone, String texte) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            var trouve = notifications.envois().stream()
                    .filter(e -> e.telephone().equals(telephone) && e.message().contains(texte)).findFirst();
            if (trouve.isPresent()) {
                return trouve.get();
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Aucun message à " + telephone + " ne contient « " + texte + " »");
    }

    // ------------------------------------------------------------------ historique du numéro

    @Test
    void laFicheMontreLHistoriqueDuNumeroPourRepererLesFaussesCommandes() throws Exception {
        String tel = telephone();
        String agent = acces(utilisateur(Role.SERVICE_CLIENT));
        String livree = commande(tel);
        jdbc.sql("update commande set statut = 'LIVREE', expire_le = null where numero = :n").param("n", livree).update();
        String fausse = commande(tel);
        action(fausse, "annuler", agent, "{\"motif\":\"FAUX_NUMERO\"}").andExpect(status().isOk());
        String injoignable = commande(tel);
        action(injoignable, "annuler", agent, "{\"motif\":\"CLIENT_INJOIGNABLE\"}").andExpect(status().isOk());
        String courante = commande(tel);

        lire("/api/admin/commandes/" + courante, agent).andExpect(status().isOk())
                .andExpect(jsonPath("$.numero").value(courante))
                .andExpect(jsonPath("$.client.autres").value(3))
                .andExpect(jsonPath("$.client.livrees").value(1))
                .andExpect(jsonPath("$.client.annulees").value(2))
                .andExpect(jsonPath("$.client.injoignables").value(1))
                .andExpect(jsonPath("$.client.faussesAdresses").value(1))
                .andExpect(jsonPath("$.client.recentes.length()").value(3))
                .andExpect(jsonPath("$.lignes.length()").value(1))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, org.hamcrest.Matchers.containsString("no-store")));
    }

    @Test
    void uneCommandeInconnueRenvoie404() throws Exception {
        lire("/api/admin/commandes/CMD-2026-999999", acces(utilisateur(Role.SERVICE_CLIENT))).andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------------ liens d'appel et WhatsApp

    @Test
    void lesLiensDAppelEtWhatsappPortentLeMessageDesParametres() throws Exception {
        String tel = telephone();
        String numero = commande(tel);
        String admin = acces(utilisateur(Role.ADMIN));
        envoyer(put(urlMessages(admin)), null, admin, """
                {"messageWhatsappConfirmation":"Bonjour, ici [nom du site] : confirmez-vous la commande n° [numero] ?",
                 "emailsNouvellesCommandes":[]}""").andExpect(status().isOk());

        JsonNode contact = corps(lire("/api/admin/commandes/" + numero, acces(utilisateur(Role.SERVICE_CLIENT)))
                .andExpect(status().isOk())).path("contact");
        assertThat(contact.path("lienAppel").asString()).isEqualTo("tel:+221" + tel);
        assertThat(contact.path("lienWhatsapp").asString()).startsWith("https://wa.me/221" + tel + "?text=")
                .contains("Bonjour%2C%20ici%20").contains(numero);
        assertThat(contact.path("messageWhatsapp").asString()).contains(numero).doesNotContain("[numero]").doesNotContain("[nom du site]");
    }

    /** URL d'enregistrement du message avec la version actuellement lue (verrou optimiste). */
    private String urlMessages(String admin) {
        try {
            long version = corps(lire("/api/admin/parametres/commandes", admin).andExpect(status().isOk())).path("version").asLong();
            return "/api/admin/parametres/commandes?version=" + version;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void lesReglagesDuServiceClientSontReservesALAdministrationEtValides() throws Exception {
        String corps = "{\"messageWhatsappConfirmation\":\"Bonjour\",\"emailsNouvellesCommandes\":[\"equipe@exemple.sn\"]}";
        envoyer(put("/api/admin/parametres/commandes?version=0"), null, acces(utilisateur(Role.SERVICE_CLIENT)), corps)
                .andExpect(status().isForbidden());
        String admin = acces(utilisateur(Role.ADMIN));
        envoyer(put(urlMessages(admin)), null, admin, corps).andExpect(status().isOk())
                .andExpect(jsonPath("$.emailsNouvellesCommandes[0]").value("equipe@exemple.sn"));
        envoyer(put(urlMessages(admin)), null, admin,
                "{\"messageWhatsappConfirmation\":\"Bonjour\",\"emailsNouvellesCommandes\":[\"pas-une-adresse\"]}")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("EMAIL_INVALIDE"));
        envoyer(put(urlMessages(admin)), null, admin, "{\"messageWhatsappConfirmation\":\"\"}")
                .andExpect(status().isBadRequest());
        lire("/api/admin/parametres/commandes", admin).andExpect(status().isOk())
                .andExpect(jsonPath("$.messageWhatsappConfirmation").value("Bonjour"));
    }

    // ------------------------------------------------------------------ motifs d'annulation

    @Test
    void lAnnulationEnregistreLeMotifPourLesStatistiquesEtPrevientLeClient() throws Exception {
        String tel = telephone();
        String numero = commande(tel);
        String agent = acces(utilisateur(Role.SERVICE_CLIENT));

        action(numero, "annuler", agent, "{\"motif\":\"AUTRE\",\"precision\":\"Adresse hors zone\"}").andExpect(status().isOk());

        assertThat(jdbc.sql("select motif_annulation || '|' || precision_annulation from commande where numero = :n")
                .param("n", numero).query(String.class).single()).isEqualTo("AUTRE|Adresse hors zone");
        assertThat(attendreEnvoiContenant("+221" + tel, "annulée").message())
                .contains(numero, "Autre : Adresse hors zone");
        lire("/api/admin/commandes/statistiques-annulation", agent).andExpect(status().isOk())
                .andExpect(jsonPath("$.AUTRE").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.DELAI_DEPASSE").exists());
    }

    @Test
    void leClientQuiAAnnuleLuiMemeNEstPasRePrevenu() throws Exception {
        String tel = telephone();
        String numero = commande(tel);
        attendreEnvoiContenant("+221" + tel, "reçue");
        action(numero, "annuler", acces(utilisateur(Role.SERVICE_CLIENT)), "{\"motif\":\"CLIENT_A_ANNULE\"}")
                .andExpect(status().isOk());
        Thread.sleep(600);
        assertThat(notifications.envois().stream().filter(e -> e.telephone().equals("+221" + tel))
                .noneMatch(e -> e.message().contains("annulée"))).isTrue();
    }

    @Test
    void lExpirationPorteLeMotifDelaiDepasse() throws Exception {
        String numero = commande(telephone());
        jdbc.sql("update commande set expire_le = now() - interval '1 hour' where numero = :n").param("n", numero).update();
        expiration.expirer();
        assertThat(jdbc.sql("select motif_annulation from commande where numero = :n").param("n", numero)
                .query(String.class).single()).isEqualTo("DELAI_DEPASSE");
    }

    @org.springframework.beans.factory.annotation.Autowired
    sn.boutique.commande.service.ExpirationCommandes expiration;

    // ------------------------------------------------------------------ confirmation, expédition, file d'attente

    @Test
    void laConfirmationEtLExpeditionPrelventLeClientEtLaSuivanteSAffiche() throws Exception {
        String tel = telephone();
        String premiere = commande(tel);
        String seconde = commande(telephone());
        String agent = acces(utilisateur(Role.SERVICE_CLIENT));

        action(premiere, "confirmer", agent, null).andExpect(status().isOk());
        assertThat(attendreEnvoiContenant("+221" + tel, "confirmée").message()).contains(premiere);

        // La suivante à confirmer exclut celle qu'on vient de traiter
        lire("/api/admin/commandes/a-confirmer/suivante?apres=" + premiere, agent).andExpect(status().isOk())
                .andExpect(jsonPath("$.statut").value("EN_ATTENTE_CONFIRMATION"));

        action(seconde, "expedier", agent, null).andExpect(status().isConflict());
        action(premiere, "preparer", agent, null).andExpect(status().isOk()).andExpect(jsonPath("$.statut").value("EN_PREPARATION"));
        action(premiere, "expedier", agent, null).andExpect(status().isOk()).andExpect(jsonPath("$.statut").value("EXPEDIEE"));
        assertThat(attendreEnvoiContenant("+221" + tel, "expédiée").message()).contains(premiere, "livreur");
        action(premiere, "preparer", agent, null).andExpect(status().isConflict());
    }

    @Test
    void laFileEstActualiseeParEtagSansRetransfertTantQueRienNeChange() throws Exception {
        String agent = acces(utilisateur(Role.SERVICE_CLIENT));
        commande(telephone());
        String etag = lire("/api/admin/commandes", agent).andExpect(status().isOk()).andReturn().getResponse()
                .getHeader(HttpHeaders.ETAG);
        assertThat(etag).isNotBlank();

        mockMvc.perform(get("/api/admin/commandes").header(HttpHeaders.AUTHORIZATION, agent)
                .header(HttpHeaders.IF_NONE_MATCH, etag)).andExpect(status().isNotModified());

        String nouvelle = commande(telephone());
        mockMvc.perform(get("/api/admin/commandes").header(HttpHeaders.AUTHORIZATION, agent)
                .header(HttpHeaders.IF_NONE_MATCH, etag)).andExpect(status().isOk());
        // Une commande qui quitte la file change aussi la signature
        String etag2 = lire("/api/admin/commandes", agent).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        action(nouvelle, "confirmer", agent, null).andExpect(status().isOk());
        mockMvc.perform(get("/api/admin/commandes").header(HttpHeaders.AUTHORIZATION, agent)
                .header(HttpHeaders.IF_NONE_MATCH, etag2)).andExpect(status().isOk());
    }

    // ------------------------------------------------------------------ équipe et remboursements

    @Test
    void chaqueNouvelleCommandePrevientLEquipeAvecLesCommandesAConfirmerEnTete() throws Exception {
        String destinataire = "equipe-" + COMPTEUR.incrementAndGet() + "@exemple.sn";
        String admin = acces(utilisateur(Role.ADMIN));
        envoyer(put(urlMessages(admin)), null, admin,
                "{\"messageWhatsappConfirmation\":\"Bonjour\",\"emailsNouvellesCommandes\":[\"%s\"]}".formatted(destinataire))
                .andExpect(status().isOk());
        String numero = commande(telephone());

        var recu = new ClientMailpit(urlMailpit).attendre(destinataire, 1).getFirst();
        assertThat(recu.sujet()).startsWith("[À confirmer] " + numero);
        assertThat(recu.html()).contains("/admin/commandes/" + numero);
    }

    @Test
    void marquerUnPaiementRembourseExigeLaReauthentificationEtNeSeFaitQuUneFois() throws Exception {
        String numero = commande(telephone());
        long paiement = jdbc.sql("""
                insert into paiement (commande_id, fournisseur, reference_externe, montant, statut, date_creation, date_modification)
                select id, 'PAYDUNYA', 'REF-' || :n, 12000, 'A_REMBOURSER', now(), now() from commande where numero = :n
                returning id""").param("n", numero).query(Long.class).single();
        var comptable = utilisateur(Role.ADMIN);

        envoyer(post("/api/admin/paiements/{id}/marquer-rembourse", paiement), null, accesSansReauthentification(comptable), null)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("REAUTHENTIFICATION_REQUISE"));
        envoyer(post("/api/admin/paiements/{id}/marquer-rembourse", paiement), null, acces(comptable), null)
                .andExpect(status().isOk()).andExpect(jsonPath("$.statut").value("REMBOURSE"));
        envoyer(post("/api/admin/paiements/{id}/marquer-rembourse", paiement), null, acces(comptable), null)
                .andExpect(status().isConflict());
        assertThat(compter("select count(*) from journal_administration where action = 'PAIEMENT_REMBOURSE' "
                + "and entite_id = ?", String.valueOf(paiement))).isEqualTo(1);
    }
}
