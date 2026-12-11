package sn.boutique.pack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;
import sn.boutique.pack.service.VentilationPack;
import sn.boutique.pack.service.VentilationPack.Element;
import sn.boutique.pack.service.VentilationPack.Part;

/** Répartition du prix d'un pack (docs/decisions/0018 §2). */
class VentilationPackTest {

    private static long somme(List<Part> parts) {
        return parts.stream().mapToLong(p -> p.prixUnitaire() * p.quantite()).sum();
    }

    @Test
    void auProrataDesPrixCourantsLArrondiSurLaDerniereLigne() {
        // 100 000 + 50 000 + 30 000 = 180 000 pour 150 000 : 5/6 de chaque prix
        List<Part> parts = VentilationPack.ventiler(150_000,
                List.of(new Element(100_000, 1), new Element(50_000, 1), new Element(30_000, 1)), 1);

        assertThat(parts).containsExactly(new Part(0, 83_333, 1), new Part(1, 41_666, 1), new Part(2, 25_001, 1));
        assertThat(somme(parts)).isEqualTo(150_000);
    }

    @Test
    void siLeResteNeSeDivisePasUneUniteLePorte() {
        List<Part> parts = VentilationPack.ventiler(100, List.of(new Element(10, 1), new Element(10, 3)), 2);

        // 25 + 3 × 25 : tombe juste
        assertThat(parts).containsExactly(new Part(0, 25, 2), new Part(1, 25, 6));
        List<Part> avecReste = VentilationPack.ventiler(101, List.of(new Element(10, 1), new Element(10, 3)), 2);
        assertThat(avecReste).containsExactly(new Part(0, 25, 2), new Part(1, 25, 4), new Part(1, 26, 2));
        assertThat(somme(avecReste)).isEqualTo(202);
    }

    @Test
    void laSommeEstToujoursExactementLePrixDesPacks() {
        Random alea = new Random(20261210);
        for (int essai = 0; essai < 3_000; essai++) {
            List<Element> elements = new ArrayList<>();
            for (int i = 0, n = 1 + alea.nextInt(6); i < n; i++) {
                elements.add(new Element(alea.nextInt(2_000_000), 1 + alea.nextInt(7)));
            }
            long prix = 1 + alea.nextInt(5_000_000);
            int packs = 1 + alea.nextInt(5);

            List<Part> parts = VentilationPack.ventiler(prix, elements, packs);

            assertThat(somme(parts)).as("prix %d, %d pack(s), %s", prix, packs, elements).isEqualTo(prix * packs);
            assertThat(parts).allSatisfy(p -> {
                assertThat(p.prixUnitaire()).isNotNegative();
                assertThat(p.quantite()).isPositive();
            });
            for (int i = 0; i < elements.size(); i++) {
                int rang = i;
                assertThat(parts.stream().filter(p -> p.element() == rang).mapToInt(Part::quantite).sum())
                        .isEqualTo(elements.get(i).quantite() * packs);
            }
        }
    }

    @Test
    void refuseUnPackVideOuGratuit() {
        assertThatThrownBy(() -> VentilationPack.ventiler(1_000, List.of(), 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> VentilationPack.ventiler(0, List.of(new Element(1, 1)), 1))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
