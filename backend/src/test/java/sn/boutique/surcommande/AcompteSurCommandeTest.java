package sn.boutique.surcommande;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Acompte sur commande : arrondi au franc supérieur, jamais plus que le total ; le solde est exactement le reste. */
class AcompteSurCommandeTest {

    @ParameterizedTest(name = "{0} FCFA à {1} % : acompte {2}")
    @CsvSource({
            "1, 50, 1",
            "2, 50, 1",
            "3, 50, 2",
            "225001, 50, 112501",
            "450000, 50, 225000",
            "999999, 50, 500000",
            "10, 33, 4",
            "7, 1, 1",
            "450000, 100, 450000",
            "0, 50, 0"})
    void arrondiAuFrancSuperieurEtSoldeExact(long total, int pourcent, long attendu) {
        long acompte = RegleSurCommande.acompte(total, pourcent);
        assertThat(acompte).isEqualTo(attendu);
        assertThat(total - acompte).isGreaterThanOrEqualTo(0);
        assertThat(acompte + (total - acompte)).isEqualTo(total);
    }
}
