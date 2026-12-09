package sn.boutique.catalogue.validation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TexteAlternatifValidateurTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "IMG_1234.jpg", "IMG_1234", "img-20240101-143022", "DSC0001", "DSCN0042.JPG", "DSCF1234",
            "PXL_20240101_143022123", "PXL_20240101_143022123.MP.jpg", "MVIMG_20230405_101010", "P1000123",
            "GOPR0001", "photo.png", "frostline face.JPG", "Haier Frostline 15.webp", "image001", "photo_12",
            "Screenshot_20240101-101010", "Screenshot 2024-01-01 at 10.00.00", "Capture d'écran 2025-01-01 à 10.22.33",
            "Capture d’écran 2025-01-01 à 10.22.33", "WhatsApp Image 2024-05-01 at 10.00.00",
            "20240101_143022", "1234 5678", "3f2b9c1e-8a7d-4c6b-9e5f-1a2b3c4d5e6f", "a3f9c2e17b4d8e60",
            "produit_final_v2", "haier_kgn_a15",
            "abcd", "    ", ""})
    void refuseLesNomsDeFichierEtLesTextesTropCourts(String texte) {
        assertThat(TexteAlternatifValidateur.estValide(texte)).as(texte).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Haier Frostline 15 vu de face", "Photo 15 pouces du Frostline", "Évier 27 pouces, vue arrière",
            "Mixeur AZERTY rétroéclairé", "Sharp 250 G9 – 8 L / 256 L", "Image du port Inox 3.2",
            "Capture d'écran de Haier sur le Frostline", "  Fer sans fil Tefal M185  ", "Split 1 CV"})
    void accepteLesDescriptions(String texte) {
        assertThat(TexteAlternatifValidateur.estValide(texte)).as(texte).isTrue();
    }

    @Test
    void lesLimitesDeLongueurPortentSurLeTexteSansEspacesDeBord() {
        assertThat(TexteAlternatifValidateur.estValide("Évier" + " ".repeat(10))).isTrue();
        assertThat(TexteAlternatifValidateur.estValide("Évier de la " + "x".repeat(138))).as("150").isTrue();
        assertThat(TexteAlternatifValidateur.estValide("Évier de la " + "x".repeat(139))).as("151").isFalse();
        assertThat(TexteAlternatifValidateur.estValide(null)).isFalse();
    }

    @Test
    void laSuggestionAssocieProduitEtVarianteSansDepasser150Caracteres() {
        assertThat(TexteAlternatifValidateur.suggestion("Haier Frostline 15", "16 L / 512 L"))
                .isEqualTo("Haier Frostline 15 – 16 L / 512 L");
        assertThat(TexteAlternatifValidateur.suggestion(" Haier Frostline 15 ", null)).isEqualTo("Haier Frostline 15");
        assertThat(TexteAlternatifValidateur.suggestion("Haier Frostline 15", " ")).isEqualTo("Haier Frostline 15");

        String longue = TexteAlternatifValidateur.suggestion("Climatiseur split ".repeat(6), "Variante ".repeat(6));
        assertThat(longue).hasSizeLessThanOrEqualTo(150).doesNotEndWith(" ");
        assertThat(TexteAlternatifValidateur.estValide(longue)).isTrue();
    }
}
