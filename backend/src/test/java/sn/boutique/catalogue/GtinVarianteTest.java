package sn.boutique.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;
import sn.boutique.catalogue.modele.Categorie;
import sn.boutique.catalogue.modele.Marque;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.catalogue.modele.TypeMedia;
import sn.boutique.stock.service.StockAdminService;
import sn.boutique.support.JwtEquipe;
import tools.jackson.databind.JsonNode;

/** GTIN et MPN par variante (V39) : repli sur le produit, un GTIN pour un seul produit, import et export CSV. */
class GtinVarianteTest extends CatalogueTestBase {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    StockAdminService stock;

    private Categorie categorie;
    private Marque marque;

    @BeforeEach
    void preparer() {
        categorie = categorie("Portables GTIN", null, 0, true);
        marque = marque("Asus GTIN");
    }

    private static String jeton() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    /** Code à 12 chiffres tiré au hasard : la base de test est partagée. */
    private static String code() {
        return String.valueOf(ThreadLocalRandom.current().nextLong(100_000_000_000L, 1_000_000_000_000L));
    }

    private Produit deuxVariantes(String gtinProduit) {
        String sku = "GT-" + jeton();
        return produit("Vivobook GTIN " + sku, marque, categorie, p -> {
            p.setGtin(gtinProduit);
            p.setMpn("MPN-PRODUIT");
            p.ajouterVariante(sku + "-8", "8 Go", 389_000, 3);
            p.ajouterVariante(sku + "-16", "16 Go", 449_000, 3);
            p.ajouterMedia(TypeMedia.IMAGE, "https://exemple.sn/v.jpg", "Vivobook GTIN");
        });
    }

    private long variante(Produit p, int rang) {
        return jdbc.sql("select id from variante_produit where produit_id = :p order by id offset :r limit 1")
                .param("p", p.getId()).param("r", rang).query(Long.class).single();
    }

    private String slug(Produit p) {
        return jdbc.sql("select slug from produit where id = :p").param("p", p.getId()).query(String.class).single();
    }

