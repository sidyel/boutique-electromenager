package sn.boutique.noyau.consentement;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import sn.boutique.noyau.consentement.ConsentementService.Choix;
import sn.boutique.noyau.consentement.ConsentementService.Finalite;
import sn.boutique.support.HorlogeReglable;

/** Le consentement ne vient que du cookie du bandeau : absent, illisible, périmé ou futur = refusé. */
class ConsentementServiceTest {

    private final HorlogeReglable horloge = new HorlogeReglable();
    private final ConsentementService service = new ConsentementService(horloge);

    @AfterEach
    void nettoyer() {
        RequestContextHolder.resetRequestAttributes();
        horloge.reinitialiser();
    }

    private String cookie(boolean audience, boolean publicite, Instant date) {
        return "v1.a%d.p%d.%d".formatted(audience ? 1 : 0, publicite ? 1 : 0, date.getEpochSecond());
    }

    private void requeteAvec(String valeur) {
        MockHttpServletRequest requete = new MockHttpServletRequest();
        if (valeur != null) {
            requete.setCookies(new Cookie(ConsentementService.NOM_COOKIE, valeur));
        }
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(requete));
    }

    @Test
    void horsRequeteToutEstRefuse() {
        assertThat(service.autorise(Finalite.MESURE_PUBLICITAIRE)).isFalse();
        assertThat(service.autorise(Finalite.MESURE_AUDIENCE)).isFalse();
    }

    @Test
    void sansCookieToutEstRefuse() {
        requeteAvec(null);
        assertThat(service.autorise(Finalite.MESURE_PUBLICITAIRE)).isFalse();
    }

    @Test
    void lesDeuxFinalitesSontIndependantes() {
        requeteAvec(cookie(true, false, horloge.instant()));
        assertThat(service.autorise(Finalite.MESURE_AUDIENCE)).isTrue();
        assertThat(service.autorise(Finalite.MESURE_PUBLICITAIRE)).isFalse();

        requeteAvec(cookie(false, true, horloge.instant()));
        assertThat(service.autorise(Finalite.MESURE_AUDIENCE)).isFalse();
        assertThat(service.autorise(Finalite.MESURE_PUBLICITAIRE)).isTrue();
    }

    @Test
    void leChoixExpireApresSixMois() {
        Instant date = horloge.instant();
        requeteAvec(cookie(true, true, date));
        horloge.avancer(ConsentementService.VALIDITE.minusHours(1));
        assertThat(service.autorise(Finalite.MESURE_PUBLICITAIRE)).isTrue();
        horloge.avancer(Duration.ofHours(2));
        assertThat(service.autorise(Finalite.MESURE_PUBLICITAIRE)).isFalse();
    }

    @Test
    void uneDateDansLeFuturLointEstRefusee() {
        requeteAvec(cookie(true, true, horloge.instant().plus(Duration.ofDays(3))));
        assertThat(service.autorise(Finalite.MESURE_PUBLICITAIRE)).isFalse();
    }

    @Test
    void uneValeurIllisibleOuUneAutreVersionEstRefusee() {
        for (String valeur : new String[] {"", "oui", "v2.a1.p1.1", "v1.a1.p1", "v1.a2.p1.100", "v1.a1.p1.x",
                "v1.a1.p1.1234567890123", "<script>"}) {
            assertThat(service.analyser(valeur)).as(valeur).isEqualTo(new Choix(false, false));
        }
    }
}
