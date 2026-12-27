package sn.boutique.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;

import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import sn.boutique.catalogue.modele.Categorie;
import sn.boutique.catalogue.modele.Marque;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.catalogue.modele.TypeMedia;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.media.ImagesDeTest;
import sn.boutique.media.MediaOrphelin;
import sn.boutique.media.MediaOrphelinDepot;
import sn.boutique.support.FauxStockageMedia;

/**
 * Médias des produits dans le back-office : envoi (faux stockage, jamais Cloudinary), ordre, image
 * principale, textes alternatifs, suppression après validation, fichiers orphelins, limite, rôles.
 */
class AdminMediaTest extends CatalogueTestBase {

    private static final java.util.Map<String, byte[]> PHOTOS = new java.util.concurrent.ConcurrentHashMap<>();

    @Autowired
    FauxStockageMedia stockage;
    @Autowired
    MediaOrphelinDepot orphelinDepot;
    @Autowired
    JdbcClient jdbc;

    private static final String PAR_REFERENCE = "/api/admin/produits/par-reference";

    private Categorie categorie;
    private Marque marque;

    @BeforeEach
    void preparer() {
        stockage.reinitialiser();
        categorie = categorie("Splits muraux médias", null, 0, true);
        marque = marque("Haier");
    }

    // --- Images de démonstration (servies par le site, sans idPublic) -----------------------------------

    @Test
    void lesImagesDeDemoSOrdonnentDeviennentPrincipalesEtSeSuppriment_sansAppelAuStockage() throws Exception {
        Produit produit = produitDemo(3);
        List<Long> ids = idsMedias(produit);
        // Le moindre appel au stockage échouerait
        stockage.provoquerEchecs(1_000);

        envoyer(put(medias(produit) + "/ordre").contentType(MediaType.APPLICATION_JSON)
                .content("{\"ids\": [%d, %d, %d]}".formatted(ids.get(2), ids.get(0), ids.get(1))), "ADMIN")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.medias[0].id").value(ids.get(2)))
                .andExpect(jsonPath("$.medias[0].stocke").value(false));

        envoyer(put(medias(produit) + "/" + ids.get(1) + "/principal"), "ADMIN")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.medias[?(@.principal == true)].id").value(ids.get(1).intValue()));

        envoyer(delete(medias(produit) + "/" + ids.get(1)), "ADMIN")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.medias.length()").value(2))
                .andExpect(jsonPath("$.medias[0].id").value(ids.get(2)))
                .andExpect(jsonPath("$.medias[0].principal").value(true))
                .andExpect(jsonPath("$.medias[0].position").value(0))
                .andExpect(jsonPath("$.medias[1].position").value(1));

        assertThat(stockage.suppressions()).noneMatch(id -> id == null || id.contains(produit.getSlug()));
        assertThat(orphelinDepot.findAll()).noneMatch(orphelin -> orphelin.getOrigine().contains(produit.getSlug()));
        // La fiche publique suit (cache invalidé)
        JsonNode fiche = corps(lire("/api/produits/" + produit.getSlug()));
        assertThat(fiche.get("medias").get(0).get("id").asLong()).isEqualTo(ids.get(2));
        assertThat(fiche.get("medias").get(0).get("principal").asBoolean()).isTrue();
    }

    // --- Envoi ---------------------------------------------------------------------------------------

