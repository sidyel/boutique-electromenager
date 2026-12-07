package sn.boutique.serveur;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.mock.env.MockEnvironment;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.administration.utilisateur.PremierSuperAdminService;
import sn.boutique.media.NettoyageOrphelins;
import sn.boutique.noyau.csp.RapportsCspService;
import sn.boutique.noyau.erreur.RegleMetierException;

/** Sortie et code de sortie des commandes : un refus (dont un e-mail non parti) donne 1, sans pile d'erreur. */
class ExecutionCommandeTest {

    @Test
    void unRefusEstAnnonceEtDonneLeCodeUn() {
        PremierSuperAdminService service = mock(PremierSuperAdminService.class);
        when(service.creer(any(), any(), any()))
                .thenThrow(new RegleMetierException("EMAIL_NON_ENVOYE", "aucun compte n'a été créé"));
        var sortie = new ByteArrayOutputStream();
        var commande = new ExecutionCommande(new MockEnvironment().withProperty(ModeCommande.PROPRIETE, "premier-admin"),
                service, mock(NettoyageOrphelins.class), mock(JournalAdministration.class), mock(RapportsCspService.class),
                new PrintStream(sortie, true, StandardCharsets.UTF_8));

        commande.run(new DefaultApplicationArguments());

        assertThat(commande.getExitCode()).isEqualTo(1);
        assertThat(sortie.toString(StandardCharsets.UTF_8)).contains("REFUSÉ", "aucun compte n'a été créé");
    }
}
