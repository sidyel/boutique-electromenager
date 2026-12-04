package sn.boutique.marketing.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import sn.boutique.marketing.modele.DevisePublicite;

/** Parité fixe 1 € = 655,957 XOF. Les mêmes valeurs sont vérifiées côté navigateur ({@code devise.spec.ts}). */
class DevisePubliciteTest {

    @Test
    void leXofResteEntierEtLEuroEstArrondiAuCentimeLePlusProche() {
        assertThat(DevisePublicite.XOF.convertir(389_000)).isEqualTo(389_000L);
        assertThat(DevisePublicite.EUR.convertir(655_957)).isEqualTo(new BigDecimal("1000.00"));
        assertThat(DevisePublicite.EUR.convertir(389_000)).isEqualTo(new BigDecimal("593.03"));
        assertThat(DevisePublicite.EUR.convertir(12_000)).isEqualTo(new BigDecimal("18.29"));
        assertThat(DevisePublicite.EUR.convertir(1_300_000)).isEqualTo(new BigDecimal("1981.84"));
        assertThat(DevisePublicite.EUR.convertir(0)).isEqualTo(new BigDecimal("0.00"));
    }
}