    @Test
    void lEnvoiStockeLesImagesSousUnIdPublicIssuDuSlugEtUneUrlTransformee() throws Exception {
        Produit produit = produitDemo(0);
        Long id16 = variante(produit, "16 L").getId();

        JsonNode reponse = corps(envoyer(envoi(produit, "Frostline 15, vue de face", "Frostline 15, clavier")
                .file(fichier("IMG_20240101_photo-awa-diop.png")).file(fichier("DSC0001.png"))
                .param("varianteId", id16.toString()), "GESTIONNAIRE_STOCK")
                .andExpect(status().isCreated()));

        JsonNode medias = reponse.get("medias");
        assertThat(medias).hasSize(2);
        assertThat(medias.get(0).get("texteAlternatif").asString()).as("pas de découpage sur la virgule")
                .isEqualTo("Frostline 15, vue de face");
        assertThat(medias.get(0).get("principal").asBoolean()).as("première image d'un produit sans image").isTrue();
        assertThat(medias.get(1).get("principal").asBoolean()).isFalse();
        assertThat(medias.get(1).get("varianteId").asLong()).isEqualTo(id16);
        assertThat(medias.get(1).get("texteAlternatifSuggere").asString()).isEqualTo(produit.getNom() + " – 16 L");
        assertThat(reponse.get("texteAlternatifSuggere").asString()).isEqualTo(produit.getNom());
        assertThat(reponse.get("suggestionsParVariante")).extracting(s -> s.get("texteAlternatifSuggere").asString())
                .contains(produit.getNom() + " – 8 L", produit.getNom() + " – 16 L");
        assertThat(reponse.get("maxImages").asInt()).isEqualTo(15);

        List<String> idsPublics = jdbc.sql("select id_public from media_produit where produit_id = ? order by position")
                .param(produit.getId()).query(String.class).list();
        for (int i = 0; i < 2; i++) {
            String idPublic = idsPublics.get(i);
            assertThat(idPublic).matches("dev/electromenager/produits/" + produit.getSlug() + "-[a-z2-9]{8}")
                    .doesNotContainIgnoringCase("awa").doesNotContainIgnoringCase("dsc");
            assertThat(stockage.contient(idPublic)).isTrue();
            assertThat(medias.get(i).get("url").asString()).contains("/f_auto,q_auto/v").endsWith(idPublic + ".png");
            assertThat(medias.get(i).get("stocke").asBoolean()).isTrue();
        }
    }

    @Test
    void unePhotoDe600A799PxEstAccepteeAvecUnAvertissementNonBloquant() throws Exception {
        Produit produit = produitDemo(1);

        JsonNode reponse = corps(envoyer(envoi(produit, "Frostline 15 de face", "Frostline 15 de dos")
                .file(fichier("grande.png"))
                .file(new MockMultipartFile("fichiers", "petite.png", "image/png", ImagesDeTest.image("png", 900, 600))),
                "ADMIN")
                .andExpect(status().isCreated()));

        assertThat(nombreMedias(produit)).isEqualTo(3);
        assertThat(reponse.get("avertissements")).extracting(JsonNode::asString).containsExactly(
                "Fichier n° 2 (petite.png) : Photo un peu petite : le zoom sera moins net. 800 px conseillés.");
        // La lecture suivante ne répète pas l'avertissement
        assertThat(corps(envoyer(get(medias(produit)), "ADMIN").andExpect(status().isOk())).get("avertissements"))
                .isEmpty();
    }

    @Test
    void unFichierRefuseEmpecheToutEnvoi() throws Exception {
        Produit produit = produitDemo(1);

        envoyer(envoi(produit, "Frostline 15 de face", "Frostline 15 de dos").file(fichier("a.png"))
                .file(new MockMultipartFile("fichiers", "b.png", "image/png", ImagesDeTest.image("png", 1200, 599))),
                "ADMIN")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IMAGE_TROP_PETITE"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.startsWith("Fichier n° 2 :")));

        assertThat(stockage.suppressions()).isEmpty();
        assertThat(nombreMedias(produit)).isEqualTo(1);
    }

    @Test
    void unEchecDuStockageEnCoursDEnvoiSupprimeLesFichiersDejaEnvoyes() throws Exception {
        Produit produit = produitDemo(1);
        // 1er envoi réussi, 2e en échec
        stockage.provoquerEchecsApres(1, 1);

        envoyer(envoi(produit, "Frostline 15 de face", "Frostline 15 de dos").file(fichier("a.png")).file(fichier("b.png")),
                "ADMIN")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("STOCKAGE_INDISPONIBLE"));

