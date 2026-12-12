package sn.boutique.commande;

import tools.jackson.databind.JsonNode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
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
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;
import sn.boutique.commande.paiement.ConfirmationPaiementService;
import sn.boutique.compte.modele.Role;
import sn.boutique.noyau.alerte.AlerteAdminService;
import sn.boutique.marketing.service.HachageConversion;
import sn.boutique.marketing.service.conversion.AlerteConversionsService;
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
    @Autowired
    AlerteConversionsService alerte;
    @Autowired
    sn.boutique.commande.service.SuiviCommandeService suivi;
    @MockitoBean
    ClientApiConversionsMeta client;
    @MockitoBean
    AlerteAdminService alertes;

    private final List<String> numeros = new ArrayList<>();

    @BeforeEach
    void configurer() {
        jdbc.sql("delete from journal_conversion").update();
        jdbc.sql("delete from etat_alerte").update();
        jdbc.sql("update commande set consentement_publicitaire = false").update();
        jdbc.sql("update demande_devis set consentement_publicitaire = false").update();
        jdbc.sql("update parametres_site set id_pixel_meta = :p, nom_conversion_hors_ligne = 'Achat à la livraison' where id = 1")
                .param("p", PIXEL).update();
        repondre(true, true);
    }

    @AfterEach
    void nettoyer() {
        jdbc.sql("delete from journal_conversion").update();
        jdbc.sql("delete from etat_alerte").update();
        jdbc.sql("update commande set consentement_publicitaire = false").update();
        jdbc.sql("update demande_devis set consentement_publicitaire = false").update();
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
    void unPackPartCommeUnSeulArticleAvecSonSkuEtLaValeurResteLeTotal() throws Exception {
        var a = variante(10_000, 10);
        var b = variante(5_000, 10);
        var pack = pack(12_000, (e, k) -> {
            k.ajouter(e.getReference(a.getClass(), a.getId()), 1);
            k.ajouter(e.getReference(b.getClass(), b.getId()), 1);
        });
        String jeton = envoyer(post("/api/panier/packs"), null, null,
                "{\"packId\":%d,\"quantite\":2}".formatted(pack.getId()))
                .andReturn().getResponse().getCookie(COOKIE).getValue();
        String numero = corps(commander(jeton, null, cle(),
                requete("77%07d".formatted(COMPTEUR.incrementAndGet() % 10_000_000), "MOBILE_MONEY", 26_000))
                .andExpect(status().isCreated())).path("numero").asString();
        jdbc.sql("update commande set consentement_publicitaire = true, user_agent = 'Mozilla/5.0' where numero = :n")
                .param("n", numero).update();
        payer(numero);
        conversions.inscrireDues();
        conversions.envoyerDues();

        Map<String, Object> achat = (Map<String, Object>) envois().getFirst().get("custom_data");
        assertThat((List<String>) achat.get("content_ids")).containsExactly(pack.getSku());
        assertThat((List<Map<String, Object>>) achat.get("contents")).singleElement()
                .satisfies(c -> assertThat(c).containsEntry("id", pack.getSku()).containsEntry("quantity", 2)
                        .containsEntry("item_price", 12_000L));
        assertThat(achat).containsEntry("value", 26_000L);
        jdbc.sql("update pack set actif = false where id = :i").param("i", pack.getId()).update();
    }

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

    // ------------------------------------------------------------------ devise de secours

    @Test
    @SuppressWarnings("unchecked")
    void deviseDeSecours_lesMontantsPartentConvertisEnEurosAuCentime() throws Exception {
        String numero = commander("A_LA_LIVRAISON");
        livrer(numero);
        jdbc.sql("update parametres_site set devise_meta = 'EUR', devise_google = 'EUR' where id = 1").update();
        conversions.inscrireDues();
        conversions.envoyerDues();

        Map<String, Object> achat = (Map<String, Object>) envois().getFirst().get("custom_data");
        // 12 000 / 655,957 = 18,2939… ; 10 000 / 655,957 = 15,2449…
        assertThat(achat).containsEntry("currency", "EUR").containsEntry("value", new BigDecimal("18.29"));
        assertThat(((List<Map<String, Object>>) achat.get("contents")).getFirst())
                .containsEntry("item_price", new BigDecimal("15.24"));

        LocalDate jour = LocalDate.ofInstant(horloge.instant(), ZoneId.of("Africa/Dakar"));
        assertThat(new String(export.exporter(jour.minusDays(1), jour).octets(), java.nio.charset.StandardCharsets.UTF_8))
                .contains(",18.29,EUR," + numero + ",");
    }

    @Test
    void changerLaDeviseDeMetaRemetEnFileLesVentesRefusees() throws Exception {
        String numero = commander("MOBILE_MONEY");
        payer(numero);
        conversions.inscrireDues();
        repondre(false, false);
        conversions.envoyerDues();
        assertThat(etat(numero)).isEqualTo("ABANDONNEE");

        String admin = acces(utilisateur(Role.ADMIN));
        long version = jdbc.sql("select version from parametres_site where id = 1").query(Long.class).single();
        mockMvc.perform(put("/api/admin/parametres/site/suivi?version=" + version).header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idPixelMeta\":\"" + PIXEL + "\",\"deviseMeta\":\"EUR\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.suivi.deviseMeta").value("EUR"))
                .andExpect(jsonPath("$.suivi.deviseGoogle").value("XOF"))
                .andExpect(jsonPath("$.suivi.delaiAlerteConversionsHeures").value(6));

        assertThat(etat(numero)).isEqualTo("EN_ATTENTE");
        repondre(true, true);
        assertThat(conversions.envoyerDues()).isEqualTo(1);
    }

    // ------------------------------------------------------------------ alerte

    @Test
    void alerteApresLeDelaiAuPlusUneFoisParPeriodeAvecLeNombreEtLePlusAncien() throws Exception {
        String premiere = commander("MOBILE_MONEY");
        payer(premiere);
        conversions.inscrireDues();
        horloge.avancer(Duration.ofMinutes(10));
        String seconde = commander("MOBILE_MONEY");
        payer(seconde);
        conversions.inscrireDues();
        repondre(false, true);
        conversions.envoyerDues();

        horloge.avancer(Duration.ofHours(5));
        alerte.verifier();
        verify(alertes, never()).signaler(anyString(), anyString());
        assertThat(compteurDuTableauDeBord()).isEqualTo(2);

        horloge.avancer(Duration.ofHours(1));
        alerte.verifier();
        alerte.verifier();
        horloge.avancer(Duration.ofHours(5));
        alerte.verifier();
        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(alertes, times(1)).signaler(anyString(), detail.capture());
        assertThat(detail.getValue()).contains("2 envoi(s) en attente", "commande " + premiere).doesNotContain("awa@exemple.sn");

        horloge.avancer(Duration.ofHours(1));
        alerte.verifier();
        verify(alertes, times(2)).signaler(anyString(), anyString());
    }

    @Test
    void uneVenteAbandonneeNestSignaleeQuUneFoisEtUnEnvoiReussiNeDeclencheRien() throws Exception {
        String numero = commander("MOBILE_MONEY");
        payer(numero);
        conversions.inscrireDues();
        repondre(false, false);
        conversions.envoyerDues();
        horloge.avancer(Duration.ofHours(7));
        alerte.verifier();
        horloge.avancer(Duration.ofHours(7));
        alerte.verifier();
        verify(alertes, times(1)).signaler(anyString(), anyString());

        jdbc.sql("update journal_conversion set statut = 'ENVOYEE'").update();
        horloge.avancer(Duration.ofHours(7));
        alerte.verifier();
        verify(alertes, times(1)).signaler(anyString(), anyString());
        assertThat(compteurDuTableauDeBord()).isZero();
    }

    private long compteurDuTableauDeBord() throws Exception {
        for (var action : corps(mockMvc.perform(get("/api/admin/tableau-de-bord/actions")
                .header(HttpHeaders.AUTHORIZATION, acces(utilisateur(Role.ADMIN)))).andExpect(status().isOk())).get("actions")) {
            if (action.get("code").asString().equals("CONVERSIONS_EN_ECHEC")) {
                return action.get("nombre").asLong();
            }
        }
        throw new AssertionError("compteur absent");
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

    // ------------------------------------------------------------------ devis

    private jakarta.servlet.http.Cookie accord(boolean publicite) {
        return new jakarta.servlet.http.Cookie("em_consentement",
                "v1.a1.p%d.%d".formatted(publicite ? 1 : 0, horloge.instant().getEpochSecond()));
    }

    /** Demande de devis publique, avec les identifiants publicitaires que le navigateur envoie. */
    private String demanderUnDevis(boolean publicite, String identifiants) throws Exception {
        long n = COMPTEUR.incrementAndGet();
        String corps = """
                {"typeProjet":"CHAMBRE_FROIDE","zoneId":%d,"ville":"Dakar","quartier":"Médina","nom":"Awa Diop",
                 "telephone":"77%07d","email":"awa@exemple.sn","siteWeb":"",
                 "attribution":{"utmSource":"google",%s,"fbp":"fb.1.1700000000000.222"}}
                """.formatted(zoneId, n % 10_000_000, identifiants);
        return corps(envoyer(post("/api/demandes-devis").cookie(accord(publicite))
                .header(HttpHeaders.USER_AGENT, "Mozilla/5.0 (iPhone)").with(r -> {
                    r.setRemoteAddr("10.77.%d.%d".formatted(n >> 8 & 255, n & 255));
                    return r;
                }), null, null, corps).andExpect(status().isCreated())).path("reference").asString();
    }

    /** Devis fait à partir de la demande, envoyé, accepté (sans réponse au bandeau sur cet appareil) : la commande. */
    private String accepterLeDevisDe(String reference) throws Exception {
        long demande = jdbc.sql("select id from demande_devis where reference = :r").param("r", reference)
                .query(Long.class).single();
        String saisie = """
                {"demandeId":%d,"nom":"Awa Diop","telephone":"771234567","zoneId":%d,"ville":"Dakar","quartier":"Médina",
                 "objet":"Chambre froide","remise":0,"dureeCreneaux":1,
                 "lignes":[{"type":"LIBRE","designation":"Chambre froide posée","prixUnitaire":1200000,"quantite":1}]}
                """.formatted(demande, zoneId);
        String admin = acces(utilisateur(Role.ADMIN));
        long id = corps(envoyer(post("/api/admin/devis"), null, admin, saisie).andExpect(status().isCreated()))
                .path("id").asLong();
        String lien = corps(envoyer(post("/api/admin/devis/{id}/envoi", id), null, admin, null).andExpect(status().isOk()))
                .path("lien").asString();
        String numero = corps(envoyer(post("/api/mon-devis/" + lien.substring(lien.lastIndexOf('/') + 1) + "/acceptation"),
                null, null, "{\"nom\":\"Awa Diop\",\"accepte\":true}").andExpect(status().isOk()))
                .path("commandeNumero").asString();
        numeros.add(numero);
        return numero;
    }

    private void recevoirLAcompte(String numero) throws Exception {
        envoyer(post("/api/admin/commandes/{n}/reglements", numero), null, acces(utilisateur(Role.ADMIN)),
                "{\"nature\":\"ACOMPTE\",\"montant\":600000,\"moyen\":\"ESPECES\"}").andExpect(status().isOk());
    }

    private String[] exporterAujourdhui() {
        LocalDate jour = LocalDate.ofInstant(horloge.instant(), ZoneId.of("Africa/Dakar"));
        return new String(export.exporter(jour.minusDays(1), jour).octets(), java.nio.charset.StandardCharsets.UTF_8)
                .split("\r\n");
    }

    @Test
    @SuppressWarnings("unchecked")
    void laDemandeDeDevisPartUneSeuleFoisAvecLIdentifiantDuPixel() throws Exception {
        String reference = demanderUnDevis(true, "\"gclid\":\"GCL-devis\"");

        assertThat(conversions.inscrireDues()).isEqualTo(1);
        assertThat(conversions.inscrireDues()).as("inscription idempotente").isZero();
        assertThat(conversions.envoyerDues()).isEqualTo(1);
        assertThat(conversions.envoyerDues()).as("jamais deux envois").isZero();

        assertThat(envois()).hasSize(1);
        // Meta ne compte qu'un Lead : même nom et même event_id que le pixel (SuiviService.demanderDevis)
        Map<String, Object> lead = envois().getFirst();
        assertThat(lead).containsEntry("event_name", "Lead").containsEntry("event_id", "devis-" + reference)
                .containsEntry("action_source", "website");
        assertThat((String) lead.get("event_source_url")).endsWith("/demande-de-devis");
        assertThat((Map<String, Object>) lead.get("user_data"))
                .containsEntry("em", List.of(HachageConversion.sha256("awa@exemple.sn")))
                .containsEntry("client_user_agent", "Mozilla/5.0 (iPhone)")
                .containsEntry("fbp", "fb.1.1700000000000.222");
        assertThat((Map<String, Object>) lead.get("custom_data")).containsEntry("content_category", "devis")
                .doesNotContainKey("value");
    }

    @Test
    @SuppressWarnings("unchecked")
    void unPaiementEnPlusieursFoisNeDeclareQuUnSeulAchatSurToutLEcheancier() throws Exception {
        jdbc.sql("update reglage_echeancier set echelonne_actif = true where id = 1").update();
        try {
            String jeton = panierAvec(variante(300_000, 5), 1);
            long total = totalDuPanier(jeton) + 2_000;
            String corps = requete("77%07d".formatted(COMPTEUR.incrementAndGet() % 10_000_000), "ECHELONNE", total)
                    .replace("\"totalAttendu\"", "\"nombreEcheances\":3,\"totalAttendu\"");
            JsonNode creee = corps(commander(jeton, null, cle(), corps).andExpect(status().isCreated()));
            String numero = creee.path("numero").asString();
            String jetonSuivi = creee.path("jetonSuivi").asString();
            jdbc.sql("""
                    update commande set consentement_publicitaire = true, user_agent = 'Mozilla/5.0 (Android)',
                           adresse_ip = '41.82.0.10', fbp = 'fb.1.1700000000000.111', gclid = 'GCL-echeances' where numero = :n
                    """).param("n", numero).update();
            numeros.add(numero);
            assertThat(conversions.inscrireDues()).as("rien avant le premier versement").isZero();

            payer(numero);
            long heurePremierVersement = horloge.instant().getEpochSecond();
            horloge.avancer(Duration.ofHours(3));
            assertThat(conversions.inscrireDues()).isEqualTo(1);
            assertThat(conversions.envoyerDues()).isEqualTo(1);
            assertThat(String.join("\n", exporterAujourdhui())).contains(numero);

            // les versements suivants ne déclarent rien de plus, ni à Meta ni à Google
            for (int i = 0; i < 2; i++) {
                horloge.avancer(Duration.ofDays(15));
                envoyer(post("/api/commandes/suivi/{j}/reprise-paiement", jetonSuivi), null, null, null).andExpect(status().isOk());
                payer(numero);
                assertThat(conversions.inscrireDues()).isZero();
            }
            assertThat(conversions.envoyerDues()).isZero();
            assertThat(envois()).hasSize(1);
            assertThat(envois().getFirst()).containsEntry("event_name", "Purchase").containsEntry("event_id", "achat-" + numero)
                    .containsEntry("event_time", heurePremierVersement);
            assertThat((Map<String, Object>) envois().getFirst().get("custom_data")).containsEntry("value", total);
            assertThat(java.util.Arrays.stream(exporterAujourdhui()).filter(l -> l.contains(numero)).count()).isLessThanOrEqualTo(1);
            assertThat(compter("select count(*) from journal_conversion where id_evenement = ?", "achat-" + numero)).isEqualTo(1);
        } finally {
            jdbc.sql("update reglage_echeancier set echelonne_actif = false where id = 1").update();
        }
    }

    @Test
    void sansConsentementNiLeadNiIdentifiantDeClicNiLigneDExport() throws Exception {
        String reference = demanderUnDevis(false, "\"gclid\":\"GCL-refus\"");

        assertThat(conversions.inscrireDues()).isZero();
        assertThat(jdbc.sql("select origine::text from demande_devis where reference = :r").param("r", reference)
                .query(String.class).single()).doesNotContain("GCL-refus").doesNotContain("fb.1.1700000000000.222");
        String numero = accepterLeDevisDe(reference);
        recevoirLAcompte(numero);
        assertThat(String.join("\n", exporterAujourdhui())).doesNotContain(numero);
    }

    @Test
    void leDevisConfirmePartDansLeFichierGoogleSansPasserParLaPageDeSuivi() throws Exception {
        String numero = accepterLeDevisDe(demanderUnDevis(true, "\"gclid\":\"GCL-devis\""));
        assertThat(String.join("\n", exporterAujourdhui())).as("acompte pas encore reçu").doesNotContain(numero);

        recevoirLAcompte(numero);

        String[] lignes = exporterAujourdhui();
        assertThat(lignes[1]).doesNotContain("GBRAID");
        assertThat(lignes).filteredOn(l -> l.contains(numero)).singleElement().asString()
                .startsWith("GCL-devis,Achat à la livraison,").endsWith(",1200000,XOF," + numero + ",Granted,Granted");
        // le navigateur n'a pas le droit d'émettre l'achat de cette commande : Google la compterait deux fois
        String jeton = sn.boutique.authentification.securite.GenerateurJetons.generer();
        jdbc.sql("update commande set empreinte_jeton_suivi = :e where numero = :n")
                .param("e", sn.boutique.authentification.securite.GenerateurJetons.empreinte(jeton)).param("n", numero).update();
        assertThat(suivi.revendiquerAchat(jeton)).isFalse();
    }

    @Test
    void unClicDepuisUnAppareilAppleAjouteLesColonnesGbraidEtWbraid() throws Exception {
        String numero = accepterLeDevisDe(demanderUnDevis(true, "\"wbraid\":\"WB-1\""));
        recevoirLAcompte(numero);

        String[] lignes = exporterAujourdhui();
        assertThat(lignes[1]).endsWith(",Ad Personalization,GBRAID,WBRAID");
        assertThat(lignes).filteredOn(l -> l.contains(numero)).singleElement().asString()
                .startsWith(",Achat à la livraison,").endsWith(",Granted,Granted,,WB-1");
    }
}
