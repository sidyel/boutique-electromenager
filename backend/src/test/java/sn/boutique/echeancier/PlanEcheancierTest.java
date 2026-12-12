package sn.boutique.echeancier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;
import sn.boutique.echeancier.PlanEcheancier.Versement;
import sn.boutique.noyau.erreur.RegleMetierException;

/** Calcul d'un échéancier : la somme des versements est toujours exactement le total. */
class PlanEcheancierTest {

    private static final LocalDate JOUR = LocalDate.of(2026, 12, 14);

    private static long somme(List<Versement> versements) {
        return versements.stream().mapToLong(Versement::montant).sum();
    }

    @Test
    void lAcompteEtLeSoldeFontExactementLeTotal() {
        for (long total : List.of(2L, 99L, 100L, 333_333L, 1_000_001L, 7_654_321L)) {
            for (int pourcent : List.of(1, 30, 33, 50, 99)) {
                List<Versement> plan = PlanEcheancier.acompteSolde(total, pourcent, JOUR);
                assertThat(somme(plan)).as("total %d à %d %%", total, pourcent).isEqualTo(total);
                assertThat(plan).allSatisfy(v -> assertThat(v.montant()).isPositive());
            }
        }
        List<Versement> plan = PlanEcheancier.acompteSolde(1_000_000, 30, JOUR);
        assertThat(plan.get(0).montant()).isEqualTo(300_000);
        assertThat(plan.get(0).date()).isEqualTo(JOUR);
        assertThat(plan.get(1).date()).as("le solde est dû à la livraison").isNull();
    }

    @Test
    void lArrondiDuPaiementEchelonneEstSurLeDernierVersement() {
        List<Versement> plan = PlanEcheancier.echelonne(100_000, 3, 15, JOUR);
        assertThat(plan).extracting(Versement::montant).containsExactly(33_333L, 33_333L, 33_334L);
        assertThat(plan).extracting(Versement::date)
                .containsExactly(JOUR, JOUR.plusDays(15), JOUR.plusDays(30));
        assertThat(plan).extracting(Versement::rang).containsExactly(1, 2, 3);
    }

    @Test
    void laSommeEstExacteQuelsQueSoientLeTotalEtLeNombre() {
        for (long total = 4; total < 3_000; total += 7) {
            for (int n = 2; n <= 4; n++) {
                List<Versement> plan = PlanEcheancier.echelonne(total, n, 15, JOUR);
                assertThat(somme(plan)).as("total %d en %d", total, n).isEqualTo(total);
                assertThat(plan.getLast().montant()).isGreaterThanOrEqualTo(plan.getFirst().montant());
            }
        }
        long grand = 9_876_543_211L;
        assertThat(somme(PlanEcheancier.echelonne(grand, 4, 10, JOUR))).isEqualTo(grand);
    }

    @Test
    void unMontantTropPetitEstRefuse() {
        assertThatThrownBy(() -> PlanEcheancier.echelonne(3, 4, 15, JOUR)).isInstanceOf(RegleMetierException.class);
        assertThatThrownBy(() -> PlanEcheancier.echelonne(100, 1, 15, JOUR)).isInstanceOf(RegleMetierException.class);
        assertThatThrownBy(() -> PlanEcheancier.acompteSolde(1, 30, JOUR)).isInstanceOf(RegleMetierException.class);
        assertThatThrownBy(() -> PlanEcheancier.acompteSolde(1000, 100, JOUR)).isInstanceOf(RegleMetierException.class);
    }
}
