package sn.boutique.commande;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import sn.boutique.support.FabriqueCatalogue;
import sn.boutique.catalogue.modele.Categorie;
import sn.boutique.catalogue.modele.EtatProduit;
import sn.boutique.catalogue.modele.Marque;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.catalogue.modele.TypeMedia;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.marketing.flux.FluxProduitsService;

/** Flux Google Merchant Center et Meta (phase 7d, ADR 0011). */
@TestPropertySource(properties = {"boutique.flux.actifs=true", "boutique.flux.delai-initial=P1D"})
class FluxProduitsTest extends CommandeTestBase {

    private static final String G = "http://base.google.com/ns/1.0";
    private static final String CLOUD = "https://res.cloudinary.com/boutique/image/upload/f_auto,q_auto/v17/produits/";
    private static final String CARRE =
            "https://res.cloudinary.com/boutique/image/upload/c_pad,b_white,w_1200,h_1200,f_jpg,q_auto/v17/produits/";

    @Autowired
    FluxProduitsService flux;

    private final List<Long> produits = new ArrayList<>();

    @BeforeEach
    void vider() {
        flux.oublier();
    }

    @AfterEach
    void retirer() {
        // Les produits de ce test ne restent pas dans le catalogue des autres
        produits.forEach(id -> jdbc.sql("update produit set actif = false where id = :i").param("i", id).update());
        flux.oublier();
    }

    /** Produit publié à deux variantes (une en promotion, une en rupture), dans une sous-catégorie. */
    private Produit produit(String nom, java.util.function.Consumer<Produit> reglages) {
        return enTransaction(e -> {
            Categorie parente = FabriqueCatalogue.categorie(e);
            parente.setCategorieGoogle("328");
            Categorie enfant = new Categorie("Splits & <pro>", FabriqueCatalogue.unique("sous-categorie"));
            enfant.setParent(parente);
            e.persist(enfant);
            Marque m = e.getReference(Marque.class, marque.getId());
            Produit p = new Produit(nom, FabriqueCatalogue.unique("flux"), m, enfant);
            VarianteProduit promo = p.ajouterVariante(FabriqueCatalogue.unique("SKU").toUpperCase(), "16 L", 389_000, 3);
            promo.setPrixBarre(429_000L);
            p.ajouterVariante(FabriqueCatalogue.unique("SKU").toUpperCase(), "8 L", 319_000, 0);
            p.ajouterMedia(TypeMedia.IMAGE, CLOUD + "face.jpg", "face");
            p.ajouterMedia(TypeMedia.IMAGE, CLOUD + "dos.png", "dos");
            reglages.accept(p);
            e.persist(p);
            e.flush();
            produits.add(p.getId());
            return p;
        });
    }

    private MvcResult lire(String nom) throws Exception {
        return mockMvc.perform(get("/flux/" + nom)).andExpect(status().isOk()).andReturn();
    }

