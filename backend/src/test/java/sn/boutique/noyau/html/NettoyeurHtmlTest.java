package sn.boutique.noyau.html;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import sn.boutique.catalogue.modele.Produit;

/** Nettoyage par liste blanche de la description longue des produits. */
class NettoyeurHtmlTest {

    @Test
    void laMiseEnFormeUtileEstConservee() {
        String html = "<p>Split <strong>léger</strong> et <em>rapide</em></p>"
                + "<ul><li>R32 Eco</li><li>Mode nuit</li></ul><ol><li>Un</li></ol><br>";

        assertThat(NettoyeurHtml.descriptionProduit(html)).isEqualTo(
                "<p>Split <strong>léger</strong> et <em>rapide</em></p>"
                        + "<ul><li>R32 Eco</li><li>Mode nuit</li></ul><ol><li>Un</li></ol><br />");
    }

    @Test
    void lesScriptsStylesEtAttributsDangereuxSontRetires() {
        String html = "<p onclick=\"voler()\" style=\"color:red\" class=\"x\">Texte</p>"
                + "<script>alert(1)</script><iframe src=\"https://exemple.sn\"></iframe>"
                + "<img src=x onerror=alert(1)><a href=\"javascript:alert(1)\">piège</a>";

        String propre = NettoyeurHtml.descriptionProduit(html);

        assertThat(propre).isEqualTo("<p>Texte</p>piège");
    }

    @Test
    void lesTitresDescendentSousLeNomDuProduitEtLesLiensSontEnNofollow() {
        assertThat(NettoyeurHtml.descriptionProduit("<h1>Points forts</h1><h2>Évier</h2><h4>Détail</h4>"))
                .isEqualTo("<h3>Points forts</h3><h3>Évier</h3><h4>Détail</h4>");
        assertThat(NettoyeurHtml.descriptionProduit("<a href=\"https://www.haier.com/fr\" target=\"_blank\">Haier</a>"))
                .isEqualTo("<a href=\"https://www.haier.com/fr\" rel=\"nofollow\">Haier</a>");
    }

    @Test
    void uneDescriptionVideDevientNull() {
        assertThat(NettoyeurHtml.descriptionProduit(null)).isNull();
        assertThat(NettoyeurHtml.descriptionProduit("   ")).isNull();
        assertThat(NettoyeurHtml.descriptionProduit("<script>seul</script>")).isNull();
    }

    @Test
    void leProduitNettoieSaDescriptionALEcriture() throws Exception {
        var constructeur = Produit.class.getDeclaredConstructor();
        constructeur.setAccessible(true);
        Produit produit = constructeur.newInstance();

        produit.setDescriptionLongue("<p>Bon</p><script>alert(1)</script>");

        assertThat(produit.getDescriptionLongue()).isEqualTo("<p>Bon</p>");
    }
    /** Charges classiques d'injection : aucune ne doit laisser de balise ni d'attribut actif dans le résultat. */
    @ParameterizedTest
    @ValueSource(strings = {
            "<script>alert(1)</script>",
            "<SCRIPT SRC=https://mauvais.example/x.js></SCRIPT>",
            "<scr<script>ipt>alert(1)</scr</script>ipt>",
            "<img src=x onerror=alert(1)>",
            "<img src=\"x\" OnErRoR=\"alert(1)\">",
            "<p onmouseover=\"alert(1)\">survol</p>",
            "<a href=\"javascript:alert(1)\">clic</a>",
            "<a href=\"JaVaScRiPt:alert(1)\">clic</a>",
            "<a href=\"java&#x0A;script:alert(1)\">clic</a>",
            "<a href=\"&#106;avascript:alert(1)\">clic</a>",
            "<a href=\" 	javascript:alert(1)\">clic</a>",
            "<a href=\"data:text/html;base64,PHNjcmlwdD5hbGVydCgxKTwvc2NyaXB0Pg==\">clic</a>",
            "<a href=\"vbscript:msgbox(1)\">clic</a>",
            "<p style=\"background:url(javascript:alert(1))\">style</p>",
            "<p style=\"width:expression(alert(1))\">style</p>",
            "<style>body{background:url(javascript:alert(1))}</style>",
            "<iframe src=\"javascript:alert(1)\"></iframe>",
            "<iframe srcdoc=\"<script>alert(1)</script>\"></iframe>",
            "<svg onload=alert(1)>",
            "<svg><script>alert(1)</script></svg>",
            "<svg><a xlink:href=\"javascript:alert(1)\"><text>x</text></a></svg>",
            "<math><mtext><table><mglyph><style><img src=x onerror=alert(1)>",
            "<object data=\"javascript:alert(1)\"></object>",
            "<embed src=\"javascript:alert(1)\">",
            "<form action=\"javascript:alert(1)\"><input type=submit></form>",
            "<meta http-equiv=\"refresh\" content=\"0;url=javascript:alert(1)\">",
            "<base href=\"javascript:alert(1)//\">",
            "<body onload=alert(1)>",
            "<noscript><p title=\"</noscript><img src=x onerror=alert(1)>\">",
            "<textarea></textarea><img src=x onerror=alert(1)>",
            "<details open ontoggle=alert(1)>"
    })
    void lesChargesMalveillantesNeLaissentRienDActif(String charge) {
        String propre = String.valueOf(NettoyeurHtml.descriptionProduit("<p>Avant</p>" + charge + "<p>Après</p>"))
                .toLowerCase(java.util.Locale.ROOT);

        assertThat(propre)
                .doesNotContain("<script", "<iframe", "<svg", "<style", "<object", "<embed", "<form", "<meta", "<base",
                        "<img", "<math", "<body", "<input", "<textarea", "<details")
                .doesNotContain("onerror", "onload", "onclick", "onmouseover", "ontoggle", "style=")
                .doesNotContain("javascript:", "vbscript:", "data:text");
        // Le texte légitime placé avant la charge est conservé (certaines charges absorbent ce qui les suit, comme un navigateur)
        assertThat(propre).contains("<p>avant</p>");
    }
}
