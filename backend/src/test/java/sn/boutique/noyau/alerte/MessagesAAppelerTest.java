package sn.boutique.noyau.alerte;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import sn.boutique.TestcontainersConfiguration;
import sn.boutique.noyau.email.EmailAbandonne;
import sn.boutique.noyau.email.ProprietesEmail;
import sn.boutique.support.HorlogeReglable;

/** Un e-mail important qui n'est pas parti arrive dans la liste « à appeler », avec une alerte qui nomme la boutique. */
@SpringBootTest
@Import({TestcontainersConfiguration.class, HorlogeReglable.Configuration.class})
class MessagesAAppelerTest {

    @Autowired
    JdbcClient jdbc;
    @Autowired
    HorlogeReglable horloge;

    private final AlerteAdminService alertes = mock(AlerteAdminService.class);

    @BeforeEach
    @AfterEach
    void vider() {
        jdbc.sql("delete from message_a_appeler where sujet like 'Essai à appeler%'").update();
    }

    private MessagesAAppeler messages() {
        return new MessagesAAppeler(jdbc, horloge, alertes, new ProprietesEmail("a@exemple.sn", "Boutique Froid", 3));
    }

    @Test
    void lEmailAbandonneEstListeTraiteEtSignaleAvecLeNomDeLaBoutique() {
        MessagesAAppeler messages = messages();
        long avant = messages.ouverts();

        messages.surEmailAbandonne(new EmailAbandonne("commande-recue", "Essai à appeler : commande CMD-9 reçue", "awa@exemple.sn", true));

        assertThat(messages.ouverts()).isEqualTo(avant + 1);
        var ligne = messages.lister(false).stream().filter(l -> l.sujet().startsWith("Essai à appeler")).findFirst().orElseThrow();
        assertThat(ligne.raison()).isEqualTo("QUOTA");
        assertThat(ligne.destinataire()).isEqualTo("awa@exemple.sn");
        verify(alertes).signaler(contains("Boutique Froid"), contains("quota d'e-mails du fournisseur atteint"));

        assertThat(messages.marquerTraite(ligne.id())).isTrue();
        assertThat(messages.marquerTraite(ligne.id())).isFalse();
        assertThat(messages.ouverts()).isEqualTo(avant);
        assertThat(messages.lister(true)).anyMatch(l -> l.id() == ligne.id());
    }
}
