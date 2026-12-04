package sn.boutique.marketing.service.conversion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.response.MockRestResponseCreators;
import org.springframework.web.client.RestClient;

/** Contrat de l'envoi à l'API Conversions de Meta : adresse, champs, classement des erreurs, résumé sans donnée. */
class ClientApiConversionsMetaTest {

    private static final String ADRESSE = "https://graph.facebook.com/v27.0/1234567890123456/events";

    private MockRestServiceServer serveur;

    private ClientApiConversionsMeta client(String codeTest) {
        RestClient.Builder constructeur = RestClient.builder();
        serveur = MockRestServiceServer.bindTo(constructeur).build();
        return new ClientApiConversionsMeta(new ProprietesMetaCapi("JETON-SECRET", codeTest, "v27.0",
                "https://graph.facebook.com", Duration.ofSeconds(1), Duration.ofSeconds(1)), constructeur);
    }

    private ClientApiConversionsMeta.Resultat envoyer(ClientApiConversionsMeta client, HttpStatus statut, String corps) {
        serveur.expect(requestTo(ADRESSE))
                .andRespond(withStatus(statut).contentType(MediaType.APPLICATION_JSON).body(corps));
        return client.envoyer("1234567890123456", Map.of("event_name", "Purchase"));
    }

    @Test
    void leJetonVoyageDansLeCorpsJamaisDansLAdresseEtLeCodeTestSeulementSIlEstDefini() {
        ClientApiConversionsMeta sans = client("");
        serveur.expect(requestTo(ADRESSE)).andExpect(method(HttpMethod.POST))
                .andExpect(content().string(org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.containsString("JETON-SECRET"),
                        org.hamcrest.Matchers.containsString("[{\"event_name\":\"Purchase\"}]"),
                        org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("test_event_code")))))
                .andRespond(MockRestResponseCreators.withSuccess("{\"events_received\":1,\"fbtrace_id\":\"abc\"}",
                        MediaType.APPLICATION_JSON));
        var resultat = sans.envoyer("1234567890123456", Map.of("event_name", "Purchase"));
        assertThat(resultat.succes()).isTrue();
        assertThat(resultat.resume()).isEqualTo("HTTP 200 · events_received=1 · fbtrace_id=abc");
        serveur.verify();

        ClientApiConversionsMeta avec = client("TEST123");
        serveur.expect(requestTo(ADRESSE))
                .andExpect(content().string(org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.containsString("test_event_code"),
                        org.hamcrest.Matchers.containsString("TEST123"))))
                .andRespond(MockRestResponseCreators.withSuccess("{}", MediaType.APPLICATION_JSON));
        avec.envoyer("1234567890123456", Map.of("event_name", "Purchase"));
        serveur.verify();
    }

    @Test
    void lesErreursTemporairesEtDAccesSontReessayeesLesRefusDefinitifsNon() {
        for (var cas : new Object[][]{
                {HttpStatus.INTERNAL_SERVER_ERROR, "<html>panne</html>", true},
                {HttpStatus.TOO_MANY_REQUESTS, "{}", true},
                {HttpStatus.BAD_REQUEST, "{\"error\":{\"code\":2}}", true},
                {HttpStatus.BAD_REQUEST, "{\"error\":{\"code\":190,\"error_subcode\":460}}", true},
                {HttpStatus.BAD_REQUEST, "{\"error\":{\"code\":100,\"message\":\"Invalid parameter\"}}", false},
        }) {
            var resultat = envoyer(client(""), (HttpStatus) cas[0], (String) cas[1]);
            assertThat(resultat.succes()).isFalse();
            assertThat(resultat.reessayable()).as("%s %s", cas[0], cas[1]).isEqualTo(cas[2]);
        }
    }

    @Test
    void unePanneReseauEstReessayeeSansReprendreLeMessageDeLException() {
        ClientApiConversionsMeta client = client("");
        serveur.expect(requestTo(ADRESSE)).andRespond(requete -> {
            throw new IOException("awa@exemple.sn JETON-SECRET");
        });
        var resultat = client.envoyer("1234567890123456", Map.of("event_name", "Purchase"));
        assertThat(resultat.reessayable()).isTrue();
        assertThat(resultat.resume()).doesNotContain("awa", "JETON");
    }

    @Test
    void leResumeNeContientNiEmailNiNumeroNiEmpreinteNiJeton() {
        var resultat = envoyer(client(""), HttpStatus.BAD_REQUEST, """
                {"error":{"code":100,"message":"bad awa@exemple.sn 221771234567 \
                973dfe463ec85785f5f95af5ba3906eedb2d931c24e69824a89ea65dba4e813b JETON-SECRET"}}""");
        assertThat(resultat.resume()).contains("code=100")
                .doesNotContain("awa@", "221771234567", "973dfe", "JETON-SECRET");
    }
}
