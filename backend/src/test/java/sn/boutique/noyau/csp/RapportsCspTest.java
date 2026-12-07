package sn.boutique.noyau.csp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import sn.boutique.TestcontainersConfiguration;
import sn.boutique.support.HorlogeReglable;

/** Réception et résumé des rapports de la CSP : rien de personnel n'est gardé, le volume est borné. */
@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, HorlogeReglable.Configuration.class})
class RapportsCspTest {

    @Autowired
    MockMvc mockMvc;
    @Autowired
    RapportsCspService service;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    HorlogeReglable horloge;

    private final String adresse = "10.9.%d.%d".formatted((int) (Math.random() * 250), (int) (Math.random() * 250));

    @BeforeEach
    @AfterEach
    void vider() {
        horloge.reinitialiser();
        jdbc.sql("delete from rapport_csp").update();
    }

    private void envoyer(String type, String corps) throws Exception {
        mockMvc.perform(post("/api/rapports-csp").with(requete -> {
            requete.setRemoteAddr(adresse);
            return requete;
        }).contentType(type).content(corps)).andExpect(status().isNoContent());
    }

    private static String rapport(String bloque, String document) {
        return """
                {"csp-report":{"document-uri":"%s","violated-directive":"script-src-elem","blocked-uri":"%s",
                 "disposition":"report","script-sample":"var motDePasse='secret'","referrer":"https://exemple.sn/?email=a@b.sn"}}"""
                .formatted(document, bloque);
    }

    @Test
    void seulesLaDirectiveLOrigineEtLaFamilleDePageSontGardees() throws Exception {
        envoyer("application/csp-report", rapport("https://pirate.exemple.com/vol.js?jeton=abc123",
                "https://boutique.sn/suivi/JETONSECRET987?nouvelle=1"));
        envoyer("application/csp-report", rapport("https://pirate.exemple.com/autre.js", "https://boutique.sn/suivi/AUTRE"));

        List<RapportsCspService.Resume> resume = service.resumer(14);
        assertThat(resume).singleElement().satisfies(r -> {
            assertThat(r.directive()).isEqualTo("script-src-elem");
            assertThat(r.origine()).isEqualTo("https://pirate.exemple.com");
            assertThat(r.pages()).isEqualTo("suivi");
            assertThat(r.nombre()).isEqualTo(2);
            assertThat(r.blocage()).isFalse();
        });
        String tout = jdbc.sql("select string_agg(r::text, ' ') from rapport_csp r").query(String.class).single();
        assertThat(tout).doesNotContain("JETONSECRET", "abc123", "motDePasse", "email", "vol.js", adresse);
    }

    @Test
    void leFormatDeLaReportingApiEstAccepteEtLesValeursInconnuesSontNeutralisees() throws Exception {
        envoyer("application/reports+json", """
                [{"type":"csp-violation","body":{"effectiveDirective":"img-src","blockedURL":"data","documentURL":"https://boutique.sn/",
                  "disposition":"enforce"}},
                 {"type":"csp-violation","body":{"effectiveDirective":"mon-adresse@exemple.sn","blockedURL":"chrome-extension://abcd/x.js",
                  "documentURL":"https://boutique.sn/awa-diop-77-123-45-67"}},
                 {"type":"deprecation","body":{}}]""");

        assertThat(service.resumer(1)).extracting(r -> r.directive() + " " + r.origine() + " " + r.pages() + " " + r.blocage())
                .containsExactlyInAnyOrder("img-src data accueil true", "autre extension du navigateur autre false");
    }

    @Test
    void unContenuIllisibleOuTropGrosEstIgnoreEtLeVolumeEstLimiteParAdresse() throws Exception {
        envoyer("text/plain", "ceci n'est pas du JSON");
        envoyer("application/csp-report", "{\"csp-report\":{\"blocked-uri\":\"" + "a".repeat(20_000) + "\"}}");
        assertThat(service.resumer(14)).isEmpty();

        for (int i = 0; i < 80; i++) {
            envoyer("application/csp-report", rapport("https://x.exemple.com/a.js", "https://boutique.sn/"));
        }
        // 60 envois par adresse et par 10 minutes, les deux envois refusés ci-dessus compris ou non
        assertThat(service.resumer(14)).singleElement().satisfies(r -> assertThat(r.nombre()).isBetween(58L, 60L));
    }

    @Test
    void leNombreDeCombinaisonsParJourEstBorneEtLesAnciensRapportsSontPurges() {
        for (int i = 0; i < RapportsCspService.COMBINAISONS_PAR_JOUR + 20; i++) {
            service.enregistrer(rapport("https://h" + UUID.randomUUID() + ".exemple.com/a.js", "https://boutique.sn/").getBytes());
        }
        assertThat(service.resumer(1)).hasSize(RapportsCspService.COMBINAISONS_PAR_JOUR);

        horloge.avancer(Duration.ofDays(91));
        service.purger();
        assertThat(jdbc.sql("select count(*) from rapport_csp").query(Long.class).single()).isZero();
    }
}
