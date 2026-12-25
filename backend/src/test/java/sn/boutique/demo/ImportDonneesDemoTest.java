package sn.boutique.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.TestcontainersConfiguration;
import sn.boutique.catalogue.depot.ProduitDepot;
import sn.boutique.catalogue.modele.MediaProduit;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.compte.depot.UtilisateurDepot;
import sn.boutique.compte.modele.Role;
import sn.boutique.compte.modele.Utilisateur;
import sn.boutique.contenu.depot.ParametresSiteDepot;

/**
 * Le profil « demo » charge le catalogue au démarrage (ChargeurDonneesDemo) ; ces tests vérifient
 * le résultat, l'idempotence et la cohérence des données.
 */
@SpringBootTest(properties = {"boutique.demo.admin-email=admin@exemple.sn", "boutique.demo.admin-mot-de-passe=MotDePasseDemo-2026",
        "boutique.demo.client-mot-de-passe=MotDePasseClient-2026",
        "boutique.demo.technicien-mot-de-passe=MotDePasseTechnicien-2026",
        "boutique.second-facteur.secret-fixe-demo-technicien=JBSWY3DPEHPK3PXP"})
@ActiveProfiles({"dev", "demo"})
@Import(TestcontainersConfiguration.class)
class ImportDonneesDemoTest {

    private static final Path IMAGES_FRONTEND = Path.of("..", "frontend", "public");

    @Autowired
    private ImportDonneesDemo importDonneesDemo;

    @Autowired
    private ProduitDepot produitDepot;

    @Autowired
    private UtilisateurDepot utilisateurDepot;

    @Autowired
    private ParametresSiteDepot parametresDepot;

    @Autowired
    private PasswordEncoder encodeur;

    @Autowired
    private EntityManager em;

    @Autowired
    private org.springframework.jdbc.core.simple.JdbcClient jdbc;

    @Autowired
    private CommandesDemoClient commandesDemoClient;

    @Test
    void leClientDeDemonstrationADesCommandesDontUneLivreeEtFacturee() {
        Long clientId = utilisateurDepot.trouverParEmail("client@exemple.sn").orElseThrow().getId();

        var statuts = jdbc.sql("select statut from commande where utilisateur_id = :u order by id")
                .param("u", clientId).query(String.class).list();
        assertThat(statuts).containsExactly("LIVREE", "CONFIRMEE", "EN_ATTENTE_CONFIRMATION");
        assertThat(jdbc.sql("select count(*) from facture f join commande c on c.id = f.commande_id "
                + "where c.utilisateur_id = :u").param("u", clientId).query(Long.class).single()).isEqualTo(1);

        // Idempotent : un second passage ne crée rien
        commandesDemoClient.creer();
        assertThat(jdbc.sql("select count(*) from commande where utilisateur_id = :u").param("u", clientId)
                .query(Long.class).single()).isEqualTo(3);
    }

    @Test
    void unSecondChargementNeCreeRien() {
        long produitsAvant = produitDepot.count();

        ImportDonneesDemo.Bilan bilan = importDonneesDemo.charger();

        assertThat(bilan.rienCree()).as("bilan %s", bilan).isTrue();
        assertThat(produitDepot.count()).isEqualTo(produitsAvant);
    }

    private String installation(String sku) {
        return jdbc.sql("""
                select case when v.sans_installation then 'AUCUNE' when v.prestation_id is null then 'PRODUIT' else p.code end
                  from variante_produit v left join prestation p on p.id = v.prestation_id where v.sku = :s""")
                .param("s", sku).query(String.class).single();
    }

    private void regler(String sku, String code) {
        jdbc.sql("""
                update variante_produit set sans_installation = false,
                       prestation_id = (select id from prestation where code = :c) where sku = :s""")
                .param("c", code, java.sql.Types.VARCHAR).param("s", sku).update();
    }

