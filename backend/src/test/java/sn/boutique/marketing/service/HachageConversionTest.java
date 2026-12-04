package sn.boutique.marketing.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Une normalisation différente de celle des régies donne une autre empreinte : aucune correspondance. */
class HachageConversionTest {

    @Test
    void sha256DonneUneEmpreinteHexadecimaleMinuscule() {
        // Valeur de référence de la documentation de Google
        assertThat(HachageConversion.sha256("test@example.com"))
                .isEqualTo("973dfe463ec85785f5f95af5ba3906eedb2d931c24e69824a89ea65dba4e813b");
    }

    @Test
    void uneValeurVideNeDonneJamaisL_empreinteDUneChaineVide() {
        assertThat(HachageConversion.sha256("")).isNull();
        assertThat(HachageConversion.sha256(null)).isNull();
    }

    @Test
    void l_emailEstNormaliseSelonGoogle() {
        assertThat(HachageConversion.emailGoogle("  Awa.Diop@Exemple.SN ")).contains("awa.diop@exemple.sn");
        // Gmail : points avant l'arobase supprimés
        assertThat(HachageConversion.emailGoogle("A.W.A@gmail.com")).contains("awa@gmail.com");
        assertThat(HachageConversion.emailGoogle("a.w.a@googlemail.com")).contains("awa@googlemail.com");
        assertThat(HachageConversion.emailGoogle("pas-un-email")).isEmpty();
        assertThat(HachageConversion.emailGoogle("a@b@c")).isEmpty();
        assertThat(HachageConversion.emailGoogle("@exemple.sn")).isEmpty();
        assertThat(HachageConversion.emailGoogle(null)).isEmpty();
    }

    @Test
    void leTelephoneEstAuFormatE164() {
        assertThat(HachageConversion.telephoneE164("77 123 45 67")).contains("+221771234567");
        assertThat(HachageConversion.telephoneE164("+221 77 123 45 67")).contains("+221771234567");
        assertThat(HachageConversion.telephoneE164("12345")).isEmpty();
    }

    @Test
    void lesNomsSontEnMinusculesSansPonctuation() {
        assertThat(HachageConversion.nomPropre("  Awa ")).contains("awa");
        assertThat(HachageConversion.nomPropre("N'Diaye-Sy")).contains("ndiayesy");
        assertThat(HachageConversion.nomPropre("Élise  Marie")).contains("élise marie");
        assertThat(HachageConversion.nomPropre("...")).isEmpty();
        assertThat(HachageConversion.nomPropre(null)).isEmpty();
    }

    @Test
    void metaNormaliseAutrementQueGoogle() {
        // E-mail : les points de Gmail sont gardés
        assertThat(HachageConversion.emailMeta(" A.W.A@Gmail.com ")).contains("a.w.a@gmail.com");
        // Téléphone : indicatif compris, sans « + »
        assertThat(HachageConversion.telephoneMeta("77 123 45 67")).contains("221771234567");
        // Ville : sans accents, ponctuation ni espaces
        assertThat(HachageConversion.villeMeta("Keur Massar")).contains("keurmassar");
        assertThat(HachageConversion.villeMeta("Thiès")).contains("thies");
        assertThat(HachageConversion.villeMeta("M'Bour")).contains("mbour");
        assertThat(HachageConversion.villeMeta("123")).isEmpty();
    }
}
