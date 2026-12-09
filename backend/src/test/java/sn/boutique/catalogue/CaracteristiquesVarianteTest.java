package sn.boutique.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;
import sn.boutique.catalogue.modele.Categorie;
import sn.boutique.catalogue.modele.DefinitionCaracteristique;
import sn.boutique.catalogue.modele.Marque;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.catalogue.modele.TypeCaracteristique;
import sn.boutique.catalogue.modele.TypeMedia;
import sn.boutique.support.JwtEquipe;
import tools.jackson.databind.JsonNode;

/** Caractéristiques propres à une variante (puissance, capacité) : formulaire, CSV, fiche publique et filtres. */
class CaracteristiquesVarianteTest extends CatalogueTestBase {

    @Autowired
    JdbcClient jdbc;

    private Categorie categorie;
    private Marque marque;
    private Produit produit;
    private DefinitionCaracteristique puissance;
    private DefinitionCaracteristique gaz;
    private String skuPetit;
    private String skuGrand;

    @BeforeEach
    void creerUnClimatiseur() {
        categorie = categorie("Split mural essai", null, 0, true);
        marque = marque("Midea");
        puissance = liste(categorie, "puissance_cv", "Puissance", "CV", List.of("1", "1,5", "2", "2,5", "10"));
        gaz = definition(categorie, "gaz", "Gaz", TypeCaracteristique.TEXTE, "Technique", 2, null, false);
        skuPetit = unique("CLIM-1");
        skuGrand = unique("CLIM-2");
        produit = produit("Split essai", marque, categorie, p -> {
            p.ajouterVariante(skuPetit, "1,5 CV", 200_000, 3);
            p.ajouterVariante(skuGrand, "2 CV", 300_000, 3);
            p.ajouterMedia(TypeMedia.IMAGE, "https://exemple.sn/split.webp", "Split essai");
        });
        caracteristiques(produit, (em, p) -> valeur(em, p, gaz, null, "R32"));
    }

    private DefinitionCaracteristique liste(Categorie categorie, String cle, String libelle, String unite,
                                            List<String> options) {
        DefinitionCaracteristique creee = definition(categorie, cle, libelle, TypeCaracteristique.LISTE, "Puissance", 1,
                unite, true);
        enTransaction(em -> {
            em.find(DefinitionCaracteristique.class, creee.getId()).setOptions(new ArrayList<>(options));
            return null;
        });
        return creee;
    }

    private long idVariante(String sku) {
        return jdbc.sql("select id from variante_produit where sku = :s").param("s", sku).query(Long.class).single();
    }

    private ResultActions modifierVariante(String sku, String json, String role) throws Exception {
        ResultActions resultat = mockMvc.perform(patch("/api/admin/produits/{p}/variantes/{v}", produit.getId(), idVariante(sku))
                .with(JwtEquipe.pour(jdbc, role)).contentType(MediaType.APPLICATION_JSON).content(json));
        viderLesCaches();
        return resultat;
    }

    private String saisie(DefinitionCaracteristique definition, String valeur) {
        return "{\"caracteristiques\": [{\"definitionId\": " + definition.getId() + ", \"valeur\": \"" + valeur + "\"}]}";
    }

    private JsonNode variantePublique(String sku) throws Exception {
        for (JsonNode v : corps(lire("/api/produits/" + produit.getSlug())).get("variantes")) {
            if (v.get("sku").asString().equals(sku)) {
                return v;
            }
        }
        throw new AssertionError("variante absente : " + sku);
    }

    private static String valeurDe(JsonNode variante, String cle) {
        for (JsonNode c : variante.get("caracteristiques")) {
            if (c.get("cle").asString().equals(cle)) {
                return c.get("valeur").asString();
            }
        }
        return null;
    }

    private int valeursEnBase(String sku) {
        return jdbc.sql("select count(*) from valeur_caracteristique where variante_id = :v").param("v", idVariante(sku))
                .query(Integer.class).single();
    }

    @Test
    void laGestionDuStockSaisitRelitEtRetireUneValeurDeVariante() throws Exception {
        modifierVariante(skuPetit, saisie(puissance, "1,5"), "GESTIONNAIRE_STOCK").andExpect(status().isOk());

        mockMvc.perform(get("/api/admin/produits/{id}", produit.getId()).with(JwtEquipe.pour(jdbc, "ADMIN")))
                .andExpect(jsonPath("$.variantes[0].caracteristiques[0].valeur").value("1,5"))
                .andExpect(jsonPath("$.variantes[1].caracteristiques").isEmpty());

        // Champ absent : inchangé
        modifierVariante(skuPetit, "{\"libelle\": \"1,5 CV blanc\"}", "ADMIN").andExpect(status().isOk());
        assertThat(valeursEnBase(skuPetit)).isEqualTo(1);
        // Liste vide : la variante reprend les valeurs du produit
        modifierVariante(skuPetit, "{\"caracteristiques\": []}", "ADMIN").andExpect(status().isOk());
        assertThat(valeursEnBase(skuPetit)).isZero();
    }

