package sn.boutique.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;
import sn.boutique.catalogue.modele.Categorie;
import sn.boutique.catalogue.modele.Marque;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.catalogue.modele.TypeCaracteristique;
import sn.boutique.support.JwtEquipe;
import sn.boutique.support.NumerosCommandeDeTest;
import tools.jackson.databind.JsonNode;

/**
 * Import et export CSV du catalogue (6c) : aperçu sans écriture, idempotence, SKU figé, colonnes inconnues (donc aucune
 * URL d'image), prix réservé à l'administration, caractéristiques typées, limites et injection de formules.
 */
class ImportCatalogueTest extends CatalogueTestBase {


    @Autowired
    JdbcClient jdbc;

    private Categorie splits;
    private Marque marque;

    @BeforeEach
    void preparer() {
        splits = categorie("Splits import", null, 0, true);
        marque = marque("Haier import");
        definition(splits, "volume_l", "Volume utile", TypeCaracteristique.NOMBRE, "Mémoire", 1, "L", true);
    }

    // ------------------------------------------------------------------------------------------ aides

    private static String jeton() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private ResultActions envoyer(String route, String csv, String role, String empreinte) throws Exception {
        return envoyer(route, csv, role, empreinte, false);
    }

    private ResultActions envoyer(String route, String csv, String role, String empreinte, boolean reauthentifie) throws Exception {
        var requete = multipart(route)
                .file(new MockMultipartFile("fichier", "catalogue.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)))
                .with(reauthentifie ? JwtEquipe.avecReauthentification(jdbc, role) : JwtEquipe.pour(jdbc, role));
        if (empreinte != null) {
            requete.param("empreinte", empreinte);
        }
        return mockMvc.perform(requete);
    }

    private JsonNode apercu(String csv, String role) throws Exception {
        return corps(envoyer("/api/admin/produits/import/apercu", csv, role, null).andExpect(status().isOk()));
    }

    /** Aperçu puis application, avec une fenêtre de code TOTP ouverte (les tests de la règle l'omettent exprès). */
    private JsonNode appliquer(String csv, String role) throws Exception {
        String empreinte = apercu(csv, role).get("empreinte").asString();
        return corps(envoyer("/api/admin/produits/import/appliquer", csv, role, empreinte, true).andExpect(status().isOk()));
    }

    private ResultActions appliquerSansCode(String csv, String role) throws Exception {
        String empreinte = apercu(csv, role).get("empreinte").asString();
        return envoyer("/api/admin/produits/import/appliquer", csv, role, empreinte, false);
    }

    private String nouveau(String slug, String sku) {
        return "sku;produit_slug;nom;marque;categorie;libelle_variante;prix;variante_active\n"
                + sku + ";" + slug + ";Frostline " + slug + ";" + marque.getSlug() + ";" + splits.getSlug() + ";8 L;389000;oui\n";
    }

    private long compter(String table) {
        return jdbc.sql("select count(*) from " + table).query(Long.class).single();
    }

    // ------------------------------------------------------------------------------------------ aperçu et application

    @Test
    void apercuNEcritRienPuisApplicationCreeUnBrouillonEtRejouerNeChangeRien() throws Exception {
        String slug = "import-" + jeton();
        String sku = "IMP-" + jeton();
        String csv = nouveau(slug, sku);
        long avant = compter("produit");

        JsonNode vu = apercu(csv, "ADMIN");
        assertThat(vu.get("applique").asBoolean()).isFalse();
        assertThat(vu.get("creees").asInt()).isEqualTo(1);
        assertThat(compter("produit")).isEqualTo(avant);

        JsonNode fait = appliquer(csv, "ADMIN");
        assertThat(fait.get("creees").asInt()).isEqualTo(1);
        assertThat(compter("produit")).isEqualTo(avant + 1);
        assertThat(jdbc.sql("select actif from produit where slug = :s").param("s", slug).query(Boolean.class).single()).isFalse();
        assertThat(jdbc.sql("select stock from variante_produit where sku = :s").param("s", sku).query(Integer.class).single()).isZero();

        JsonNode rejoue = appliquer(csv, "ADMIN");
        assertThat(rejoue.get("creees").asInt()).isZero();
        assertThat(rejoue.get("modifiees").asInt()).isZero();
        assertThat(rejoue.get("inchangees").asInt()).isEqualTo(1);
        assertThat(compter("produit")).isEqualTo(avant + 1);
    }

    @Test
    void unFichierDifferentDeLApercuEstRefuse() throws Exception {
        String empreinte = apercu(nouveau("import-" + jeton(), "IMP-" + jeton()), "ADMIN").get("empreinte").asString();
        envoyer("/api/admin/produits/import/appliquer", nouveau("import-" + jeton(), "IMP-" + jeton()), "ADMIN", empreinte, true)
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void uneLigneEnErreurNEmpecchePasLesAutres() throws Exception {
        String bon = "import-" + jeton();
        String csv = nouveau(bon, "IMP-" + jeton()) + "IMP-" + jeton() + ";import-" + jeton() + ";Sans marque;;;8 L;1000;oui\n";
        JsonNode rapport = appliquer(csv, "ADMIN");
        assertThat(rapport.get("creees").asInt()).isEqualTo(1);
        assertThat(rapport.get("erreurs").asInt()).isEqualTo(1);
        assertThat(rapport.get("details").get(1).get("code").asString()).isEqualTo("PRODUIT_INCOMPLET");
        assertThat(compter("produit where slug = '" + bon + "'")).isEqualTo(1);
    }

    @Test
    void unPrixNegatifOuUnPrixBarreInferieurSontRefuses() throws Exception {
        String csv = "sku;produit_slug;nom;marque;categorie;libelle_variante;prix;prix_barre\n"
                + "IMP-" + jeton() + ";import-" + jeton() + ";A;" + marque.getSlug() + ";" + splits.getSlug() + ";8 L;-5;\n"
                + "IMP-" + jeton() + ";import-" + jeton() + ";B;" + marque.getSlug() + ";" + splits.getSlug() + ";8 L;1000;900\n";
        JsonNode rapport = apercu(csv, "ADMIN");
        assertThat(rapport.get("erreurs").asInt()).isEqualTo(2);
        assertThat(rapport.get("details").get(0).get("code").asString()).isEqualTo("VALEUR_INVALIDE");
        assertThat(rapport.get("details").get(1).get("code").asString()).isEqualTo("PRIX_BARRE_INVALIDE");
    }

    // ------------------------------------------------------------------------------------------ colonnes et sécurité

    @Test
    void uneColonneInconnueEstRefuseeDontUneUrlDImage() throws Exception {
        String csv = "sku;produit_slug;image_url\nIMP-" + jeton() + ";import-" + jeton() + ";http://127.0.0.1/secret.png\n";
        envoyer("/api/admin/produits/import/apercu", csv, "ADMIN", null).andExpect(status().isUnprocessableEntity());
    }

    @Test
    void leStockEtLaPublicationDuFichierSontIgnoresAvecAvertissement() throws Exception {
        String slug = "import-" + jeton();
        String sku = "IMP-" + jeton();
        String csv = "sku;produit_slug;nom;marque;categorie;libelle_variante;prix;stock;publie\n" + sku + ";" + slug + ";Z;"
                + marque.getSlug() + ";" + splits.getSlug() + ";8 L;1000;999;oui\n";
        JsonNode rapport = appliquer(csv, "ADMIN");
        assertThat(rapport.get("avertissements").toString()).contains("stock");
        assertThat(jdbc.sql("select stock from variante_produit where sku = :s").param("s", sku).query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("select actif from produit where slug = :s").param("s", slug).query(Boolean.class).single()).isFalse();
    }

    @Test
    void laGestionDuStockNePeutNiCreerUneVarianteNiChangerUnPrix() throws Exception {
        Produit existant = produit("Frostline import", marque, splits, p -> p.ajouterVariante("IMP-" + jeton(), "8 L", 389_000, 5));
        String slug = jdbc.sql("select slug from produit where id = :i").param("i", existant.getId()).query(String.class).single();
        String sku = jdbc.sql("select sku from variante_produit where produit_id = :i").param("i", existant.getId())
                .query(String.class).single();

        String prix = "sku;produit_slug;prix\n" + sku + ";" + slug + ";1\n";
        JsonNode refus = apercu(prix, "GESTIONNAIRE_STOCK");
        assertThat(refus.get("details").get(0).get("code").asString()).isEqualTo("ACCES_REFUSE");

        String creation = "sku;produit_slug;libelle_variante;prix\nIMP-" + jeton() + ";" + slug + ";16 L;500000\n";
        assertThat(apercu(creation, "GESTIONNAIRE_STOCK").get("details").get(0).get("code").asString()).isEqualTo("ACCES_REFUSE");

        String texte = "sku;produit_slug;description_courte\n" + sku + ";" + slug + ";Mise à jour du texte\n";
        JsonNode accepte = appliquer(texte, "GESTIONNAIRE_STOCK");
        assertThat(accepte.get("modifiees").asInt()).isEqualTo(1);
        assertThat(jdbc.sql("select prix from variante_produit where sku = :s").param("s", sku).query(Long.class).single())
                .isEqualTo(389_000L);
    }

    @Test
    void lePrixSeModifieParLAdministrationEtLaDescriptionLongueEstNettoyee() throws Exception {
        Produit existant = produit("Frostline import", marque, splits, p -> p.ajouterVariante("IMP-" + jeton(), "8 L", 389_000, 5));
        String slug = jdbc.sql("select slug from produit where id = :i").param("i", existant.getId()).query(String.class).single();
        String sku = jdbc.sql("select sku from variante_produit where produit_id = :i").param("i", existant.getId())
                .query(String.class).single();
        String csv = "sku;produit_slug;prix;description_longue\n" + sku + ";" + slug
                + ";350000;\"<p>Bon <b>PC</b></p><script>alert(1)</script><img src=x onerror=alert(2)>\"\n";
        JsonNode rapport = appliquer(csv, "ADMIN");
        assertThat(rapport.get("modifiees").asInt()).isEqualTo(1);
        assertThat(jdbc.sql("select prix from variante_produit where sku = :s").param("s", sku).query(Long.class).single())
                .isEqualTo(350_000L);
        String html = jdbc.sql("select description_longue from produit where slug = :s").param("s", slug).query(String.class).single();
        assertThat(html).contains("<b>PC</b>").doesNotContain("script").doesNotContain("onerror");
    }

    // ------------------------------------------------------------------------------------------ code TOTP à l'application

    private Produit produitExistant() {
        // Deux variantes actives : désactiver la première reste permis, donc c'est bien le code qui est en jeu
        return produit("Frostline import", marque, splits, p -> {
            p.ajouterVariante("IMP-" + jeton(), "8 L", 389_000, 5);
            p.ajouterVariante("IMP-" + jeton(), "16 L", 449_000, 5);
        });
    }

    private String slugDe(Produit produit) {
        return jdbc.sql("select slug from produit where id = :i").param("i", produit.getId()).query(String.class).single();
    }

    private String skuDe(Produit produit) {
        return jdbc.sql("select sku from variante_produit where produit_id = :i order by id limit 1").param("i", produit.getId())
                .query(String.class).single();
    }

    @Test
    void unImportDePrixExigeLeCodeTotpALApplicationMaisPasALApercu() throws Exception {
        String slug = "import-" + jeton();
        String sku = "IMP-" + jeton();
        long avant = compter("produit");

        // L'aperçu n'en demande jamais ; l'application sans code est refusée avant toute écriture
        appliquerSansCode(nouveau(slug, sku), "ADMIN").andExpect(status().isForbidden())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code")
                        .value("REAUTHENTIFICATION_REQUISE"));
        assertThat(compter("produit")).isEqualTo(avant);

        // Avec une fenêtre de code ouverte, l'import passe
        assertThat(appliquer(nouveau(slug, sku), "ADMIN").get("creees").asInt()).isEqualTo(1);
    }

    @Test
    void changerUnPrixUnPrixBarreOuLActivationExigeLeCode() throws Exception {
        Produit existant = produitExistant();
        String slug = slugDe(existant);
        String sku = skuDe(existant);
        for (String[] c : new String[][] {{"prix", "350000"}, {"prix_barre", "500000"}, {"variante_active", "non"}}) {
            String csv = "sku;produit_slug;" + c[0] + "\n" + sku + ";" + slug + ";" + c[1] + "\n";
            appliquerSansCode(csv, "ADMIN").andExpect(status().isForbidden());
        }
        assertThat(jdbc.sql("select prix from variante_produit where sku = :s").param("s", sku).query(Long.class).single())
                .isEqualTo(389_000L);
    }

    @Test
    void unImportDeTextesDeCaracteristiquesEtDeGtinNeDemandePasDeCode() throws Exception {
        Produit existant = produitExistant();
        String slug = slugDe(existant);
        String sku = skuDe(existant);
        String csv = "sku;produit_slug;description_courte;gtin;mpn;car_volume_l\n" + sku + ";" + slug
                + ";Texte à jour;12345678;FA507;16\n";
        JsonNode reponse = corps(appliquerSansCode(csv, "ADMIN").andExpect(status().isOk()));
        assertThat(reponse.get("modifiees").asInt()).isEqualTo(1);

        // Un prix identique à l'actuel n'est pas un changement : pas de code non plus
        String memePrix = "sku;produit_slug;prix\n" + sku + ";" + slug + ";389000\n";
        appliquerSansCode(memePrix, "ADMIN").andExpect(status().isOk());
    }

    // ------------------------------------------------------------------------------------------ SKU figé

    @Test
    void unSkuJamaisCommandeNiPublieSeRenommeMaisPasUnSkuCommande() throws Exception {
        Produit existant = produit("Frostline import", marque, splits, p -> {
            p.setActif(false);
            p.ajouterVariante("IMP-" + jeton(), "8 L", 389_000, 5);
            p.ajouterVariante("IMP-" + jeton(), "16 L", 449_000, 5);
        });
        String slug = jdbc.sql("select slug from produit where id = :i").param("i", existant.getId()).query(String.class).single();
        var skus = jdbc.sql("select sku from variante_produit where produit_id = :i order by id").param("i", existant.getId())
                .query(String.class).list();
        long commandeId = commanderVariante(skus.get(1));

        String nouveauLibre = "NEUF-" + jeton();
        String nouveauFige = "NEUF-" + jeton();
        String csv = "sku;ancien_sku;produit_slug\n" + nouveauLibre + ";" + skus.get(0) + ";" + slug + "\n"
                + nouveauFige + ";" + skus.get(1) + ";" + slug + "\n";
        JsonNode rapport = appliquer(csv, "ADMIN");
        assertThat(rapport.get("details").get(0).get("statut").asString()).isEqualTo("MODIFIE");
        assertThat(rapport.get("details").get(1).get("statut").asString()).isEqualTo("ERREUR");
        assertThat(rapport.get("details").get(1).get("code").asString()).isEqualTo("SKU_FIGE");
        assertThat(compter("variante_produit where sku = '" + nouveauLibre + "'")).isEqualTo(1);
        assertThat(compter("variante_produit where sku = '" + skus.get(1) + "'")).isEqualTo(1);
        assertThat(commandeId).isPositive();
    }

    /** Insère une commande avec une ligne sur la variante : son SKU devient figé. */
    private long commanderVariante(String sku) {
        String numero = NumerosCommandeDeTest.suivant();
        jdbc.sql("""
                insert into commande (numero, email_client, telephone_client, nom_client,
                    livraison_nom_complet, livraison_telephone, livraison_ville, livraison_quartier,
                    livraison_adresse_ligne, livraison_point_de_repere, mode_livraison, sous_total, frais_livraison,
                    remise, total, mode_paiement, statut, empreinte_jeton_suivi)
                values (:numero, 'a@exemple.sn', '+221771234567', 'Awa Diop', 'Awa Diop', '+221771234567', 'Dakar',
                    'Plateau', 'Rue 10', 'Près du marché', 'RETRAIT_MAGASIN', 10000, 0, 0, 10000, 'A_LA_LIVRAISON',
                    'LIVREE', :empreinte)""")
                .param("numero", numero).param("empreinte", NumerosCommandeDeTest.empreinte(numero)).update();
        long commandeId = jdbc.sql("select id from commande where numero = :n").param("n", numero).query(Long.class).single();
        long varianteId = jdbc.sql("select id from variante_produit where sku = :s").param("s", sku).query(Long.class).single();
        jdbc.sql("delete from ligne_commande where commande_id = :c").param("c", commandeId).update();
        jdbc.sql("insert into ligne_commande (commande_id, variante_id, nom_produit, sku, libelle_variante, prix_unitaire,"
                + " quantite, total_ligne) values (:c, :v, 'Frostline', :s, '8 L', 10000, 1, 10000)")
                .param("c", commandeId).param("v", varianteId).param("s", sku).update();
        return commandeId;
    }

    @Test
    void unSkuQuiAppartientAUnAutreProduitEstRefuse() throws Exception {
        Produit un = produit("Un import", marque, splits, p -> p.ajouterVariante("IMP-" + jeton(), "8 L", 1000, 1));
        Produit deux = produit("Deux import", marque, splits, p -> p.ajouterVariante("IMP-" + jeton(), "8 L", 1000, 1));
        String slugDeux = jdbc.sql("select slug from produit where id = :i").param("i", deux.getId()).query(String.class).single();
        String skuUn = jdbc.sql("select sku from variante_produit where produit_id = :i").param("i", un.getId())
                .query(String.class).single();
        JsonNode rapport = apercu("sku;produit_slug;libelle_variante\n" + skuUn + ";" + slugDeux + ";X\n", "ADMIN");
        assertThat(rapport.get("details").get(0).get("code").asString()).isEqualTo("SKU_AUTRE_PRODUIT");
    }

    // ------------------------------------------------------------------------------------------ caractéristiques

    @Test
    void lesColonnesDeCaracteristiquesSontValideesSelonLeType() throws Exception {
        String mauvais = nouveau("import-" + jeton(), "IMP-" + jeton()).replace("variante_active\n", "variante_active;car_volume_l\n")
                .replace(";oui\n", ";oui;beaucoup\n");
        assertThat(apercu(mauvais, "ADMIN").get("details").get(0).get("code").asString()).isEqualTo("CARACTERISTIQUE_INVALIDE");

        String slug = "import-" + jeton();
        String bon = nouveau(slug, "IMP-" + jeton()).replace("variante_active\n", "variante_active;car_volume_l\n")
                .replace(";oui\n", ";oui;16\n");
        appliquer(bon, "ADMIN");
        assertThat(jdbc.sql("""
                select v.valeur_nombre from valeur_caracteristique v join produit p on p.id = v.produit_id
                where p.slug = :s""").param("s", slug).query(java.math.BigDecimal.class).single())
                .isEqualByComparingTo("16");

        String inconnue = nouveau("import-" + jeton(), "IMP-" + jeton()).replace("variante_active\n", "variante_active;car_inconnue\n")
                .replace(";oui\n", ";oui;1\n");
        assertThat(apercu(inconnue, "ADMIN").get("details").get(0).get("code").asString()).isEqualTo("CARACTERISTIQUE_INCONNUE");
    }

    // ------------------------------------------------------------------------------------------ limites

    @Test
    void unFichierTropVolumineuxEstRefuse() throws Exception {
        String enorme = "sku;produit_slug\n" + "x".repeat(6 * 1024 * 1024);
        envoyer("/api/admin/produits/import/apercu", enorme, "ADMIN", null).andExpect(status().is4xxClientError());
    }

    @Test
    void unFichierBinaireOuSansEnteteEstRefuse() throws Exception {
        envoyer("/api/admin/produits/import/apercu", "sku;produit_slug\u0000\u0001", "ADMIN", null)
                .andExpect(status().isUnprocessableEntity());
        envoyer("/api/admin/produits/import/apercu", "   \n\n", "ADMIN", null).andExpect(status().isUnprocessableEntity());
    }

    // ------------------------------------------------------------------------------------------ installation (V63)

    private String prestationCsv(long prix) {
        String code = ("INST-" + jeton()).toUpperCase();
        jdbc.sql("insert into prestation (code, nom, prix) values (:c, :n, :p)").param("c", code)
                .param("n", "Installation " + prix).param("p", prix).update();
        return code;
    }

    private String installationDe(String sku) {
        return jdbc.sql("""
                select case when v.sans_installation then 'AUCUNE' when v.prestation_id is null then 'PRODUIT' else p.code end
                  from variante_produit v left join prestation p on p.id = v.prestation_id where v.sku = :s""")
                .param("s", sku).query(String.class).single();
    }

    @Test
    void lesColonnesPrestationReglentLInstallationDuProduitEtDeLaVarianteEtLExportSeRecharge() throws Exception {
        String p15 = prestationCsv(45_000);
        String p25 = prestationCsv(60_000);
        Produit existant = produitExistant();
        String slug = slugDe(existant);
        List<String> skus = jdbc.sql("select sku from variante_produit where produit_id = :i order by id")
                .param("i", existant.getId()).query(String.class).list();
        String entete = "sku;produit_slug;prestation;variante_prestation\n";
        // Vide = inchangé ; le code d'une prestation, « AUCUNE » et « PRODUIT » sans tenir compte de la casse
        String csv = entete + skus.get(0) + ";" + slug + ";" + p15 + ";\n" + skus.get(1) + ";" + slug + ";" + p15 + ";"
                + p25.toLowerCase() + "\n";

        JsonNode vu = apercu(csv, "ADMIN");
        assertThat(vu.get("details").get(0).get("changements").toString()).contains("produit.prestation").contains(p15);
        assertThat(vu.get("details").get(1).get("changements").toString()).contains("variante_prestation").contains(p25);
        assertThat(installationDe(skus.get(1))).as("l'aperçu n'écrit rien").isEqualTo("PRODUIT");

        appliquerSansCode(csv, "ADMIN").andExpect(status().isForbidden()); // ce que paie le client : code exigé
        assertThat(appliquer(csv, "ADMIN").get("modifiees").asInt()).isEqualTo(2);
        assertThat(jdbc.sql("select p.code from produit pr join prestation p on p.id = pr.prestation_id where pr.slug = :s")
                .param("s", slug).query(String.class).single()).isEqualTo(p15);
        assertThat(installationDe(skus.get(0))).isEqualTo("PRODUIT");
        assertThat(installationDe(skus.get(1))).isEqualTo(p25);
        long id = jdbc.sql("select id from variante_produit where sku = :s").param("s", skus.get(1)).query(Long.class).single();
        assertThat(jdbc.sql("""
                select avant::text || ' => ' || apres::text from journal_administration
                 where action = 'VARIANTE_INSTALLATION_MODIFIEE' and entite_id = :e order by id desc limit 1""")
                .param("e", String.valueOf(id)).query(String.class).single()).contains("PRODUIT").contains(p25);

        // L'ancien format, sans les deux colonnes, ne touche pas à l'installation
        appliquer("sku;produit_slug;description_courte\n" + skus.get(1) + ";" + slug + ";Texte à jour\n", "ADMIN");
        assertThat(installationDe(skus.get(1))).isEqualTo(p25);

        appliquer(entete + skus.get(1) + ";" + slug + ";;aucune\n", "ADMIN");
        assertThat(installationDe(skus.get(1))).isEqualTo("AUCUNE");

        // L'export porte les deux colonnes et se réimporte sans rien changer
        String export = mockMvc.perform(get("/api/admin/produits/export.csv").with(JwtEquipe.pour(jdbc, "ADMIN")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String enteteExport = export.lines().findFirst().orElseThrow().replace("\uFEFF", "");
        assertThat(enteteExport).contains(";prestation;variante_prestation;");
        String lignes = export.lines().filter(l -> l.contains("\"" + skus.get(0) + "\"") || l.contains("\"" + skus.get(1) + "\""))
                .reduce("", (x, y) -> x + y + "\n");
        assertThat(lignes).contains("\"" + p15 + "\"").contains("\"PRODUIT\"").contains("\"AUCUNE\"");
        JsonNode relu = apercu(enteteExport + "\n" + lignes, "ADMIN");
        assertThat(relu.get("inchangees").asInt()).isEqualTo(2);

        appliquer(entete + skus.get(1) + ";" + slug + ";;Produit\n", "ADMIN");
        assertThat(installationDe(skus.get(1))).isEqualTo("PRODUIT");
    }

    @Test
    void unCodeInconnuUneInstallationObligatoireOuLaGestionDuStockSontRefusesLigneParLigne() throws Exception {
        String p15 = prestationCsv(45_000);
        String p25 = prestationCsv(60_000);
        Produit existant = produitExistant();
        String slug = slugDe(existant);
        List<String> skus = jdbc.sql("select sku from variante_produit where produit_id = :i order by id")
                .param("i", existant.getId()).query(String.class).list();
        jdbc.sql("update produit set prestation_id = (select id from prestation where code = :c) where id = :i")
                .param("c", p15).param("i", existant.getId()).update();
        String entete = "sku;produit_slug;variante_prestation\n";

        JsonNode inconnu = apercu(entete + skus.get(0) + ";" + slug + ";INST-INEXISTANTE\n" + skus.get(1) + ";" + slug + ";"
                + p25 + "\n", "ADMIN");
        assertThat(inconnu.get("details").get(0).get("code").asString()).isEqualTo("PRESTATION_INCONNUE");
        assertThat(inconnu.get("details").get(1).get("statut").asString()).isEqualTo("MODIFIE");

        // La gestion du stock ne change pas l'installation ; la même valeur reste permise
        JsonNode refus = apercu(entete + skus.get(1) + ";" + slug + ";" + p25 + "\n", "GESTIONNAIRE_STOCK");
        assertThat(refus.get("details").get(0).get("code").asString()).isEqualTo("ACCES_REFUSE");
        JsonNode refusProduit = apercu("sku;produit_slug;prestation\n" + skus.get(1) + ";" + slug + ";AUCUNE\n",
                "GESTIONNAIRE_STOCK");
        assertThat(refusProduit.get("details").get(0).get("code").asString()).isEqualTo("ACCES_REFUSE");
        JsonNode memeValeur = apercu("sku;produit_slug;prestation;variante_prestation\n" + skus.get(1) + ";" + slug + ";" + p15
                + ";produit\n", "GESTIONNAIRE_STOCK");
        assertThat(memeValeur.get("details").get(0).get("statut").asString()).isEqualTo("INCHANGE");

        // Installation obligatoire : jamais une variante sans installation, ni un produit sans prestation
        jdbc.sql("update produit set installation_obligatoire = true where id = :i").param("i", existant.getId()).update();
        JsonNode obligatoire = apercu(entete + skus.get(1) + ";" + slug + ";AUCUNE\n", "ADMIN");
        assertThat(obligatoire.get("details").get(0).get("code").asString()).isEqualTo("INSTALLATION_OBLIGATOIRE_SANS_PRESTATION");
        JsonNode sansPrestation = apercu("sku;produit_slug;prestation\n" + skus.get(1) + ";" + slug + ";AUCUNE\n", "ADMIN");
        assertThat(sansPrestation.get("details").get(0).get("code").asString()).isEqualTo("INSTALLATION_OBLIGATOIRE_SANS_PRESTATION");
        assertThat(installationDe(skus.get(1))).isEqualTo("PRODUIT");
    }

    // ------------------------------------------------------------------------------------------ export

    @Test
    void lExportNeutraliseLesFormulesEtSeRecharge() throws Exception {
        Produit existant = produit("=HYPERLINK(\"http://x\")", marque, splits, p -> p.ajouterVariante("IMP-" + jeton(), "8 L", 1000, 1));
        String slug = jdbc.sql("select slug from produit where id = :i").param("i", existant.getId()).query(String.class).single();
        String sku = jdbc.sql("select sku from variante_produit where produit_id = :i").param("i", existant.getId())
                .query(String.class).single();

        String csv = mockMvc.perform(get("/api/admin/produits/export.csv").with(JwtEquipe.pour(jdbc, "GESTIONNAIRE_STOCK")))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(csv).startsWith("﻿").contains("\"'=HYPERLINK(");
        assertThat(csv).doesNotContain(";\"=HYPERLINK");

        // Le fichier exporté se réimporte sans rien changer pour ce produit
        String entete = csv.lines().findFirst().orElseThrow();
        String ligne = csv.lines().filter(l -> l.contains("\"" + sku + "\"")).findFirst().orElseThrow();
        JsonNode rapport = apercu(entete.replace("﻿", "") + "\n" + ligne + "\n", "ADMIN");
        assertThat(rapport.get("details").get(0).get("statut").asString()).isEqualTo("INCHANGE");
        assertThat(slug).isNotBlank();
    }

    @Test
    void unEnvoiSansFichierRenvoie400() throws Exception {
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/admin/produits/import/apercu")
                .with(JwtEquipe.pour(jdbc, "ADMIN"))).andExpect(status().isBadRequest());
    }

    @Test
    void lImportEtLExportSontInterditsAuServiceClient() throws Exception {
        envoyer("/api/admin/produits/import/apercu", "sku;produit_slug\n", "SERVICE_CLIENT", null).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/produits/export.csv").with(JwtEquipe.pour(jdbc, "SERVICE_CLIENT")))
                .andExpect(status().isForbidden());
    }
}
