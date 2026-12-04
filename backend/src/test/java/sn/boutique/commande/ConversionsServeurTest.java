package sn.boutique.commande;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;
import sn.boutique.commande.paiement.ConfirmationPaiementService;
import sn.boutique.compte.modele.Role;
import sn.boutique.marketing.service.HachageConversion;
import sn.boutique.marketing.service.conversion.ClientApiConversionsMeta;
import sn.boutique.marketing.service.conversion.ConversionMetaService;
import sn.boutique.marketing.service.conversion.ExportConversionsGoogleService;
import sn.boutique.commande.paiement.FournisseurPaiement.Statut;

/** Purchase envoyé par le serveur à Meta et fichier d'import Google Ads (phase 7c). */
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = {"boutique.meta-capi.jeton-acces=jeton-de-test", "boutique.meta-capi.delai-initial=P1D"})
class ConversionsServeurTest extends CommandeTestBase {

    private static final AtomicLong COMPTEUR = new AtomicLong(System.nanoTime() % 1_000_000 + 7_000_000);
    private static final String PIXEL = "1234567890123456";

    @Autowired
    ConversionMetaService conversions;
    @Autowired
    ExportConversionsGoogleService export;
    @Autowired
    ConfirmationPaiementService confirmation;
    @MockitoBean
    ClientApiConversionsMeta client;

    private final List<String> numeros = new ArrayList<>();

    @BeforeEach
    void configurer() {
        jdbc.sql("delete from journal_conversion").update();
        jdbc.sql("update commande set consentement_publicitaire = false").update();
        jdbc.sql("update parametres_site set id_pixel_meta = :p, nom_conversion_hors_ligne = 'Achat à la livraison' where id = 1")
                .param("p", PIXEL).update();
        repondre(true, true);
    }

    @AfterEach
    void nettoyer() {
        jdbc.sql("delete from journal_conversion").update();
        jdbc.sql("update commande set consentement_publicitaire = false").update();
        jdbc.sql("update parametres_site set nom_conversion_hors_ligne = null where id = 1").update();
    }