    /** Articles du flux, par SKU ; chaque article : nom d'élément → valeurs. Le XML doit être bien formé. */
    private Map<String, Map<String, List<String>>> articles(String nom) throws Exception {
        var fabrique = DocumentBuilderFactory.newInstance();
        fabrique.setNamespaceAware(true);
        var document = fabrique.newDocumentBuilder()
                .parse(new ByteArrayInputStream(lire(nom).getResponse().getContentAsByteArray()));
        Map<String, Map<String, List<String>>> resultat = new LinkedHashMap<>();
        NodeList items = document.getElementsByTagName("item");
        for (int i = 0; i < items.getLength(); i++) {
            Map<String, List<String>> champs = new LinkedHashMap<>();
            for (Node n = items.item(i).getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n instanceof Element element) {
                    String cle = G.equals(element.getNamespaceURI()) ? "g:" + element.getLocalName() : element.getLocalName();
                    champs.computeIfAbsent(cle, c -> new ArrayList<>()).add(element.getTextContent());
                }
            }
            resultat.put(champs.get("g:id").getFirst(), champs);
        }
        return resultat;
    }

    private static String un(Map<String, List<String>> article, String cle) {
        assertThat(article.get(cle)).as(cle).hasSize(1);
        return article.get(cle).getFirst();
    }

    @Test
    void uneLigneParVarianteActiveAvecLesPrixNormalEtPromotionnel() throws Exception {
        Produit p = produit("AirPlus 14", x -> {
            x.setMpn("UX3405");
            x.setGtin("4006381333931");
        });
        VarianteProduit promo = p.getVariantes().get(0);
        VarianteProduit rupture = p.getVariantes().get(1);

        Map<String, Map<String, List<String>>> google = articles("google-merchant.xml");

        Map<String, List<String>> a = google.get(promo.getSku());
        assertThat(un(a, "g:price")).isEqualTo("429000 XOF");
        assertThat(un(a, "g:sale_price")).isEqualTo("389000 XOF");
        assertThat(un(a, "g:item_group_id")).isEqualTo("produit-" + p.getId());
        assertThat(un(a, "link")).isEqualTo(proprietes.urlSiteSansBarre() + "/produit/" + p.getSlug() + "?variante=" + promo.getId());
        assertThat(un(a, "title")).isEqualTo(marque.getNom() + " AirPlus 14 - 16 L");
        assertThat(un(a, "g:image_link")).isEqualTo(CARRE + "face.jpg");
        assertThat(a.get("g:additional_image_link")).containsExactly(CARRE + "dos.jpg");
        assertThat(un(a, "g:availability")).isEqualTo("in_stock");
        assertThat(un(a, "g:condition")).isEqualTo("new");
        assertThat(un(a, "g:brand")).isEqualTo(marque.getNom());
        assertThat(un(a, "g:gtin")).isEqualTo("4006381333931");
        assertThat(un(a, "g:mpn")).isEqualTo("UX3405");
        assertThat(a).doesNotContainKeys("g:identifier_exists", "g:shipping");
        assertThat(un(a, "g:google_product_category")).as("héritée de la catégorie parente").isEqualTo("328");
        assertThat(un(a, "g:product_type")).endsWith(" > Splits & <pro>");

        Map<String, List<String>> b = google.get(rupture.getSku());
        assertThat(un(b, "g:price")).as("sans prix barré : le prix de vente").isEqualTo("319000 XOF");
        assertThat(b).doesNotContainKey("g:sale_price");
        assertThat(un(b, "g:availability")).isEqualTo("out_of_stock");

        Map<String, Map<String, List<String>>> meta = articles("meta-catalogue.xml");
        assertThat(un(meta.get(promo.getSku()), "g:availability")).isEqualTo("in stock");
        assertThat(un(meta.get(rupture.getSku()), "g:availability")).isEqualTo("out of stock");
        assertThat(un(meta.get(promo.getSku()), "g:sale_price")).isEqualTo("389000 XOF");
    }

    @Test
    void uneVarianteSansStockVendueSurCommandeEstEnBackorderChezGoogleEtEnRuptureChezMeta() throws Exception {
        Produit p = produit("Split sur commande", x -> { });
        VarianteProduit enStock = p.getVariantes().get(0);
        VarianteProduit aCommander = p.getVariantes().get(1);
        jdbc.sql("update variante_produit set sur_commande = true, delai_sur_commande_jours = 21 where id in (:a, :b)")
                .param("a", enStock.getId()).param("b", aCommander.getId()).update();

        // Interrupteur coupé (par défaut) : rien ne change
        jdbc.sql("update parametres_site set vente_sur_commande_active = false where id = 1").update();
        Map<String, List<String>> coupe = articles("google-merchant.xml").get(aCommander.getSku());
        assertThat(un(coupe, "g:availability")).isEqualTo("out_of_stock");
        assertThat(coupe).doesNotContainKey("g:availability_date");

        // Allumé, avec un moyen d'encaisser l'acompte : backorder, disponible après la vérification (1 jour) et le
        // délai (21 jours). Sans moyen d'encaisser, la variante reste en rupture (règle testée par SurCommandeCommandeTest).
        jdbc.sql("""
                update parametres_site set vente_sur_commande_active = true, numero_marchand_wave = '771234567',
                       sur_commande_delai_verification_heures = 24 where id = 1
                """).update();
        flux.oublier();
        Map<String, Map<String, List<String>>> google = articles("google-merchant.xml");
        Map<String, List<String>> g = google.get(aCommander.getSku());
        assertThat(un(g, "g:availability")).isEqualTo("backorder");
        java.time.LocalDate jour = horloge.instant().atZone(java.time.ZoneOffset.UTC).toLocalDate().plusDays(22);
        assertThat(un(g, "g:availability_date")).isEqualTo(jour + "T00:00+0000");
        assertThat(un(google.get(enStock.getSku()), "g:availability")).as("en stock : vendu tout de suite").isEqualTo("in_stock");
        assertThat(google.get(enStock.getSku())).doesNotContainKey("g:availability_date");

        Map<String, Map<String, List<String>>> meta = articles("meta-catalogue.xml");
        assertThat(un(meta.get(aCommander.getSku()), "g:availability")).isEqualTo("out of stock");
        assertThat(meta.get(aCommander.getSku())).doesNotContainKey("g:availability_date");
    }

    @Test
    void unPackEnVenteEstDiffuseSousSaReferenceSansPrixBarre() throws Exception {
        Produit p = produit("Composant de pack", x -> { });
        var pack = pack(700_000, (e, k) -> k.ajouter(e.getReference(VarianteProduit.class, p.getVariantes().get(0).getId()), 2));
        try {
            flux.oublier();
            Map<String, List<String>> meta = articles("meta-catalogue.xml").get(pack.getSku());
            assertThat(un(meta, "g:price")).isEqualTo("700000 XOF");
            assertThat(meta).doesNotContainKeys("g:sale_price", "g:is_bundle");
            assertThat(un(meta, "g:availability")).as("3 en stock, 2 par pack").isEqualTo("in stock");
            assertThat(un(meta, "link")).isEqualTo(proprietes.urlSiteSansBarre() + "/pack/" + pack.getSlug());
            assertThat(un(meta, "g:image_link")).isEqualTo(CARRE + "face.jpg");

            assertThat(un(articles("google-merchant.xml").get(pack.getSku()), "g:is_bundle")).isEqualTo("yes");
        } finally {
            jdbc.sql("update pack set actif = false where id = :i").param("i", pack.getId()).update();
        }
    }

    @Test
    void lesCodesDeLaVarianteRemplacentCeuxDuProduitDansLesFlux() throws Exception {
        Produit p = produit("Switch", x -> {
            x.setMpn("SW-FAMILLE");
            x.getVariantes().get(0).setMpn("SW-24");
            x.getVariantes().get(0).setGtin("0012345678905");
        });

        for (String nom : List.of("google-merchant.xml", "meta-catalogue.xml")) {
            Map<String, Map<String, List<String>>> lus = articles(nom);
            Map<String, List<String>> propre = lus.get(p.getVariantes().get(0).getSku());
            assertThat(un(propre, "g:gtin")).isEqualTo("0012345678905");
            assertThat(un(propre, "g:mpn")).isEqualTo("SW-24");
            Map<String, List<String>> repli = lus.get(p.getVariantes().get(1).getSku());
            assertThat(un(repli, "g:mpn")).isEqualTo("SW-FAMILLE");
            assertThat(repli).doesNotContainKeys("g:gtin", "g:identifier_exists");
        }
    }

    @Test
    void produitsMasquesRetiresSansImageEtVariantesInactivesSontExclus() throws Exception {
        Produit masque = produit("Masqué", x -> x.setActif(false));
        Produit retire = produit("Retiré", x -> x.retirer(horloge.instant(), null));
        Produit demo = produit("Image de démonstration", x -> x.getMedias()
                .forEach(m -> m.setUrl("/demo/images/split.webp")));
        Produit sansImage = produit("Sans image", x -> x.getMedias().clear());
        Produit partiel = produit("Une variante coupée", x -> x.getVariantes().get(1).setActif(false));

        Map<String, Map<String, List<String>>> google = articles("google-merchant.xml");

        for (Produit exclu : List.of(masque, retire, demo, sansImage)) {
            exclu.getVariantes().forEach(v -> assertThat(google).doesNotContainKey(v.getSku()));
        }
        assertThat(google).containsKey(partiel.getVariantes().get(0).getSku())
                .doesNotContainKey(partiel.getVariantes().get(1).getSku());
        // Une seule variante active : le titre ne répète pas la déclinaison
        assertThat(un(google.get(partiel.getVariantes().get(0).getSku()), "title"))
                .isEqualTo(marque.getNom() + " Une variante coupée");
    }

    @Test
    void textesEchappesBrutsEtBornesEtIdentifiantsAbsentsSignales() throws Exception {
        Produit p = produit("Évier 27\" <A++> & \u0007câble " + "très long ".repeat(16), x -> {
            x.setEtat(EtatProduit.RECONDITIONNE);
            x.setGtin("1234567890123");
            x.setDescriptionLongue("<p>Cuve <strong>inox</strong> &amp; Inox.</p><ul><li>165 W</li></ul>"
                    + "<p>Voir <a href=\"https://exemple.sn/x\">la fiche</a> : https://exemple.sn/y</p>"
                    + "<p>" + "mot ".repeat(2000) + "</p>");
        });

        Map<String, List<String>> a = articles("google-merchant.xml").get(p.getVariantes().get(0).getSku());

        assertThat(un(a, "title")).contains("Évier 27\" <A++> & câble").hasSizeLessThanOrEqualTo(150);
        assertThat(un(a, "description")).contains("Cuve inox & Inox.", "165 W", "la fiche")
                .doesNotContain("<p>", "<strong>", "http").hasSizeLessThanOrEqualTo(5000);
        assertThat(un(a, "g:condition")).isEqualTo("refurbished");
        assertThat(a).as("clé de contrôle fausse : GTIN écarté").doesNotContainKeys("g:gtin", "g:mpn");
        assertThat(un(a, "g:identifier_exists")).isEqualTo("no");

        // Échantillons relus à la validation (ADR 0011)
        for (String nom : List.of("google-merchant.xml", "meta-catalogue.xml")) {
            Files.write(Path.of("target", "echantillon-" + nom), lire(nom).getResponse().getContentAsByteArray());
        }
    }

    @Test
    void reponseNonIndexableCompresseeAvecEtagEtRegenerationToutesLesHeures() throws Exception {
        Produit p = produit("Routeur", x -> { });
        MvcResult simple = mockMvc.perform(get("/flux/google-merchant.xml"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Robots-Tag", "noindex"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "max-age=3600, public"))
                .andExpect(header().string(HttpHeaders.VARY, org.hamcrest.Matchers.containsString("Accept-Encoding")))
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "application/xml;charset=UTF-8"))
                .andReturn();
        MvcResult compresse = mockMvc.perform(get("/flux/google-merchant.xml").header(HttpHeaders.ACCEPT_ENCODING, "gzip, br"))
                .andExpect(status().isOk()).andExpect(header().string(HttpHeaders.CONTENT_ENCODING, "gzip")).andReturn();
        byte[] decompresse = new GZIPInputStream(new ByteArrayInputStream(compresse.getResponse().getContentAsByteArray()))
                .readAllBytes();
        assertThat(decompresse).isEqualTo(simple.getResponse().getContentAsByteArray());
        String etag = compresse.getResponse().getHeader(HttpHeaders.ETAG);
        assertThat(etag).isNotEqualTo(simple.getResponse().getHeader(HttpHeaders.ETAG));
        mockMvc.perform(get("/flux/google-merchant.xml").header(HttpHeaders.ACCEPT_ENCODING, "gzip")
                        .header(HttpHeaders.IF_NONE_MATCH, "W/" + etag))
                .andExpect(status().isNotModified()).andExpect(header().string("X-Robots-Tag", "noindex"));

        long variante = p.getVariantes().get(0).getId();
        jdbc.sql("update variante_produit set prix = 350000 where id = :i").param("i", variante).update();
        horloge.avancer(Duration.ofMinutes(59));
        assertThat(new String(lire("google-merchant.xml").getResponse().getContentAsByteArray(), StandardCharsets.UTF_8))
                .as("copie de moins d'une heure").doesNotContain("350000 XOF");
        horloge.avancer(Duration.ofMinutes(1));
        mockMvc.perform(get("/flux/google-merchant.xml").header(HttpHeaders.ACCEPT_ENCODING, "gzip")
                        .header(HttpHeaders.IF_NONE_MATCH, etag))
                .andExpect(status().isOk());
        assertThat(new String(lire("google-merchant.xml").getResponse().getContentAsByteArray(), StandardCharsets.UTF_8))
                .contains("350000 XOF");
    }
}
