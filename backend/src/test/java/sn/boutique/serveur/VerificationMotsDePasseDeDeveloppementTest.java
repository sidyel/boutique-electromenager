package sn.boutique.serveur;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import sn.boutique.noyau.config.ProprietesBoutique;

/** Production : aucun mot de passe d'exemple du dépôt ne doit servir. Les valeurs sont lues dans les fichiers du dépôt. */
class VerificationMotsDePasseDeDeveloppementTest {

    private static final Pattern MOT_DE_PASSE =
            Pattern.compile("^[ \\t]*([A-Z_]*(?:PASSWORD|MOT_DE_PASSE)[A-Z_]*)[ \\t]*[=:][ \\t]*([^\\s#]+)", Pattern.MULTILINE);

    /** Mots de passe réellement écrits (ni vides, ni gabarits « <...> » ou « ${...} ») dans un fichier du dépôt. */
    private static List<String> valeursDe(String chemin) throws IOException {
        List<String> valeurs = new ArrayList<>();
        Matcher m = MOT_DE_PASSE.matcher(Files.readString(Path.of(chemin)));
        while (m.find()) {
            String valeur = m.group(2).replaceAll("^[\"']|[\"']$", "");
            if (!valeur.startsWith("<") && !valeur.startsWith("${")) {
                valeurs.add(valeur);
            }
        }
        return valeurs;
    }

    private static String exemple() throws IOException {
        return valeursDe("../.env.exemple").get(0);
    }

    private static void demarrer(String url, boolean indexation, String propriete, String valeur, String... profils) {
        MockEnvironment environnement = new MockEnvironment();
        environnement.setActiveProfiles(profils);
        if (propriete != null) {
            environnement.setProperty(propriete, valeur);
        }
        new VerificationMotsDePasseDeDeveloppement(environnement, new ProprietesBoutique(url, List.of(url), indexation));
    }

    @Test
    void lesEmpreintesCouvrentChaqueMotDePasseDuDepot() throws IOException {
        List<String> valeurs = new ArrayList<>(valeursDe("../.env.exemple"));
        valeurs.addAll(valeursDe("src/main/resources/application-dev.yml"));
        assertThat(valeurs).isNotEmpty();
        for (String valeur : valeurs) {
            assertThat(VerificationMotsDePasseDeDeveloppement.estValeurDExemple(valeur))
                    .as("un mot de passe d'exemple du dépôt n'est pas dans EMPREINTES_EXEMPLES").isTrue();
        }
    }

    @Test
    void laProductionRefuseChaqueMotDePasseDExemple() throws IOException {
        String valeur = exemple();
        for (var cas : List.of("spring.datasource.password:POSTGRES_PASSWORD", "spring.data.redis.password:REDIS_MOT_DE_PASSE",
                "boutique.cache.redis.mot-de-passe:REDIS_CACHE_MOT_DE_PASSE",
                "boutique.demo.admin-mot-de-passe:DEMO_ADMIN_MOT_DE_PASSE",
                "boutique.demo.technicien-mot-de-passe:DEMO_TECHNICIEN_MOT_DE_PASSE",
                "boutique.demo.client-mot-de-passe:DEMO_CLIENT_MOT_DE_PASSE")) {
            String[] p = cas.split(":");
            assertThatThrownBy(() -> demarrer("https://boutique.sn", false, p[0], valeur, "prod"))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining(p[1])
                    .hasMessageNotContaining(valeur);
        }
    }

    @Test
    void laPreproductionPubliqueEtLIndexationSontCouvertes() throws IOException {
        String valeur = exemple();
        assertThatThrownBy(() -> demarrer("https://preprod.boutique.sn", false, "spring.datasource.password", valeur, "prod", "demo"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> demarrer("https://boutique.sn", true, "spring.data.redis.password", valeur, "dev"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void laPileLocaleEtLeDeveloppementGardentLesValeursDExemple() throws IOException {
        String valeur = exemple();
        assertThatCode(() -> demarrer("http://localhost:8088", false, "spring.datasource.password", valeur, "prod", "demo"))
                .doesNotThrowAnyException();
        assertThatCode(() -> demarrer("http://localhost:4210", false, "spring.datasource.password", valeur, "prod"))
                .doesNotThrowAnyException();
        assertThatCode(() -> demarrer("https://boutique.sn", false, "spring.datasource.password", valeur, "dev"))
                .doesNotThrowAnyException();
    }

    @Test
    void unMotDePasseTireAuHasardPasse() {
        assertThatCode(() -> demarrer("https://boutique.sn", true, "spring.datasource.password", "x7Qm2-b9d41f0a6c3e85d27a1f94", "prod"))
                .doesNotThrowAnyException();
        assertThatCode(() -> demarrer("https://boutique.sn", true, null, null, "prod")).doesNotThrowAnyException();
    }
}
