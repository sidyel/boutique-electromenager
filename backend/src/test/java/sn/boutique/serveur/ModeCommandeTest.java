package sn.boutique.serveur;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;

class ModeCommandeTest {

    @Test
    void sansVariableNiArgumentLeBackendDemarreNormalement() {
        assertThat(ModeCommande.demandee(new String[0], Map.of())).isFalse();
        assertThat(ModeCommande.demandee(new String[] {"--server.port=9000"}, Map.of("BOUTIQUE_SERVEUR_COMMANDE", " ")))
                .isFalse();
        assertThat(ModeCommande.demandee(new String[0], Map.of("BOUTIQUE_SERVEUR_COMMANDE", "medias"))).isTrue();
        assertThat(ModeCommande.demandee(new String[] {"--boutique.serveur.commande=medias"}, Map.of())).isTrue();
    }

    @Test
    void uneCommandeNOuvreRienNiNeTouchePasAuSchema() {
        assertThat(ModeCommande.arguments(new String[] {"--x=1"})).contains("--x=1", "--server.address=127.0.0.1",
                "--server.port=0", "--spring.flyway.enabled=false", "--boutique.planification.active=false");
    }
}