    private void repondre(boolean succes, boolean reessayable) {
        when(client.envoyer(anyString(), any()))
                .thenReturn(new ClientApiConversionsMeta.Resultat(succes, reessayable, succes ? "HTTP 200" : "HTTP 500"));
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> envois() {
        return mockingDetails(client).getInvocations().stream()
                .map(i -> (Map<String, Object>) i.getArgument(1, Map.class)).toList();
    }

    private ResultActions action(String numero, String action, String acces, String corps) throws Exception {
        return envoyer(post("/api/admin/commandes/{numero}/{action}", numero, action), null, acces, corps);
    }

    private String commander(String mode) throws Exception {
        var variante = variante(10_000, 10);
        String numero = corps(commander(panierAvec(variante, 1), null, cle(),
                requete("77%07d".formatted(COMPTEUR.incrementAndGet() % 10_000_000), mode, 12_000))
                .andExpect(status().isCreated())).path("numero").asString();
        jdbc.sql("""
                update commande set consentement_publicitaire = true, user_agent = 'Mozilla/5.0 (Android)',
                       adresse_ip = '41.82.0.10', fbp = 'fb.1.1700000000000.111', fbc = 'fb.1.1700000000000.AbC',
                       gclid = 'GCL-abc_123' where numero = :n""").param("n", numero).update();
        numeros.add(numero);
        return numero;
    }

    private void payer(String numero) throws Exception {
        long paiement = jdbc.sql("select p.id from paiement p join commande c on c.id = p.commande_id "
                + "where c.numero = :n order by p.id desc limit 1").param("n", numero).query(Long.class).single();
        fournisseur.repondreALaVerification(jdbc.sql("select reference_externe from paiement where id = :i")
                .param("i", paiement).query(String.class).single(), Statut.REUSSI);
        confirmation.confirmer(paiement);
    }

    private void livrer(String numero) throws Exception {
        String admin = acces(utilisateur(Role.ADMIN));
        action(numero, "confirmer", admin, null).andExpect(status().isOk());
        horloge.avancer(Duration.ofDays(2));
        action(numero, "livrer", acces(utilisateur(Role.ADMIN)), "{\"montantRecu\":12000,\"moyen\":\"ESPECES\"}")
                .andExpect(status().isOk());
    }

    private String etat(String numero) {
        return jdbc.sql("select statut from journal_conversion where id_evenement = :i")
                .param("i", "achat-" + numero).query(String.class).single();
    }

    // ------------------------------------------------------------------ Meta

    @Test
    @SuppressWarnings("unchecked")
    void paiementEnLigne_unSeulPurchaseALaConfirmationAvecLeMemeIdentifiantQueLeNavigateur(CapturedOutput journaux)
            throws Exception {
        String numero = commander("MOBILE_MONEY");
        assertThat(conversions.inscrireDues()).as("pas encore payée").isZero();
        payer(numero);
        long heurePaiement = horloge.instant().getEpochSecond();
        horloge.avancer(Duration.ofHours(3));

        assertThat(conversions.inscrireDues()).isEqualTo(1);
        assertThat(conversions.inscrireDues()).as("inscription idempotente").isZero();
        assertThat(conversions.envoyerDues()).isEqualTo(1);
        assertThat(conversions.envoyerDues()).as("jamais deux envois").isZero();

        assertThat(envois()).hasSize(1);
        Map<String, Object> evenement = envois().getFirst();
        assertThat(evenement).containsEntry("event_name", "Purchase").containsEntry("event_id", "achat-" + numero)
                .containsEntry("event_time", heurePaiement).containsEntry("action_source", "website");
        assertThat((String) evenement.get("event_source_url")).endsWith("/commande").doesNotContain("suivi");
        Map<String, Object> donnees = (Map<String, Object>) evenement.get("user_data");
        assertThat(donnees).containsEntry("em", List.of(HachageConversion.sha256("awa@exemple.sn")))
                .containsEntry("fn", List.of(HachageConversion.sha256("awa")))
                .containsEntry("ln", List.of(HachageConversion.sha256("diop")))
                .containsEntry("ct", List.of(HachageConversion.sha256("dakar")))
                .containsEntry("country", List.of(HachageConversion.sha256("sn")))
                .containsEntry("client_ip_address", "41.82.0.10")
                .containsEntry("client_user_agent", "Mozilla/5.0 (Android)")
                .containsEntry("fbp", "fb.1.1700000000000.111").containsEntry("fbc", "fb.1.1700000000000.AbC");
        String telephone = jdbc.sql("select telephone_client from commande where numero = :n").param("n", numero)
                .query(String.class).single();
        assertThat(donnees).containsEntry("ph", List.of(HachageConversion.sha256(telephone.substring(1))));
        Map<String, Object> achat = (Map<String, Object>) evenement.get("custom_data");
        assertThat(achat).containsEntry("currency", "XOF").containsEntry("value", 12_000L).containsEntry("order_id", numero);
        assertThat((List<String>) achat.get("content_ids")).hasSize(1);
        assertThat(etat(numero)).isEqualTo("ENVOYEE");
        assertThat(journaux.getAll()).doesNotContain("awa@exemple.sn", telephone, telephone.substring(1), "jeton-de-test");
    }

    @Test
    void paiementALaLivraison_purchaseSeulementALivreeAvecLHeureDeLaLivraison() throws Exception {
        String numero = commander("A_LA_LIVRAISON");
        assertThat(conversions.inscrireDues()).isZero();
        livrer(numero);
        long heureLivraison = horloge.instant().getEpochSecond();
        horloge.avancer(Duration.ofHours(1));

        assertThat(conversions.inscrireDues()).isEqualTo(1);
        assertThat(conversions.envoyerDues()).isEqualTo(1);
        assertThat(envois().getFirst()).containsEntry("event_time", heureLivraison)
                .containsEntry("event_id", "achat-" + numero);
    }

    @Test
    void sansConsentementPublicitaireOuSansPixelRienNEstInscritNiEnvoye() throws Exception {
        String numero = commander("MOBILE_MONEY");
        payer(numero);
        jdbc.sql("update commande set consentement_publicitaire = false where numero = :n").param("n", numero).update();
        assertThat(conversions.inscrireDues()).isZero();

        jdbc.sql("update commande set consentement_publicitaire = true where numero = :n").param("n", numero).update();
        jdbc.sql("update parametres_site set id_pixel_meta = null where id = 1").update();
        conversions.traiter();
        assertThat(jdbc.sql("select count(*) from journal_conversion").query(Long.class).single()).isZero();
        assertThat(envois()).isEmpty();
    }

    @Test
    void lesEchecsSontReessayesADelaiCroissantEtLeRefusDefinitifAbandonne() throws Exception {
        String numero = commander("MOBILE_MONEY");
        payer(numero);
        conversions.inscrireDues();
        repondre(false, true);

        conversions.envoyerDues();
        assertThat(etat(numero)).isEqualTo("ECHOUEE");
        conversions.envoyerDues();
        assertThat(envois()).as("pas avant l'échéance").hasSize(1);
        horloge.avancer(Duration.ofMinutes(1));
        conversions.envoyerDues();
        assertThat(envois()).hasSize(2);
        horloge.avancer(Duration.ofMinutes(4));
        conversions.envoyerDues();
        assertThat(envois()).as("le deuxième délai est de 5 minutes").hasSize(2);
        horloge.avancer(Duration.ofMinutes(1));
        repondre(false, false);
        conversions.envoyerDues();
        assertThat(etat(numero)).isEqualTo("ABANDONNEE");
        assertThat(jdbc.sql("select nombre_tentatives from journal_conversion").query(Integer.class).single()).isEqualTo(3);
    }

    @Test
    void unEvenementDePlusDeSeptJoursEstAbandonneSansEtreEnvoye() throws Exception {
        String numero = commander("MOBILE_MONEY");
        payer(numero);
        conversions.inscrireDues();
        horloge.avancer(Duration.ofDays(7));

        conversions.envoyerDues();

        assertThat(etat(numero)).isEqualTo("ABANDONNEE");
        assertThat(envois()).isEmpty();
    }

    // ------------------------------------------------------------------ Google Ads

    @Test
    void lExportGoogleAdsNeContientQueLesVentesALaLivraisonLivreesAvecGclidEtConsentement() throws Exception {
        String livree = commander("A_LA_LIVRAISON");
        livrer(livree);
        String enLigne = commander("MOBILE_MONEY");
        payer(enLigne);
        String sansConsentement = commander("A_LA_LIVRAISON");
        livrer(sansConsentement);
        jdbc.sql("update commande set consentement_publicitaire = false where numero = :n").param("n", sansConsentement).update();
        String formule = commander("A_LA_LIVRAISON");
        livrer(formule);
        jdbc.sql("update commande set gclid = '=HYPERLINK(1)' where numero = :n").param("n", formule).update();
        LocalDate jour = LocalDate.ofInstant(horloge.instant(), ZoneId.of("Africa/Dakar"));

        var fichier = export.exporter(jour.minusDays(10), jour);
        String[] lignes = new String(fichier.octets(), java.nio.charset.StandardCharsets.UTF_8).split("\r\n");

        assertThat(lignes[0]).isEqualTo("Parameters:TimeZone=Africa/Dakar");
        assertThat(lignes[1]).isEqualTo("Google Click ID,Conversion Name,Conversion Time,Conversion Value,"
                + "Conversion Currency,Order ID,Ad User Data,Ad Personalization");
        assertThat(lignes).hasSize(3);
        assertThat(lignes[2]).matches("GCL-abc_123,Achat à la livraison,\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2},12000,XOF,"
                + livree + ",Granted,Granted");
        assertThat(fichier.lignes()).isEqualTo(1);
    }

    @Test
    void lExportExigeLeNomDeLaConversionLeRoleAdministrationEtLaReauthentification() throws Exception {
        String admin = acces(utilisateur(Role.ADMIN));
        jdbc.sql("update parametres_site set nom_conversion_hors_ligne = 'Achat à la livraison' where id = 1").update();
        mockMvc.perform(get("/api/admin/conversions/export-google-ads.csv?du=2026-01-01&au=2026-01-31"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/admin/conversions/export-google-ads.csv?du=2026-01-01&au=2026-01-31")
                        .header(HttpHeaders.AUTHORIZATION, acces(utilisateur(Role.SERVICE_CLIENT))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/conversions/export-google-ads.csv?du=2026-01-01&au=2026-01-31")
                        .header(HttpHeaders.AUTHORIZATION, accesSansReauthentification(utilisateur(Role.ADMIN))))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("REAUTHENTIFICATION_REQUISE"));
        mockMvc.perform(get("/api/admin/conversions/export-google-ads.csv?du=2026-01-01&au=2026-01-31")
                        .header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isOk());

        jdbc.sql("update parametres_site set nom_conversion_hors_ligne = null where id = 1").update();
        LocalDate jour = LocalDate.of(2026, 1, 1);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> export.exporter(jour, jour))
                .hasMessageContaining("nom de la conversion");
    }
}