    @Test
    void chaqueSplitSInstalleAuPrixDeSaPuissanceEtLe3CvNEstPasInstalleEnLigne() {
        assertThat(installation("SAM-WF-15CV")).isEqualTo("PRODUIT");
        assertThat(installation("SAM-WF-2CV")).isEqualTo("INST-SPLIT-25");
        assertThat(installation("SAM-WF-25CV")).isEqualTo("INST-SPLIT-25");
        assertThat(installation("LG-DI-15CV")).as("le pack de démonstration l'installe en 1,5 CV").isEqualTo("PRODUIT");
        assertThat(installation("LG-DI-2CV")).isEqualTo("INST-SPLIT-25");
        assertThat(installation("GRE-FA-1CV")).isEqualTo("INST-SPLIT-15");
        assertThat(installation("GRE-FA-25CV")).isEqualTo("INST-SPLIT-25");
        assertThat(installation("GRE-FA-3CV")).isEqualTo("AUCUNE");
        assertThat(jdbc.sql("select coalesce(puissance_cv_min, 0) || '-' || puissance_cv_max from prestation where code = 'INST-SPLIT-25'")
                .query(String.class).single()).isEqualTo("2.0-2.5");
        assertThat(jdbc.sql("select count(*) from correction_demo where code = :c")
                .param("c", ImportDonneesDemo.CORRECTION_INSTALLATION_PAR_PUISSANCE).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void laCorrectionDUneBaseDejaChargeeNeSAppliqueQuUneFoisEtNEcraseJamaisUnChoixDeLAdministration() {
        Long varianteChoisie = jdbc.sql("select id from variante_produit where sku = 'SAM-WF-2CV'").query(Long.class).single();
        try {
            // Base chargée par une version précédente : aucun réglage par variante, correction jamais passée
            jdbc.sql("delete from correction_demo where code = :c")
                    .param("c", ImportDonneesDemo.CORRECTION_INSTALLATION_PAR_PUISSANCE).update();
            regler("LG-DI-2CV", null);
            // L'administration a choisi « celle du produit » pour le Samsung 2 CV (écran ou CSV : toujours au journal)
            regler("SAM-WF-2CV", null);
            jdbc.sql("""
                    insert into journal_administration (date_action, utilisateur_email, role, action, entite_type, entite_id,
                                                        avant, apres)
                    values (now(), 'admin@exemple.sn', 'ADMIN', 'VARIANTE_INSTALLATION_MODIFIEE', 'VarianteProduit', :e,
                            '{"installation":"INST-SPLIT-25"}'::jsonb, '{"installation":"PRODUIT"}'::jsonb)""")
                    .param("e", String.valueOf(varianteChoisie)).update();

            importDonneesDemo.charger();
            assertThat(installation("LG-DI-2CV")).isEqualTo("INST-SPLIT-25");
            assertThat(installation("SAM-WF-2CV")).as("choix de l'administration conservé").isEqualTo("PRODUIT");

            // Démarrages suivants : plus rien n'est corrigé, même une variante revenue à « celle du produit »
            regler("LG-DI-2CV", null);
            assertThat(importDonneesDemo.charger().rienCree()).isTrue();
            assertThat(installation("LG-DI-2CV")).isEqualTo("PRODUIT");
        } finally {
            // Le journal est immuable (trigger) : sa ligne reste, comme pour toute action réelle
            regler("LG-DI-2CV", "INST-SPLIT-25");
            regler("SAM-WF-2CV", "INST-SPLIT-25");
        }
    }

    @Test
    @Transactional
    void chaqueProduitEstCompletEtSesAgregatsSontCalcules() {
        List<Produit> produits = produitDepot.findAll();

        assertThat(produits).hasSizeGreaterThanOrEqualTo(30);
        assertThat(produits).allSatisfy(produit -> {
            assertThat(produit.getVariantes()).as(produit.getSlug()).isNotEmpty();
            assertThat(produit.getMedias()).as(produit.getSlug())
                    .filteredOn(MediaProduit::isPrincipal).hasSize(1);
            assertThat(produit.getPrixMinimum()).as(produit.getSlug()).isPositive();
            assertThat(produit.getCaracteristiques()).as(produit.getSlug()).isNotEmpty();
        });
        // Au moins un produit en rupture, un reconditionné et un prix barré, pour les écrans à tester
        assertThat(produits).anySatisfy(produit -> assertThat(produit.getStockTotal()).isZero());
        assertThat(produits).anySatisfy(produit -> assertThat(produit.getEtat().name()).isEqualTo("RECONDITIONNE"));
        assertThat(produits).flatExtracting(Produit::getVariantes)
                .anySatisfy(variante -> assertThat(variante.getPrixBarre()).isNotNull());
    }

    @Test
    void laRechercheFonctionneSurLeCatalogueDeDemonstration() {
        assertThat(produitDepot.rechercher("split inverter", 20)).extracting(Produit::getSlug)
                .contains("lg-split-dual-inverter", "samsung-split-inverter-windfree");
        assertThat(produitDepot.rechercher("congelateur", 20)).extracting(Produit::getSlug)
                .contains("hisense-congelateur-coffre", "beko-congelateur-armoire");
        assertThat(produitDepot.rechercher("chambre froide", 20)).extracting(Produit::getSlug)
                .contains("froid-pro-chambre-froide-positive", "froid-pro-chambre-froide-negative");
    }

    /** Chaque produit est publiable : classe de livraison connue pour toutes ses variantes. */
    @Test
    @Transactional
    void chaqueVarianteAUneClasseDeLivraisonEtChaqueRayonDesProduits() {
        assertThat(produitDepot.findAll()).allSatisfy(produit -> assertThat(produit.getVariantes())
                .as(produit.getSlug()).allSatisfy(v -> assertThat(v.classeLivraisonEffective()).isNotNull()));
        assertThat(jdbc.sql("""
                select c.slug from categorie c where c.parent_id is not null
                   and not exists (select 1 from produit p where p.categorie_id = c.id)""")
                .query(String.class).list()).isEmpty();
        assertThat(jdbc.sql("select count(*) from avis where statut = 'APPROUVE' and utilisateur_id is null")
                .query(Long.class).single()).isEqualTo(6);
    }

    @Test
    void leCompteAdministrateurEstCreeAvecUnMotDePasseHache() {
        Utilisateur admin = utilisateurDepot.trouverParEmail("admin@exemple.sn").orElseThrow();

        assertThat(admin.getRole()).isEqualTo(Role.SUPER_ADMIN);
        assertThat(admin.isEmailVerifie()).isTrue();
        assertThat(admin.getMotDePasseHash()).startsWith("$2a$12$").doesNotContain("MotDePasseDemo");
        assertThat(encodeur.matches("MotDePasseDemo-2026", admin.getMotDePasseHash())).isTrue();
    }

    @Test
    void leTechnicienDeDemonstrationPeutEtrePropose() {
        Utilisateur technicien = utilisateurDepot.trouverParEmail("demo.technicien@exemple.sn").orElseThrow();

        assertThat(technicien.getRole()).isEqualTo(Role.TECHNICIEN);
        assertThat(technicien.secondFacteurActif()).isTrue();
        assertThat(encodeur.matches("MotDePasseTechnicien-2026", technicien.getMotDePasseHash())).isTrue();
        assertThat(jdbc.sql("select count(*) from technicien_competence where technicien_id = :t")
                .param("t", technicien.getId()).query(Long.class).single())
                .isPositive().isEqualTo(jdbc.sql("select count(*) from prestation").query(Long.class).single());
        assertThat(jdbc.sql("select count(*) from technicien_zone where technicien_id = :t")
                .param("t", technicien.getId()).query(Long.class).single()).isPositive();
    }

    @Test
    void lesParametresDuSiteSontRenseignes() {
        assertThat(parametresDepot.lire().getWhatsapp()).isEqualTo("+221770000000");
    }

    /** Toute URL d'image enregistrée correspond à un fichier SVG servi par le frontend. */
    @Test
    void laChambreFroideDeDemonstrationSeVendSurDevis() {
        assertThat(produitDepot.findAll().stream()
                .filter(p -> p.getSlug().equals("froid-pro-chambre-froide-positive")))
                .singleElement().satisfies(p -> assertThat(p.isSurDevis()).isTrue());
    }

    @Test
    @SuppressWarnings("unchecked")
    void toutesLesImagesReferenceesExistent() throws Exception {
        assumeThat(Files.isDirectory(IMAGES_FRONTEND)).as("dossier frontend/public présent").isTrue();
        List<String> urls = new ArrayList<>();
        Stream.of(
                "select url from media_produit",
                "select image_url from categorie where image_url is not null",
                "select image_ordinateur_url from banniere",
                "select image_mobile_url from banniere",
                "select image_couverture from article where image_couverture is not null")
                .forEach(requete -> urls.addAll(em.createNativeQuery(requete).getResultList()));

        assertThat(urls).isNotEmpty().allSatisfy(url -> {
            assertThat(url).startsWith(ImportDonneesDemo.DOSSIER_IMAGES).endsWith(".webp");
            assertThat(IMAGES_FRONTEND.resolve(url.substring(1))).as(url).isRegularFile();
        });
    }
}
