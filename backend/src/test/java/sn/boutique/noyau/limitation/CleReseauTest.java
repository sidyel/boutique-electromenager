package sn.boutique.noyau.limitation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class CleReseauTest {

    @Test
    void deuxAdressesDUnMemePrefixe64OntLaMemeCle() {
        assertThat(CleReseau.de("2001:db8:1:2::1"))
                .isEqualTo(CleReseau.de("2001:db8:1:2:ffff:ffff:ffff:fffe"))
                .isEqualTo(CleReseau.de("2001:0DB8:0001:0002:0000:0000:0000:0009"))
                .isNotEqualTo(CleReseau.de("2001:db8:1:3::1"));
        assertThat(CleReseau.de("fe80::1%eth0")).isEqualTo(CleReseau.de("fe80::2"));
        // Tient dans la colonne adresse_ip (45 caractères)
        assertThat(CleReseau.de("2001:db8:1:2::1").length()).isLessThanOrEqualTo(45);
    }

    @Test
    void uneAdresseIpv4ResteElleMemeSousSesDeuxEcritures() {
        assertThat(CleReseau.de("41.82.1.7")).isEqualTo("41.82.1.7");
        assertThat(CleReseau.de("::ffff:41.82.1.7")).isEqualTo("41.82.1.7");
    }

    @Test
    void uneValeurIllisibleOuAbsenteEstRendueTelleQuelle() {
        assertThat(CleReseau.de(null)).isNull();
        assertThat(CleReseau.de("inconnue")).isEqualTo("inconnue");
        assertThat(CleReseau.de("pas:une:adresse")).isEqualTo("pas:une:adresse");
    }
}
