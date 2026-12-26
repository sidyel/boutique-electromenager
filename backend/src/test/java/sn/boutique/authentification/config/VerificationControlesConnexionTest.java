package sn.boutique.authentification.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;
import sn.boutique.noyau.config.ProprietesBoutique;

/** Refus de démarrer quand les contrôles de connexion sont coupés ailleurs que sur un poste local (ADR 0009 § 9). */
class VerificationControlesConnexionTest {

    private static ProprietesBoutique boutique(String url, boolean indexation) {
        return new ProprietesBoutique(url, List.of("http://localhost:8088"), indexation);
    }

    private static MockEnvironment profils(String... profils) {
        MockEnvironment environnement = new MockEnvironment();
        environnement.setActiveProfiles(profils);
        return environnement;
    }

    private static void demarrer(boolean actifs, ProprietesBoutique boutique, MockEnvironment environnement) {
        new VerificationControlesConnexion(new ControlesConnexion(actifs), boutique, environnement);
    }

    @Test
    void controlesActifs_aucuneConditionNEmpecheLeDemarrage() {
        assertThatCode(() -> demarrer(true, boutique("https://www.exemple.sn", true), profils("prod")))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://localhost:8088", "http://127.0.0.1:8088", "http://[::1]:8088", "http://LOCALHOST:4210/",
            "https://localhost"})
    void controlesCoupes_demarrageAccepteSurUnPosteLocalAvecProdEtDemo(String url) {
        assertThatCode(() -> demarrer(false, boutique(url, false), profils("prod", "demo"))).doesNotThrowAnyException();
        assertThatCode(() -> demarrer(false, boutique(url, false), profils())).doesNotThrowAnyException();
    }

    @Test
    void controlesCoupes_refusSiIndexationAutorisee() {
        assertThatThrownBy(() -> demarrer(false, boutique("http://localhost:8088", true), profils("prod", "demo")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("indexation");
    }

    @Test
    void controlesCoupes_refusSiProfilProdSansDemo() {
        assertThatThrownBy(() -> demarrer(false, boutique("http://localhost:8088", false), profils("prod")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("prod sans demo");
    }

    /** La préproduction tourne avec prod,demo sans indexation : seule l'URL du site l'empêche de démarrer ainsi. */
    @ParameterizedTest
    @ValueSource(strings = {"https://preprod.exemple.sn", "http://localhost.exemple.com", "http://exemple.com/localhost",
            "http://127.0.0.1.exemple.com", "http://192.168.1.10:8088", "http://0.0.0.0:8088", "http://10.0.0.1",
            "ftp://localhost", "localhost:8088", "pas une adresse", "http://[::1"})
    void controlesCoupes_refusSiLHoteNEstPasExactementLocal(String url) {
        assertThatThrownBy(() -> demarrer(false, boutique(url, false), profils("prod", "demo")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("URL du site");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void uneAdresseAbsenteNEstPasLocale(String url) {
        assertThat(VerificationControlesConnexion.hoteLocal(url)).isFalse();
    }
}
