package sn.boutique.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;
import sn.boutique.catalogue.modele.Categorie;
import sn.boutique.catalogue.modele.Marque;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.support.JwtEquipe;
import tools.jackson.databind.JsonNode;

/** Réglage « sur commande » d'une variante (C1) : fiche, import et export CSV, réservé à l'administration. */
class SurCommandeReglageTest extends CatalogueTestBase {

    @Autowired
    JdbcClient jdbc;

    private Produit produit;
    private String sku;

    @BeforeEach
    void preparer() {
        Categorie categorie = categorie("Congélateurs sur commande", null, 0, true);
        Marque marque = marque("Marque sur commande");
        sku = unique("SC");
        produit = produit("Congélateur coffre " + unique("p"), marque, categorie, p -> p.ajouterVariante(sku, "300 L", 450_000, 0));
    }

    private long varianteId() {
        return jdbc.sql("select id from variante_produit where sku = :s").param("s", sku).query(Long.class).single();
    }

    private ResultActions modifier(String json, String role) throws Exception {
        return mockMvc.perform(patch("/api/admin/produits/{p}/variantes/{v}", produit.getId(), varianteId())
                .with(JwtEquipe.pour(jdbc, role)).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private Object[] reglage() {
        return jdbc.sql("select sur_commande, delai_sur_commande_jours from variante_produit where sku = :s").param("s", sku)
                .query((rs, i) -> new Object[]{rs.getBoolean(1), rs.getObject(2)}).single();
    }

    @Test
    void lAdministrationCocheLaVenteSurCommandeAvecUnDelaiDe1A90Jours() throws Exception {
        assertThat(reglage()).containsExactly(false, null);
        modifier("{\"surCommande\":true}", "ADMIN").andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("DELAI_SUR_COMMANDE_REQUIS"));
        modifier("{\"surCommande\":true,\"delaiSurCommandeJours\":91}", "ADMIN").andExpect(status().is4xxClientError());
        modifier("{\"surCommande\":true,\"delaiSurCommandeJours\":0}", "ADMIN").andExpect(status().is4xxClientError());
        modifier("{\"surCommande\":true,\"delaiSurCommandeJours\":21}", "ADMIN").andExpect(status().isOk());
        assertThat(reglage()).containsExactly(true, 21);

        JsonNode fiche = corps(mockMvc.perform(get("/api/admin/produits/{p}", produit.getId()).with(JwtEquipe.pour(jdbc, "ADMIN")))
                .andExpect(status().isOk()));
        assertThat(fiche.get("variantes").get(0).get("surCommande").asBoolean()).isTrue();
        assertThat(fiche.get("variantes").get(0).get("delaiSurCommandeJours").asInt()).isEqualTo(21);

        // Décochée : le délai est gardé pour la prochaine fois
        modifier("{\"surCommande\":false}", "ADMIN").andExpect(status().isOk());
        assertThat(reglage()).containsExactly(false, 21);
    }

    @Test
    void laGestionDuStockNeChangePasLaVenteSurCommande() throws Exception {
        modifier("{\"surCommande\":true,\"delaiSurCommandeJours\":10}", "GESTIONNAIRE_STOCK").andExpect(status().isForbidden());
        modifier("{\"delaiSurCommandeJours\":10}", "GESTIONNAIRE_STOCK").andExpect(status().isForbidden());
        assertThat(reglage()).containsExactly(false, null);
    }

    private org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder envoi(String route, String csv, String role, String empreinte, boolean code) {
        var requete = multipart(route)
                .file(new MockMultipartFile("fichier", "catalogue.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)))
                .with(code ? JwtEquipe.avecReauthentification(jdbc, role) : JwtEquipe.pour(jdbc, role));
        if (empreinte != null) {
            requete.param("empreinte", empreinte);
        }
        return requete;
    }

    private JsonNode importer(String csv, String role, boolean code, int statutAttendu) throws Exception {
        String empreinte = corps(mockMvc.perform(envoi("/api/admin/produits/import/apercu", csv, role, null, false))
                .andExpect(status().isOk())).get("empreinte").asString();
        ResultActions r = mockMvc.perform(envoi("/api/admin/produits/import/appliquer", csv, role, empreinte, code))
                .andExpect(status().is(statutAttendu));
        return statutAttendu == 200 ? corps(r) : null;
    }

    @Test
    void leCsvRegleLaVenteSurCommandeAvecLeCodeEtLExportLaRedonne() throws Exception {
        String slug = jdbc.sql("select slug from produit where id = :i").param("i", produit.getId()).query(String.class).single();
        String entete = "sku;produit_slug;sur_commande;delai_sur_commande_jours\n";

        // Sans délai : ligne refusée, rien ne change
        JsonNode sansDelai = importer(entete + sku + ";" + slug + ";oui;\n", "ADMIN", true, 200);
        assertThat(sansDelai.get("erreurs").asInt()).isEqualTo(1);
        assertThat(reglage()).containsExactly(false, null);

        // Changer la vente sur commande exige le code, comme un prix
        importer(entete + sku + ";" + slug + ";oui;30\n", "ADMIN", false, 403);
        assertThat(reglage()).containsExactly(false, null);
        importer(entete + sku + ";" + slug + ";oui;30\n", "GESTIONNAIRE_STOCK", true, 200);
        assertThat(reglage()).as("gestion du stock : refusé").containsExactly(false, null);

        JsonNode rapport = importer(entete + sku + ";" + slug + ";oui;30\n", "ADMIN", true, 200);
        assertThat(rapport.get("modifiees").asInt()).isEqualTo(1);
        assertThat(reglage()).containsExactly(true, 30);

        String export = mockMvc.perform(get("/api/admin/produits/export.csv").with(JwtEquipe.pour(jdbc, "ADMIN")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        // Les deux colonnes viennent juste avant « stock » (valeurs entre guillemets)
        String enteteExport = export.lines().findFirst().orElseThrow();
        assertThat(enteteExport.replace("\"", "")).contains(";sur_commande;delai_sur_commande_jours;stock");
        String ligne = export.lines().filter(l -> l.contains("\"" + sku + "\"")).findFirst().orElseThrow();
        assertThat(ligne.replace("\"", "")).contains(";PRODUIT;oui;30;0");
    }
}