        assertThat(stockage.suppressions()).singleElement().asString().contains(produit.getSlug());
        assertThat(stockage.contient(stockage.suppressions().getFirst())).isFalse();
        assertThat(nombreMedias(produit)).isEqualTo(1);
    }

    @Test
    void auDelaDe15ImagesLEnvoiEstRefuseEn422SansRienEnvoyer() throws Exception {
        Produit produit = produitDemo(14);

        envoyer(envoi(produit, "Frostline 15 de face", "Frostline 15 de dos").file(fichier("a.png")).file(fichier("b.png")),
                "ADMIN")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TROP_D_IMAGES"));
        assertThat(stockage.suppressions()).isEmpty();
        assertThat(nombreMedias(produit)).isEqualTo(14);

        envoyer(envoi(produit, "Frostline 15 de face").file(fichier("a.png")), "ADMIN").andExpect(status().isCreated());
        envoyer(envoi(produit, "Frostline 15 de dos").file(fichier("b.png")), "ADMIN")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TROP_D_IMAGES"));
        assertThat(nombreMedias(produit)).isEqualTo(15);
    }

    @ParameterizedTest
    @ValueSource(strings = {"IMG_1234.jpg", "DSC0001", "photo.png", "PXL_20240101_143022", "abc", "     "})
    void unTexteAlternatifQuiRessembleAUnNomDeFichierEstRefuse(String texte) throws Exception {
        Produit produit = produitDemo(1);

        envoyer(envoi(produit, texte).file(fichier("a.png")), "ADMIN")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PARAMETRE_INVALIDE"))
                .andExpect(jsonPath("$.parametre").value("textesAlternatifs[0]"));
        assertThat(stockage.suppressions()).isEmpty();
        assertThat(nombreMedias(produit)).isEqualTo(1);
    }

    @Test
    void ilFautUnTexteAlternatifParFichier() throws Exception {
        Produit produit = produitDemo(1);

        envoyer(envoi(produit, "Frostline 15 de face").file(fichier("a.png")).file(fichier("b.png")), "ADMIN")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.parametre").value("textesAlternatifs"));
        envoyer(envoi(produit).file(fichier("a.png")), "ADMIN").andExpect(status().isBadRequest());
        envoyer(envoi(produit, "Frostline 15 de face"), "ADMIN")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.parametre").value("fichiers"));
    }

    @Test
    void uneVarianteDUnAutreProduitEstRefusee() throws Exception {
        Produit produit = produitDemo(1);
        Produit autre = produitDemo(1);

        envoyer(envoi(produit, "Frostline 15 de face").file(fichier("a.png"))
                .param("varianteId", variante(autre, "8 L").getId().toString()), "ADMIN")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VARIANTE_AUTRE_PRODUIT"));
    }

    // --- Ordre, principale, modification ------------------------------------------------------------

    @Test
    void lOrdreDoitCiterChaqueMediaUneSeuleFois() throws Exception {
        Produit produit = produitDemo(3);
        List<Long> ids = idsMedias(produit);

        for (String liste : List.of("[%d, %d]".formatted(ids.get(0), ids.get(1)),
                "[%d, %d, %d]".formatted(ids.get(0), ids.get(0), ids.get(1)),
                "[%d, %d, %d, 999999]".formatted(ids.get(0), ids.get(1), ids.get(2)))) {
            envoyer(put(medias(produit) + "/ordre").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"ids\": " + liste + "}"), "ADMIN")
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("ORDRE_INCOMPLET"));
        }
        envoyer(put(medias(produit) + "/ordre").contentType(MediaType.APPLICATION_JSON).content("{\"ids\": []}"), "ADMIN")
                .andExpect(status().isBadRequest());
    }

    @Test
    void uneVideoNePeutPasEtreLImagePrincipale() throws Exception {
        Produit produit = produit("Frostline vidéo " + unique("p"), marque, categorie, p -> {
            p.ajouterVariante(unique("SKU"), "8 L", 389_000, 3);
            p.ajouterMedia(TypeMedia.IMAGE, "/images/demo/pc.svg", "Frostline de face");
            p.ajouterMedia(TypeMedia.VIDEO_YOUTUBE, "https://www.youtube.com/watch?v=dQw4w9WgXcQ", "Présentation vidéo");
        });

        envoyer(put(medias(produit) + "/" + idsMedias(produit).get(1) + "/principal"), "ADMIN")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PRINCIPAL_IMAGE_SEULEMENT"));
    }

    @Test
    void laModificationChangeLeTexteEtLaVariante() throws Exception {
        Produit produit = produitDemo(1);
        Long mediaId = idsMedias(produit).getFirst();
        Long id8 = variante(produit, "8 L").getId();

        envoyer(patch(medias(produit) + "/" + mediaId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"texteAlternatif\": \"  Frostline 15, vue de trois quarts  \", \"varianteId\": " + id8 + "}"), "ADMIN")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.medias[0].texteAlternatif").value("Frostline 15, vue de trois quarts"))
                .andExpect(jsonPath("$.medias[0].varianteId").value(id8.intValue()))
                .andExpect(jsonPath("$.medias[0].libelleVariante").value("8 L"));

        envoyer(patch(medias(produit) + "/" + mediaId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"varianteId\": null}"), "ADMIN")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.medias[0].varianteId").doesNotExist())
                .andExpect(jsonPath("$.medias[0].texteAlternatif").value("Frostline 15, vue de trois quarts"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"texteAlternatif\": null}", "{\"texteAlternatif\": \"IMG_1234.jpg\"}",
            "{\"texteAlternatif\": \"abc\"}"})
    void uneModificationInvalideRenvoie400(String json) throws Exception {
        Produit produit = produitDemo(1);

        envoyer(patch(medias(produit) + "/" + idsMedias(produit).getFirst()).contentType(MediaType.APPLICATION_JSON)
                .content(json), "ADMIN")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION"));
    }

    @Test
    void unMediaDUnAutreProduitEstIntrouvable() throws Exception {
        Produit produit = produitDemo(1);
        Produit autre = produitDemo(1);

        envoyer(delete(medias(produit) + "/" + idsMedias(autre).getFirst()), "ADMIN").andExpect(status().isNotFound());
        envoyer(get("/api/admin/produits/999999999/medias"), "ADMIN").andExpect(status().isNotFound());
    }

    // --- Suppression ----------------------------------------------------------------------------------

    @Test
    void laDerniereImageDUnProduitPublieNePeutPasEtreSupprimee() throws Exception {
        Produit produit = produitDemo(1);

        envoyer(delete(medias(produit) + "/" + idsMedias(produit).getFirst()), "ADMIN")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DERNIERE_IMAGE"));

        enTransaction(em -> {
            em.find(Produit.class, produit.getId()).setActif(false);
            return null;
        });
        envoyer(delete(medias(produit) + "/" + idsMedias(produit).getFirst()), "ADMIN")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.medias.length()").value(0));
    }

    @Test
    void laSuppressionRetireLeFichierDuStockageApresLaValidation() throws Exception {
        Produit produit = produitDemo(1);
        JsonNode envoye = corps(envoyer(envoi(produit, "Frostline 15 de dos").file(fichier("a.png")), "ADMIN"));
        Long mediaId = envoye.get("medias").get(1).get("id").asLong();
        String idPublic = idPublic(mediaId);

        envoyer(delete(medias(produit) + "/" + mediaId), "ADMIN").andExpect(status().isOk());

        attendre("suppression sur le stockage", () -> stockage.suppressions().contains(idPublic));
        assertThat(stockage.contient(idPublic)).isFalse();
        assertThat(orphelinDepot.findByIdPublic(idPublic)).isEmpty();
    }

    @Test
    void apresTroisEchecsLeFichierEstEnregistreCommeOrphelin() throws Exception {
        Produit produit = produitDemo(1);
        JsonNode envoye = corps(envoyer(envoi(produit, "Frostline 15 de dos").file(fichier("a.png")), "ADMIN"));
        Long mediaId = envoye.get("medias").get(1).get("id").asLong();
        String idPublic = idPublic(mediaId);
        stockage.provoquerEchecs(3);

        envoyer(delete(medias(produit) + "/" + mediaId), "ADMIN").andExpect(status().isOk());

        attendre("enregistrement de l'orphelin", () -> orphelinDepot.findByIdPublic(idPublic).isPresent());
        MediaOrphelin orphelin = orphelinDepot.findByIdPublic(idPublic).orElseThrow();
        assertThat(orphelin.getTentatives()).isEqualTo(3);
        assertThat(orphelin.getTypeRessource()).hasToString("IMAGE");
        assertThat(orphelin.getOrigine()).contains("média " + mediaId).contains(produit.getSlug());
        assertThat(orphelin.getDerniereErreur()).contains("Échec simulé");
        assertThat(nombreMedias(produit)).as("la suppression en base reste acquise").isEqualTo(1);
        assertThat(stockage.contient(idPublic)).isTrue();
    }

    @Test
    void sansEchecDefinitifAucunOrphelinNEstEnregistre() throws Exception {
        Produit produit = produitDemo(1);
        JsonNode envoye = corps(envoyer(envoi(produit, "Frostline 15 de dos").file(fichier("a.png")), "ADMIN"));
        Long mediaId = envoye.get("medias").get(1).get("id").asLong();
        String idPublic = idPublic(mediaId);
        stockage.provoquerEchecs(2);

        envoyer(delete(medias(produit) + "/" + mediaId), "ADMIN").andExpect(status().isOk());

        attendre("suppression au 3e essai", () -> stockage.suppressions().contains(idPublic));
        assertThat(orphelinDepot.findByIdPublic(idPublic)).isEmpty();
    }

    // --- Variantes supprimées : les médias restent rattachés au produit ----------------------------------

    @Test
    void laCleEtrangereVersLaVarianteEstEnSetNull() {
        String regle = jdbc.sql("""
                        select confdeltype from pg_constraint
                        where conrelid = 'media_produit'::regclass and conname = 'fk_media_produit_variante'""")
                .query(String.class).single();
        assertThat(regle).as("n = ON DELETE SET NULL").isEqualTo("n");
    }

    @Test
    void supprimerUneVarianteConserveSesMediasSurLeProduit() {
        Produit produit = produit("Frostline couleurs " + unique("p"), marque, categorie, p -> {
            p.ajouterVariante(unique("SKU"), "Gris", 389_000, 3);
            p.ajouterVariante(unique("SKU"), "Bleu", 399_000, 3);
            p.ajouterMedia(TypeMedia.IMAGE, "/images/demo/gris.svg", "Frostline gris de face");
            p.ajouterMedia(TypeMedia.IMAGE, "/images/demo/bleu.svg", "Frostline bleu de face");
        });
        Long idBleu = variante(produit, "Bleu").getId();
        Long mediaBleu = idsMedias(produit).get(1);
        jdbc.sql("update media_produit set variante_id = ? where id = ?").param(idBleu).param(mediaBleu).update();

        // Suppression par JPA (comme le fera le back-office), puis vérification en base
        enTransaction(em -> {
            Produit charge = em.find(Produit.class, produit.getId());
            charge.getVariantes().removeIf(variante -> variante.getId().equals(idBleu));
            return null;
        });

        assertThat(jdbc.sql("select count(*) from variante_produit where id = ?").param(idBleu).query(Long.class).single())
                .isZero();
        assertThat(jdbc.sql("select variante_id from media_produit where id = ?").param(mediaBleu)
                .query((ligne, n) -> Optional.ofNullable(ligne.getObject(1))).single())
                .as("média conservé, variante remise à null").isEmpty();
        assertThat(nombreMedias(produit)).isEqualTo(2);
    }

    // --- Doublons (empreinte SHA-256) ----------------------------------------------------------------

    @Test
    void unMemeFichierNEstPasEnvoyeDeuxFoisAuMemeProduit_niAuStockage() throws Exception {
        Produit produit = produitDemo(1);
        Produit autre = produitDemo(0);

        JsonNode reponse = corps(envoyer(envoi(produit, "Frostline 15 de face").file(fichier("face.png")), "ADMIN")
                .andExpect(status().isCreated()));
        assertThat(reponse.get("medias").get(0).get("empreinte").isNull()).as("image antérieure : pas d'empreinte").isTrue();
        assertThat(reponse.get("medias").get(1).get("empreinte").asString()).isEqualTo(sha256(contenu("face.png")));

        // Le moindre appel au stockage échouerait (503) : le doublon est refusé avant
        stockage.provoquerEchecs(1_000);
        envoyer(envoi(produit, "Frostline 15 vue de face").file(fichier("face.png")), "GESTIONNAIRE_STOCK")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IMAGE_DEJA_PRESENTE"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("position 2")));
        assertThat(nombreMedias(produit)).isEqualTo(2);

        // Le même fichier reste accepté sur un autre produit
        stockage.retirerLesEchecsProvoques();
        envoyer(envoi(autre, "Frostline 15 de face").file(fichier("face.png")), "ADMIN").andExpect(status().isCreated());
    }

    @Test
    void deuxFichiersIdentiquesDansLeMemeEnvoiSontRefusesSansRienEnvoyer() throws Exception {
        Produit produit = produitDemo(0);
        stockage.provoquerEchecs(1_000);

        envoyer(envoi(produit, "Frostline 15 de face", "Frostline 15 de dos", "Frostline 15 de face encore")
                .file(fichier("a.png")).file(fichier("b.png")).file(fichier("a.png")), "ADMIN")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IMAGE_DEJA_PRESENTE"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.startsWith("Fichiers n° 1 et n° 3 identiques")));
        assertThat(nombreMedias(produit)).isZero();
    }

    @Test
    void deuxEnvoisSimultanesDuMemeFichier_unSeulEstEnregistreEtLAutreFichierEstRetireDuStockage() throws Exception {
        Produit produit = produitDemo(0);
        List<Integer> statutConcurrent = new ArrayList<>();
        // Pendant l'envoi au stockage du premier, un second envoi du même fichier passe entièrement
        stockage.executerAvantProchainEnvoi(() -> {
            Thread concurrent = new Thread(() -> {
                try {
                    statutConcurrent.add(envoyer(envoi(produit, "Frostline 15 de face").file(fichier("face.png")),
                            "ADMIN").andReturn().getResponse().getStatus());
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
            concurrent.start();
            try {
                concurrent.join(Duration.ofSeconds(20));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        envoyer(envoi(produit, "Frostline 15 vue de face").file(fichier("face.png")), "ADMIN")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IMAGE_DEJA_PRESENTE"));

        assertThat(statutConcurrent).containsExactly(201);
        assertThat(nombreMedias(produit)).isEqualTo(1);
        String gardee = idPublic(idsMedias(produit).getFirst());
        assertThat(stockage.contient(gardee)).isTrue();
        // Le fichier du perdant, déjà envoyé, est retiré (compensation)
        assertThat(stockage.suppressions()).singleElement().asString().contains(produit.getSlug()).isNotEqualTo(gardee);
    }

    @Test
    void lIndexUniqueRefuseDeuxEmpreintesEgalesSurLeMemeProduitEtLaColonneExigeUnSha256() {
        Produit produit = produitDemo(2);
        String empreinte = "a".repeat(64);

        assertThat(jdbc.sql("update media_produit set empreinte = ? where id = ?")
                .param(empreinte).param(idsMedias(produit).getFirst()).update()).isEqualTo(1);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.sql("update media_produit set empreinte = ? where id = ?")
                        .param(empreinte).param(idsMedias(produit).get(1)).update())
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class)
                .hasMessageContaining("ux_media_produit_empreinte");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.sql("update media_produit set empreinte = ? where id = ?")
                        .param("pas-une-empreinte").param(idsMedias(produit).get(1)).update())
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    // --- Recherche exacte par SKU ou slug ------------------------------------------------------------

    @Test
    void laRechercheParReferenceTrouveUnProduitParSonSkuOuSonSlugExact() throws Exception {
        Produit produit = produitDemo(0);
        String sku = variante(produit, "8 L").getSku();

        envoyer(get(PAR_REFERENCE).param("valeur", " " + sku.toLowerCase() + " "), "GESTIONNAIRE_STOCK")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(produit.getId()))
                .andExpect(jsonPath("$.slug").value(produit.getSlug()))
                .andExpect(jsonPath("$.trouvePar").value("SKU"))
                .andExpect(jsonPath("$.skus.length()").value(2));
        envoyer(get(PAR_REFERENCE).param("valeur", produit.getSlug().toUpperCase()), "ADMIN")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(produit.getId()))
                .andExpect(jsonPath("$.trouvePar").value("SLUG"));
        // Pas de correspondance partielle
        envoyer(get(PAR_REFERENCE).param("valeur", sku.substring(0, sku.length() - 1)), "ADMIN")
                .andExpect(status().isNotFound());
        envoyer(get(PAR_REFERENCE).param("valeur", "  "), "ADMIN").andExpect(status().isBadRequest());
    }

    @Test
    void uneReferenceQuiDesigneDeuxProduitsEstAmbigue() throws Exception {
        Produit produit = produitDemo(0);
        Produit autre = produitDemo(0);
        String sku = variante(produit, "8 L").getSku().toLowerCase();
        jdbc.sql("update produit set slug = ? where id = ?").param(sku).param(autre.getId()).update();

        envoyer(get(PAR_REFERENCE).param("valeur", sku), "ADMIN")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REFERENCE_AMBIGUE"));
    }

    @Test
    void laRechercheParReferenceALesMemesDroitsQueLEnvoiDesPhotos() throws Exception {
        Produit produit = produitDemo(0);

        mockMvc.perform(get(PAR_REFERENCE).param("valeur", produit.getSlug())).andExpect(status().isUnauthorized());
        envoyer(get(PAR_REFERENCE).param("valeur", produit.getSlug()), "CLIENT").andExpect(status().isForbidden());
        envoyer(get(PAR_REFERENCE).param("valeur", produit.getSlug()), "SERVICE_CLIENT").andExpect(status().isForbidden());
        for (String role : List.of("GESTIONNAIRE_STOCK", "ADMIN", "SUPER_ADMIN")) {
            envoyer(get(PAR_REFERENCE).param("valeur", produit.getSlug()), role).andExpect(status().isOk());
            envoyer(envoi(produit, "Frostline 15 vue " + role).file(fichier(role + ".png")), role)
                    .andExpect(status().isCreated());
        }
    }

    // --- Rôles ---------------------------------------------------------------------------------------

    @Test
    void lesRolesAutorises() throws Exception {
        Produit produit = produitDemo(1);

        mockMvc.perform(get(medias(produit))).andExpect(status().isUnauthorized());
        envoyer(get(medias(produit)), "CLIENT").andExpect(status().isForbidden());
        envoyer(get(medias(produit)), "SERVICE_CLIENT").andExpect(status().isForbidden());
        for (String role : List.of("GESTIONNAIRE_STOCK", "ADMIN", "SUPER_ADMIN")) {
            envoyer(get(medias(produit)), role).andExpect(status().isOk())
                    .andExpect(jsonPath("$.nombreImages").value(1));
        }
    }

    // ------------------------------------------------------------------------------------------------

    /** Produit actif à deux variantes (8 L, 16 L) et {@code images} images de démonstration (sans idPublic). */
    private Produit produitDemo(int images) {
        return produit("Frostline 15 " + unique("m"), marque, categorie, p -> {
            p.ajouterVariante(unique("SKU-8"), "8 L", 389_000, 3);
            p.ajouterVariante(unique("SKU-16"), "16 L", 449_000, 2);
            for (int i = 0; i < images; i++) {
                p.ajouterMedia(TypeMedia.IMAGE, "/images/demo/pc-" + i + ".svg", "Frostline 15, vue " + (i + 1));
            }
        });
    }

    private static String medias(Produit produit) {
        return "/api/admin/produits/" + produit.getId() + "/medias";
    }

    private MockMultipartHttpServletRequestBuilder envoi(Produit produit, String... textes) {
        MockMultipartHttpServletRequestBuilder requete = multipart(medias(produit));
        for (String texte : textes) {
            requete.param("textesAlternatifs", texte);
        }
        return requete;
    }

    /** Un contenu distinct par nom : deux fichiers de noms différents ne sont pas des doublons. */
    private static MockMultipartFile fichier(String nomOrigine) {
        return new MockMultipartFile("fichiers", nomOrigine, "image/png", contenu(nomOrigine));
    }

    private static byte[] contenu(String nomOrigine) {
        return PHOTOS.computeIfAbsent(nomOrigine,
                nom -> ImagesDeTest.image("png", 1000 + Math.floorMod(nom.hashCode(), 400), 1000));
    }

    private static String sha256(byte[] contenu) throws Exception {
        return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(contenu));
    }

    private ResultActions envoyer(AbstractMockHttpServletRequestBuilder<?> requete, String role) throws Exception {
        return mockMvc.perform(requete.with(sn.boutique.support.JwtEquipe.pour(jdbc, role)));
    }

    private List<Long> idsMedias(Produit produit) {
        return jdbc.sql("select id from media_produit where produit_id = ? order by position")
                .param(produit.getId()).query(Long.class).list();
    }

    private long nombreMedias(Produit produit) {
        return idsMedias(produit).size();
    }

    private String idPublic(Long mediaId) {
        return jdbc.sql("select id_public from media_produit where id = ?").param(mediaId).query(String.class).single();
    }

    private VarianteProduit variante(Produit produit, String libelle) {
        return enTransaction(em -> em.find(Produit.class, produit.getId()).getVariantes().stream()
                .filter(variante -> variante.getLibelle().equals(libelle)).findFirst().orElseThrow());
    }

    /** La suppression sur le stockage se fait en tâche de fond, après la validation. */
    private static void attendre(String description, BooleanSupplier condition) throws InterruptedException {
        long limite = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        List<Boolean> essais = new ArrayList<>();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > limite) {
                fail("Délai dépassé en attendant : " + description + " (" + essais.size() + " vérifications)");
            }
            essais.add(false);
            Thread.sleep(25);
        }
    }
}
