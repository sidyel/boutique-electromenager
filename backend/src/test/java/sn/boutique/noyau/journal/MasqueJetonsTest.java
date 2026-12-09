package sn.boutique.noyau.journal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MasqueJetonsTest {

    @Test
    void masqueLesJetonsDeSuiviEtDeRendezVousSansToucherAuxNumerosDeLAdministration() {
        assertThat(MasqueJetons.adresse("/api/rendez-vous/42.SECRET")).isEqualTo("/api/rendez-vous/[jeton]");
        assertThat(MasqueJetons.adresse("/api/commandes/suivi/SECRET/rendez-vous"))
                .isEqualTo("/api/commandes/suivi/[jeton]/rendez-vous");
        assertThat(MasqueJetons.adresse("/api/admin/rendez-vous/CMD-2026-000001"))
                .isEqualTo("/api/admin/rendez-vous/CMD-2026-000001");
    }
}
