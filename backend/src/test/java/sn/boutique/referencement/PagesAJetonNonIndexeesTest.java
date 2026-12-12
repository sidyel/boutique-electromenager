package sn.boutique.referencement;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/**
 * Une page dont l'adresse porte un jeton (suivi, versements, devis, rendez-vous, retour de paiement) ne doit jamais être
 * indexée : chaque composant déclare {@code indexable: false}. nginx ajoute {@code X-Robots-Tag: noindex} et
 * {@code Referrer-Policy: no-referrer} (contrôlés par infra/scripts/verifier_entetes_nginx.sh), et le sitemap n'en liste aucune.
 */
class PagesAJetonNonIndexeesTest {

    private static final Path FRONTEND = Path.of("..", "frontend", "src", "app");
    private static final Pattern COMPOSANT = Pattern.compile("import[(]'[.]/([^']+)'[)]");

    @Test
    void toute_page_a_jeton_est_declaree_noindex() throws IOException {
        String routes = Files.readString(FRONTEND.resolve("app.routes.ts"));
        List<String> fichiers = new ArrayList<>();
        // une route à la fois : de « path: » au « path: » suivant
        for (String bloc : routes.split("path:")) {
            if (!bloc.strip().startsWith("'") || !bloc.substring(0, bloc.indexOf(',')).contains(":jeton'")) {
                continue;
            }
            Matcher m = COMPOSANT.matcher(bloc);
            assertThat(m.find()).as("route à jeton sans composant : " + bloc.strip()).isTrue();
            fichiers.add(m.group(1));
        }
        assertThat(fichiers).as("pages à jeton trouvées dans app.routes.ts").hasSizeGreaterThanOrEqualTo(5);
        List<String> indexables = new ArrayList<>();
        for (String fichier : fichiers) {
            String source = Files.readString(FRONTEND.resolve(fichier + ".ts"));
            if (!source.contains("indexable: false")) {
                indexables.add(fichier);
            }
        }
        assertThat(indexables).as("pages à jeton sans « indexable: false »").isEmpty();
    }

    @Test
    void le_sitemap_ne_cite_aucune_page_privee() throws IOException {
        String source = Files.readString(Path.of("src", "main", "java", "sn", "boutique", "referencement", "service", "SitemapService.java"));
        for (String interdit : new String[] {"/suivi", "/mes-versements", "/mon-devis", "/rendez-vous", "/admin", "/technicien", "/compte"}) {
            assertThat(source).as("le sitemap ne doit pas citer " + interdit).doesNotContain("new Url(\"" + interdit);
        }
    }
}
