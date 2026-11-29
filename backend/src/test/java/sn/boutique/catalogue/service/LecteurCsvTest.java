package sn.boutique.catalogue.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

/** Lecture des CSV de tableur : séparateurs, guillemets, encodages, limites. */
class LecteurCsvTest {

    private static LecteurCsv.Table lire(String texte) {
        return LecteurCsv.lire(texte.getBytes(StandardCharsets.UTF_8), 100);
    }

    @Test
    void detecteLePointVirguleLaVirguleEtLaTabulation() {
        assertThat(lire("a;b;c\n1;2;3\n").entetes()).containsExactly("a", "b", "c");
        assertThat(lire("a,b,c\n1,2,3\n").lignes().get(0).cellules()).containsExactly("1", "2", "3");
        assertThat(lire("a\tb\n1\t2\n").lignes().get(0).cellules()).containsExactly("1", "2");
    }

    @Test
    void lesGuillemetsPeuventContenirSeparateurGuillemetEtRetourALaLigne() {
        LecteurCsv.Table table = lire("a;b\n\"x;y\";\"il dit \"\"oui\"\"\nsuite\"\n3;4\n");
        assertThat(table.lignes().get(0).cellules()).containsExactly("x;y", "il dit \"oui\"\nsuite");
        assertThat(table.lignes().get(1).numero()).isEqualTo(4); // numéro de ligne du fichier, retours inclus
    }

    @Test
    void ignoreLeBomLesLignesVidesEtNormaliseLesEntetes() {
        LecteurCsv.Table table = lire("﻿Prix barré; Produit-Slug \n\n 1 ;x\r\n");
        assertThat(table.entetes()).containsExactly("prix_barre", "produit_slug");
        assertThat(table.lignes()).hasSize(1);
    }

    @Test
    void relitUnFichierWindows1252AvecAvertissement() {
        byte[] octets = "nom;prix\nÉcran;1\n".getBytes(Charset.forName("windows-1252"));
        LecteurCsv.Table table = LecteurCsv.lire(octets, 10);
        assertThat(table.lignes().get(0).cellules().get(0)).isEqualTo("Écran");
        assertThat(table.avertissements()).isNotEmpty();
    }

    @Test
    void refuseUnFichierBinaireUnGuillemetOuvertEtTropDeLignes() {
        assertThatThrownBy(() -> LecteurCsv.lire(new byte[] {'a', 0, 'b'}, 10)).hasMessageContaining("binaire");
        assertThatThrownBy(() -> lire("a;b\n\"ouvert;1\n")).hasMessageContaining("guillemet");
        assertThatThrownBy(() -> LecteurCsv.lire("a\n1\n2\n3\n4\n".getBytes(StandardCharsets.UTF_8), 3))
                .hasMessageContaining("4 lignes").hasMessageContaining("3 au plus");
    }
}