    private ResultActions modifier(Produit p, int rang, Map<String, ?> corps) throws Exception {
        return mockMvc.perform(patch("/api/admin/produits/{p}/variantes/{v}", p.getId(), variante(p, rang))
                .with(JwtEquipe.pour(jdbc, "ADMIN")).contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(corps)));
    }

    @Test
    void lesCodesDeLaVarianteRemplacentCeuxDuProduitSurLaFicheEtAuStock() throws Exception {
        String duProduit = code();
        String deLaVariante = code();
        Produit p = deuxVariantes(duProduit);
        String fiche = "/api/produits/" + slug(p);

        modifier(p, 0, Map.of("gtin", deLaVariante, "mpn", "MPN-8")).andExpect(status().isOk());

        JsonNode variantes = corps(lire(fiche)).get("variantes");
        assertThat(variantes.get(0).get("gtin").asString()).isEqualTo(deLaVariante);
        assertThat(variantes.get(0).get("mpn").asString()).isEqualTo("MPN-8");
        assertThat(variantes.get(1).get("gtin").asString()).as("repli sur le produit").isEqualTo(duProduit);
        assertThat(variantes.get(1).get("mpn").asString()).isEqualTo("MPN-PRODUIT");
        assertThat(stock.chercherParCode(deLaVariante)).hasSize(1);
        assertThat(stock.chercherParCode(duProduit)).as("la variante à code propre ne répond plus à celui du produit").hasSize(1);

        // Texte vide : retour au code du produit
        modifier(p, 0, Map.of("gtin", "", "mpn", "")).andExpect(status().isOk());
        assertThat(corps(lire(fiche)).get("variantes").get(0).get("gtin").asString()).isEqualTo(duProduit);
        assertThat(stock.chercherParCode(duProduit)).hasSize(2);
    }

    @Test
    void unGtinNAppartientQuAUnSeulProduit() throws Exception {
        String codeProduit = code();
        String codeVariante = code();
        Produit premier = deuxVariantes(codeProduit);
        Produit second = deuxVariantes(null);

        modifier(premier, 0, Map.of("gtin", codeVariante)).andExpect(status().isOk());
        modifier(premier, 1, Map.of("gtin", codeVariante)).andExpect(status().isOk());

        // Pris par une variante, par un produit, ou sous sa forme à 13 chiffres
        for (String pris : new String[] {codeVariante, codeProduit, "0" + codeVariante}) {
            modifier(second, 0, Map.of("gtin", pris)).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("GTIN_DEJA_UTILISE"));
        }
        modifier(second, 0, Map.of("gtin", "12AB")).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("GTIN_INVALIDE"));

        // Même règle quand le code est saisi sur un produit
        Map<String, Object> creation = Map.of("nom", "Copie de code " + jeton(), "marqueId", marque.getId(),
                "categorieId", categorie.getId(), "etat", "NEUF", "garantieMois", 12, "gtin", codeVariante);
        mockMvc.perform(post("/api/admin/produits").with(JwtEquipe.pour(jdbc, "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON).content(jsonMapper.writeValueAsString(creation)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("GTIN_DEJA_UTILISE"));

        // Dernier rempart : la base refuse deux produits avec le même code de variante
        long autre = variante(second, 0);
        assertThatThrownBy(() -> jdbc.sql("update variante_produit set gtin = :g where id = :i")
                .param("g", codeVariante).param("i", autre).update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void importEtExportPortentLesCodesDeVariante() throws Exception {
        String slug = "gtin-" + jeton();
        String sku = "GTI-" + jeton();
        String gtin = code();
        String entete = "sku;produit_slug;nom;marque;categorie;libelle_variante;prix;variante_gtin;variante_mpn\n";
        String csv = entete + sku + ";" + slug + ";Import " + slug + ";" + marque.getSlug() + ";" + categorie.getSlug()
                + ";8 Go;1000;" + gtin + ";FAB-8\n";

        assertThat(appliquer(csv).get("creees").asInt()).isEqualTo(1);
        assertThat(jdbc.sql("select gtin || '/' || mpn from variante_produit where sku = :s").param("s", sku)
                .query(String.class).single()).isEqualTo(gtin + "/FAB-8");

        String export = new String(mockMvc.perform(get("/api/admin/produits/export.csv").with(JwtEquipe.pour(jdbc, "ADMIN")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        assertThat(export.lines().findFirst().orElseThrow()).contains("variante_gtin;variante_mpn");
        assertThat(export.lines().filter(l -> l.contains(sku))).as("ligne du SKU dans l'export").singleElement()
                .asString().contains("\"" + gtin + "\";\"FAB-8\"");

        // Le même code sur un autre produit est refusé, ligne par ligne
        String autreSlug = "gtin-" + jeton();
        String doublon = entete + "GTI-" + jeton() + ";" + autreSlug + ";Doublon;" + marque.getSlug() + ";"
                + categorie.getSlug() + ";8 Go;1000;" + gtin + ";\n";
        JsonNode rapport = appliquer(doublon);
        assertThat(rapport.get("erreurs").asInt()).isEqualTo(1);
        assertThat(rapport.get("details").get(0).get("code").asString()).isEqualTo("GTIN_DEJA_UTILISE");
    }

    private JsonNode appliquer(String csv) throws Exception {
        String empreinte = corps(envoyer("/api/admin/produits/import/apercu", csv, null)).get("empreinte").asString();
        return corps(envoyer("/api/admin/produits/import/appliquer", csv, empreinte));
    }

    private ResultActions envoyer(String route, String csv, String empreinte) throws Exception {
        var requete = multipart(route)
                .file(new MockMultipartFile("fichier", "c.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)))
                .with(JwtEquipe.avecReauthentification(jdbc, "ADMIN"));
        if (empreinte != null) {
            requete.param("empreinte", empreinte);
        }
        return mockMvc.perform(requete).andExpect(status().isOk());
    }
}
