package sn.boutique.noyau.email;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Duration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import sn.boutique.TestcontainersConfiguration;
import sn.boutique.noyau.alerte.AlerteAdminService;
import sn.boutique.noyau.alerte.SuiviQuotaEmail;
import sn.boutique.support.HorlogeReglable;

/** Compteur des e-mails et alertes de quota (80 % puis 100 %, une fois chacune). */
@SpringBootTest
@Import({TestcontainersConfiguration.class, HorlogeReglable.Configuration.class})
class SuiviQuotaEmailTest {

    @Autowired
    JdbcClient jdbc;
    @Autowired
    HorlogeReglable horloge;
    @Autowired
    PlatformTransactionManager gestionnaire;

    private final AlerteAdminService alertes = mock(AlerteAdminService.class);

    @BeforeEach
    @AfterEach
    void vider() {
        horloge.reinitialiser();
        jdbc.sql("delete from email_envoye_jour").update();
    }

    private SuiviQuotaEmail suivi(int jour, int mois) {
        return new SuiviQuotaEmail(jdbc, horloge, new ProprietesQuotaEmail(jour, mois, 80, "la boutique informatique"),
                new ProprietesEmail("a@exemple.sn", "Boutique Froid", 3), alertes, gestionnaire);
    }

    private static void envoyer(SuiviQuotaEmail suivi, int nombre) {
        for (int i = 0; i < nombre; i++) {
            suivi.surEmailEnvoye(new EmailEnvoye("essai"));
        }
    }

    @Test
    void uneAlerteA80PourCentPuisUneA100PourCentDuQuotaDuJour() {
        SuiviQuotaEmail suivi = suivi(10, 0);

        envoyer(suivi, 7);
        verify(alertes, never()).signaler(anyString(), anyString());
        assertThat(suivi.etat().seuilAtteint()).isFalse();

        envoyer(suivi, 1);
        verify(alertes).signaler(contains("jour bientôt atteint"), contains("8 e-mails envoyés sur 10"));
        assertThat(suivi.etat().seuilAtteint()).isTrue();

        envoyer(suivi, 4);
        verify(alertes).signaler(contains("jour atteint"), contains("10 e-mails"));
        verify(alertes, times(2)).signaler(anyString(), anyString());
    }

    @Test
    void leQuotaDuMoisCumuleLesJoursEtLeCompteurDuJourRepart() {
        // Premier jour d'un mois, pour que l'avance reste dans le même mois
        horloge.avancer(Duration.ofDays(40));
        while (java.time.LocalDate.ofInstant(horloge.instant(), java.time.ZoneOffset.UTC).getDayOfMonth() != 1) {
            horloge.avancer(Duration.ofDays(1));
        }
        SuiviQuotaEmail suivi = suivi(100, 10);

        envoyer(suivi, 5);
        horloge.avancer(Duration.ofDays(1));
        envoyer(suivi, 3);

        verify(alertes).signaler(contains("mois bientôt atteint"), contains("8 e-mails envoyés sur 10"));
        assertThat(suivi.etat().envoyesJour()).isEqualTo(3);
        assertThat(suivi.etat().envoyesMois()).isEqualTo(8);
    }

    @Test
    void sansQuotaRienNEstSignale() {
        SuiviQuotaEmail suivi = suivi(0, 0);

        envoyer(suivi, 200);

        verify(alertes, never()).signaler(anyString(), anyString());
        assertThat(suivi.etat().seuilAtteint()).isFalse();
    }
}
