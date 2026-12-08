package sn.boutique.noyau.limitation;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * Les clés Redis de limitation contiennent des adresses IP : chacune expire à la fin de sa fenêtre (script atomique du
 * {@link LimiteurDebit}). Leur durée de vie maximale est donc la plus longue fenêtre configurée : une heure.
 * Allonger une fenêtre se décide ici, et se répercute sur la page de confidentialité.
 */
class DureeCompteursTest {

    private static final Duration MAXIMUM = Duration.ofHours(1);
    private static final Pattern FENETRE = Pattern.compile("fenetre:\s*([0-9]+[a-z]+)");

    @Test
    void aucuneFenetreDeLimitationNeDepasseUneHeure() throws IOException {
        List<Duration> fenetres = new ArrayList<>();
        for (Resource fichier : new PathMatchingResourcePatternResolver().getResources("classpath*:application*.yml")) {
            Matcher m = FENETRE.matcher(fichier.getContentAsString(StandardCharsets.UTF_8));
            while (m.find()) {
                fenetres.add(DurationStyle.detectAndParse(m.group(1)));
            }
        }
        assertThat(fenetres).as("les règles de limitation sont bien lues").hasSizeGreaterThanOrEqualTo(15)
                .allSatisfy(f -> assertThat(f).isPositive().isLessThanOrEqualTo(MAXIMUM));
    }
}
