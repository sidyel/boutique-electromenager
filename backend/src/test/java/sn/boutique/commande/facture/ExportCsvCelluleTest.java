package sn.boutique.commande.facture;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Une cellule de l'export comptable ne doit jamais être lue comme une formule par un tableur (injection CSV). */
class ExportCsvCelluleTest {

    @Test
    void unTexteDeFormuleEstNeutraliseParUneApostrophe() {
        assertThat(PiecesComptablesService.cellule("=1+1")).isEqualTo("\"'=1+1\"");
        assertThat(PiecesComptablesService.cellule("+221771234567")).isEqualTo("\"'+221771234567\"");
        assertThat(PiecesComptablesService.cellule("-2+3")).isEqualTo("\"'-2+3\"");
        assertThat(PiecesComptablesService.cellule("@SOMME(A1)")).isEqualTo("\"'@SOMME(A1)\"");
    }

    @Test
    void lesGuillemetsSontDoublesEtLeVideDonneUneCelluleVide() {
        assertThat(PiecesComptablesService.cellule("Awa \"Doudou\" Diop")).isEqualTo("\"Awa \"\"Doudou\"\" Diop\"");
        assertThat(PiecesComptablesService.cellule(null)).isEmpty();
        assertThat(PiecesComptablesService.cellule("Moussa Ndiaye")).isEqualTo("\"Moussa Ndiaye\"");
    }
}