    @Test
    void uneValeurHorsListeOuDUneAutreCategorieEstRefusee() throws Exception {
        modifierVariante(skuPetit, saisie(puissance, "7"), "ADMIN").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("CARACTERISTIQUE_INVALIDE"));
        DefinitionCaracteristique ailleurs = definition(categorie("Autre rayon", null, 0, true), "litres", "Litres",
                TypeCaracteristique.NOMBRE, "Capacité", 1, "L", false);
        modifierVariante(skuPetit, saisie(ailleurs, "200"), "ADMIN").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("CARACTERISTIQUE_INAPPLICABLE"));
    }

    @Test
    void uneVarianteCreeeAvecSesValeursLesEnregistre() throws Exception {
        String sku = unique("CLIM-3");
        mockMvc.perform(post("/api/admin/produits/{id}/variantes", produit.getId()).with(JwtEquipe.pour(jdbc, "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\": \"" + sku + "\", \"libelle\": \"2,5 CV\", \"prix\": 400000, "
                                + saisie(puissance, "2,5").substring(1)))
                .andExpect(status().isCreated());
        assertThat(valeursEnBase(sku)).isEqualTo(1);
    }

    @Test
    void laFichePubliqueDonneLaValeurEffectiveDeChaqueVariante() throws Exception {
        // Une seule variante (pas la moins chère) surcharge la valeur du produit
        modifierVariante(skuGrand, saisie(gaz, "R410A"), "ADMIN").andExpect(status().isOk());

        assertThat(valeurDe(variantePublique(skuPetit), "gaz")).isEqualTo("R32");
        assertThat(valeurDe(variantePublique(skuGrand), "gaz")).isEqualTo("R410A");
        JsonNode element = corps(lire("/api/produits/" + produit.getSlug())).get("caracteristiques").get(0)
                .get("elements").get(0);
        assertThat(element.get("valeur").asString()).isEqualTo("R32");
        assertThat(element.get("parVariante").asBoolean()).isTrue();
    }

    @Test
    void lesFiltresDUneListeSuiventLOrdreDesOptionsAvecLUnite() throws Exception {
        String sku10 = unique("CLIM-10");
        Produit gros = produit("Armoire essai", marque, categorie, p -> p.ajouterVariante(sku10, "10 CV", 900_000, 1));
        caracteristiques(gros, (em, p) -> valeur(em, p, puissance, null, "10"));
        modifierVariante(skuPetit, saisie(puissance, "1,5"), "ADMIN").andExpect(status().isOk());
        modifierVariante(skuGrand, saisie(puissance, "2"), "ADMIN").andExpect(status().isOk());

        JsonNode filtre = corps(lire("/api/categories/" + categorie.getSlug() + "/filtres")).get("caracteristiques").get(0);
        List<String> libelles = new ArrayList<>();
        filtre.get("valeurs").forEach(v -> libelles.add(v.get("libelle").asString()));
        assertThat(libelles).containsExactly("1,5 CV", "2 CV", "10 CV");

        JsonNode liste = corps(lire("/api/produits?categorie={c}&f.puissance_cv={v}", categorie.getSlug(), "1,5"));
        assertThat(liste.get("totalElements").asLong()).isEqualTo(1);
        assertThat(liste.get("elements").get(0).get("skuParDefaut").asString()).isEqualTo(skuPetit);
    }

    // ------------------------------------------------------------------------------------------ CSV

    private JsonNode envoyer(String route, String csv, String empreinte) throws Exception {
        var requete = multipart(route)
                .file(new MockMultipartFile("fichier", "catalogue.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)))
                .with(JwtEquipe.avecReauthentification(jdbc, "ADMIN"));
        if (empreinte != null) {
            requete.param("empreinte", empreinte);
        }
        return corps(mockMvc.perform(requete).andExpect(status().isOk()));
    }

    private JsonNode importer(String csv) throws Exception {
        String empreinte = envoyer("/api/admin/produits/import/apercu", csv, null).get("empreinte").asString();
        JsonNode rapport = envoyer("/api/admin/produits/import/appliquer", csv, empreinte);
        viderLesCaches();
        return rapport;
    }

    @Test
    void lImportEcritLesValeursDeVarianteDUnProduitNouveauPuisNeChangeRien() throws Exception {
        String slug = unique("import-clim");
        String a = unique("IMPC-A");
        String b = unique("IMPC-B");
        String csv = "sku;produit_slug;nom;marque;categorie;libelle_variante;prix;car_gaz;var_puissance_cv\n"
                + a + ";" + slug + ";Split importé;" + marque.getSlug() + ";" + categorie.getSlug() + ";1,5 CV;200000;R32;1,5\n"
                + b + ";" + slug + ";Split importé;" + marque.getSlug() + ";" + categorie.getSlug() + ";2 CV;300000;R32;2\n";

        assertThat(importer(csv).get("creees").asInt()).isEqualTo(2);
        assertThat(jdbc.sql("select valeur_texte from valeur_caracteristique where variante_id = :v")
                .param("v", idVariante(b)).query(String.class).single()).isEqualTo("2");
        assertThat(importer(csv).get("inchangees").asInt()).isEqualTo(2);
    }

    @Test
    void lImportModifieUneVarianteExistanteEtRefuseUneValeurInvalideSansRienEcrire() throws Exception {
        String entete = "sku;produit_slug;libelle_variante;var_puissance_cv\n";
        JsonNode rapport = importer(entete
                + skuPetit + ";" + produit.getSlug() + ";Nouveau libellé;1,5\n"
                + skuGrand + ";" + produit.getSlug() + ";Jamais écrit;99\n");

        assertThat(rapport.get("modifiees").asInt()).isEqualTo(1);
        assertThat(rapport.get("erreurs").asInt()).isEqualTo(1);
        assertThat(valeursEnBase(skuPetit)).isEqualTo(1);
        assertThat(valeursEnBase(skuGrand)).isZero();
        assertThat(jdbc.sql("select libelle from variante_produit where sku = :s").param("s", skuGrand)
                .query(String.class).single()).isEqualTo("2 CV");
    }

    @Test
    void lExportDonneUneColonneVarQuiSeReimporteSansRienChanger() throws Exception {
        modifierVariante(skuPetit, saisie(puissance, "1,5"), "ADMIN").andExpect(status().isOk());

        String csv = mockMvc.perform(get("/api/admin/produits/export.csv").with(JwtEquipe.pour(jdbc, "ADMIN")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String entete = csv.lines().findFirst().orElseThrow().replace("﻿", "");
        assertThat(entete).contains("var_puissance_cv");
        String ligne = csv.lines().filter(l -> l.contains("\"" + skuPetit + "\"")).findFirst().orElseThrow();

        JsonNode rapport = envoyer("/api/admin/produits/import/apercu", entete + "\n" + ligne + "\n", null);
        assertThat(rapport.get("inchangees").asInt()).isEqualTo(1);
    }

    // ------------------------------------------------------------------------------------------ classe de livraison

    private ResultActions action(String nom) throws Exception {
        return mockMvc.perform(post("/api/admin/produits/{id}/" + nom, produit.getId()).with(JwtEquipe.pour(jdbc, "ADMIN")));
    }

    @Test
    void sansClasseDeLivraisonUnProduitNeSePubliePasEtUneFoisPublieNeLaPerdPas() throws Exception {
        action("masquer").andExpect(status().isOk());
        jdbc.sql("update produit set classe_livraison = null where id = :i").param("i", produit.getId()).update();
        action("publier").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PUBLICATION_INCOMPLETE"))
                .andExpect(jsonPath("$.detail", org.hamcrest.Matchers.containsString("classe de livraison")));

        // Une seule variante sur deux renseignée : toujours impossible
        modifierVariante(skuPetit, "{\"classeLivraison\": \"VOLUMINEUX\"}", "ADMIN").andExpect(status().isOk());
        action("publier").andExpect(status().isUnprocessableContent());
        modifierVariante(skuGrand, "{\"classeLivraison\": \"Très volumineux\"}", "ADMIN").andExpect(status().isOk());
        action("publier").andExpect(status().isOk())
                .andExpect(jsonPath("$.variantes[1].classeLivraison").value("TRES_VOLUMINEUX"));

        modifierVariante(skuGrand, "{\"classeLivraison\": null}", "ADMIN").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("CLASSE_LIVRAISON_REQUISE"));
    }

    @Test
    void lImportPorteLaClasseDuProduitEtCelleDeLaVariante() throws Exception {
        JsonNode rapport = importer("sku;produit_slug;classe_livraison;variante_classe_livraison\n"
                + skuPetit + ";" + produit.getSlug() + ";moyen;\n"
                + skuGrand + ";" + produit.getSlug() + ";moyen;VOLUMINEUX\n");

        assertThat(rapport.get("erreurs").asInt()).isZero();
        assertThat(jdbc.sql("select classe_livraison from produit where id = :i").param("i", produit.getId())
                .query(String.class).single()).isEqualTo("MOYEN");
        assertThat(jdbc.sql("select classe_livraison from variante_produit where sku = :s").param("s", skuGrand)
                .query(String.class).single()).isEqualTo("VOLUMINEUX");

        assertThat(importer("sku;produit_slug;classe_livraison\n" + skuPetit + ";" + produit.getSlug() + ";enorme\n")
                .get("erreurs").asInt()).isEqualTo(1);
    }
}
