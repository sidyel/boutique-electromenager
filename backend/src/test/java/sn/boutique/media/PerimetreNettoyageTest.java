package sn.boutique.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.cloudinary.Cloudinary;
import com.sun.net.httpserver.HttpServer;
import jakarta.validation.Validation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.unit.DataSize;
import sn.boutique.media.StockageMedia.TypeRessource;

/**
 * Le compte Cloudinary est partagé avec la boutique informatique : le nettoyage ne liste et ne supprime que sous le
 * dossier de cette boutique. Le vrai {@link StockageCloudinary} est branché sur un faux serveur local, qui répond avec
 * des fichiers d'ailleurs (comme si le préfixe était ignoré) et note chaque appel.
 */
class PerimetreNettoyageTest {

    private static final List<String> AILLEURS = List.of("boutique/produits/x", "dev/boutique/produits/x",
            "preprod/boutique/x", "electromenager-bis/x", "x");

    private record Appel(String methode, String chemin, String parametres) {
    }

    private final List<Appel> appels = new CopyOnWriteArrayList<>();
    private HttpServer serveur;

    @BeforeEach
    void demarrer() throws IOException {
        serveur = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serveur.start();
    }

    @AfterEach
    void arreter() {
        serveur.stop(0);
    }

    private void repondre(String racine) {
        serveur.createContext("/", echange -> {
            String corps = new String(echange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String requete = echange.getRequestURI().getRawQuery();
            appels.add(new Appel(echange.getRequestMethod(), echange.getRequestURI().getPath(),
                    URLDecoder.decode((requete == null ? "" : requete + "&") + corps, StandardCharsets.UTF_8)));
            String reponse;
            if (echange.getRequestMethod().equals("GET")) {
                StringBuilder ressources = new StringBuilder("{\"public_id\":\"" + racine + "/orphelin\",\"bytes\":1}");
                AILLEURS.forEach(id -> ressources.append(",{\"public_id\":\"").append(id).append("\",\"bytes\":1}"));
                reponse = "{\"resources\":[" + ressources + "]}";
            } else {
                reponse = "{\"result\":\"ok\"}";
            }
            byte[] octets = reponse.getBytes(StandardCharsets.UTF_8);
            echange.getResponseHeaders().add("Content-Type", "application/json");
            echange.sendResponseHeaders(200, octets.length);
            echange.getResponseBody().write(octets);
            echange.close();
        });
    }

    private ProprietesMedias proprietes(String racine) {
        ProprietesMedias base = VerificationFichiersTest.proprietes(DataSize.ofMegabytes(5));
        return new ProprietesMedias("cloudinary://cle:secret@essai", racine, base.delai(), base.images(), base.svg(),
                base.videos(), base.suppression(), base.youtube());
    }

    private StockageCloudinary stockage(ProprietesMedias proprietes) {
        StockageCloudinary stockage = new StockageCloudinary(proprietes);
        Cloudinary client = StockageCloudinary.creerClient(proprietes.cloudinaryUrl());
        client.config.uploadPrefix = "http://127.0.0.1:" + serveur.getAddress().getPort();
        ReflectionTestUtils.setField(stockage, "client", client);
        return stockage;
    }

    @ParameterizedTest
    @ValueSource(strings = {"electromenager", "dev/electromenager", "preprod/electromenager"})
    void leNettoyageNeListeEtNeSupprimeQueSousSonDossier(String racine) {
        repondre(racine);
        ProprietesMedias proprietes = proprietes(racine);
        StockageCloudinary stockage = stockage(proprietes);
        // Une base recopiée d'ailleurs : des orphelins connus qui désignent d'autres dossiers, délai écoulé
        MediaOrphelinDepot orphelins = mock(MediaOrphelinDepot.class);
        Instant maintenant = Instant.parse("2027-01-01T00:00:00Z");
        List<MediaOrphelin> connus = new java.util.ArrayList<>();
        for (String id : AILLEURS) {
            connus.add(ancien(id, maintenant));
        }
        connus.add(ancien(racine + "/orphelin", maintenant));
        when(orphelins.findAll()).thenReturn(connus);
        ReferencesMedias references = mock(ReferencesMedias.class);
        when(references.citant(any())).thenReturn(List.of(racine + "/cite"));
        NettoyageOrphelins nettoyage = new NettoyageOrphelins(stockage, proprietes, orphelins,
                mock(SignatureEnvoiVideoDepot.class), references, Clock.fixed(maintenant, ZoneOffset.UTC), Duration.ofDays(7));

        NettoyageOrphelins.Rapport rapport = nettoyage.executer(true);

        List<Appel> listes = appels.stream().filter(a -> a.methode().equals("GET")).toList();
        assertThat(listes).hasSize(TypeRessource.values().length).allSatisfy(a -> {
            assertThat(a.parametres()).contains("prefix=" + racine + "/");
            assertThat(a.chemin()).endsWith("/upload");
        });
        List<Appel> suppressions = appels.stream().filter(a -> a.chemin().endsWith("/destroy")).toList();
        assertThat(suppressions).isNotEmpty()
                .allSatisfy(a -> assertThat(a.parametres())
                        .containsPattern("name=\"public_id\"\\s+" + racine + "/orphelin\\s"));
        assertThat(appels).hasSize(listes.size() + suppressions.size());
        assertThat(rapport.horsDossier()).isEqualTo(AILLEURS.size());
    }

    private static MediaOrphelin ancien(String id, Instant maintenant) {
        MediaOrphelin orphelin = new MediaOrphelin(id, TypeRessource.IMAGE, "essai");
        ReflectionTestUtils.setField(orphelin, "dateCreation", maintenant.minus(Duration.ofDays(30)));
        return orphelin;
    }

    @Test
    void uneSuppressionDirecteHorsDuDossierNAppellePasLeStockage() {
        repondre("electromenager");
        ProprietesMedias proprietes = proprietes("electromenager");
        NettoyageStockage nettoyage = new NettoyageStockage(stockage(proprietes), proprietes, mock(RegistreOrphelins.class));

        AILLEURS.forEach(id -> assertThat(nettoyage.supprimer(id, TypeRessource.IMAGE, "essai")).isFalse());

        assertThat(appels).isEmpty();
    }

    /** Une configuration qui élargirait le périmètre empêche l'application de démarrer. */
    @Test
    void seulsLesDossiersDeCetteBoutiqueSontAcceptes() {
        try (var fabrique = Validation.buildDefaultValidatorFactory()) {
            for (String racine : List.of("electromenager", "dev/electromenager", "preprod/electromenager")) {
                assertThat(fabrique.getValidator().validateProperty(proprietes(racine), "dossierRacine")).as(racine).isEmpty();
            }
            for (String racine : List.of("boutique", "dev/boutique", "preprod/boutique", "dev", "preprod",
                    "electromenager-bis", "dev/electromenager/photos")) {
                assertThat(fabrique.getValidator().validateProperty(proprietes(racine), "dossierRacine")).as(racine).isNotEmpty();
            }
        }
    }
}
