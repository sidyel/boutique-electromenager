package sn.boutique.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import sn.boutique.catalogue.modele.Categorie;
import sn.boutique.catalogue.modele.DefinitionCaracteristique;
import sn.boutique.catalogue.modele.EtatProduit;
import sn.boutique.catalogue.modele.Marque;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.catalogue.modele.TypeCaracteristique;
import sn.boutique.catalogue.modele.TypeMedia;
import tools.jackson.databind.JsonNode;

/**
 * Listes filtrées et facettes. Jeu de données propre à la classe :
 * <pre>
 * Climatiseurs
 * ├── Splits muraux  (volume_l*, ecran_pouces, systeme, type_stockage)
 * │   ├── Frostline (Haier, neuf)        8 L 389 000 (stock 7) | 16 L 449 000 (stock 2)   Volume par variante
 * │   ├── CoolMax (Whirlpool, neuf)       8 L 350 000 (stock 5) | 16 L 420 000 (rupture)   Volume par variante
 * │   ├── Serie (Bosch, reconditionné)  32 L 300 000 (stock 3)   Volume au niveau du produit
 * │   └── Ancien (Haier, inactif)       16 L 100 000
 * ├── Split Inverter     (volume_l, systeme, frequence_hz)
 * │   └── KGN (Haier, neuf, mis en avant)  16 L 650 000 (stock 4)
 * └── Climatiseur armoire  (volume_l, systeme)
 *     └── ExpertCenter (Haier, neuf, 10 ventes)  16 L 500 000 (stock 1)
 * </pre>
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ListeProduitsTest extends CatalogueTestBase {

    private Categorie climatiseurs;
    private Categorie splits;
    private Marque haier;
    private Marque whirlpool;
    private Produit frostline;
    private Produit coolmax;
    private Produit latitude;
    private Produit kgn;
    private Produit expertCenter;
    private String frostline8;
    private String frostline16;
    private String coolmax16;

    @BeforeAll
    void creerLeCatalogue() {
        climatiseurs = categorie("Climatiseurs", null, 0, true);
        splits = categorie("Splits muraux", climatiseurs, 0, true);
        Categorie inverter = categorie("Split Inverter", climatiseurs, 1, true);
        Categorie bureau = categorie("Climatiseur armoire", climatiseurs, 2, true);
        DefinitionCaracteristique volumeSplits = definition(splits, "volume_l", "Volume utile",
                TypeCaracteristique.NOMBRE, "Mémoire", 1, "L", true);
        DefinitionCaracteristique ecran = definition(splits, "ecran_pouces", "Écran",
                TypeCaracteristique.NOMBRE, "Écran", 2, "pouces", true);
        DefinitionCaracteristique systemeSplits = definition(splits, "systeme", "Système",
                TypeCaracteristique.LISTE, "Logiciel", 3, null, true);
        DefinitionCaracteristique stockage = definition(splits, "type_stockage", "Type de stockage",
                TypeCaracteristique.LISTE, "Stockage", 4, null, true);
        DefinitionCaracteristique volumeGaming = definition(inverter, "volume_l", "Volume utile",
                TypeCaracteristique.NOMBRE, "Mémoire", 1, "L", true);
        DefinitionCaracteristique systemeInverter = definition(inverter, "systeme", "Système",
                TypeCaracteristique.LISTE, "Logiciel", 2, null, true);
        definition(inverter, "frequence_hz", "Fréquence", TypeCaracteristique.NOMBRE, "Écran", 3, "Hz", true);
        DefinitionCaracteristique volumeBureau = definition(bureau, "volume_l", "Volume utile",
                TypeCaracteristique.NOMBRE, "Mémoire", 1, "L", true);
        DefinitionCaracteristique systemeBureau = definition(bureau, "systeme", "Système",
                TypeCaracteristique.LISTE, "Logiciel", 2, null, true);
        haier = marque("Haier");
        whirlpool = marque("Whirlpool");
        Marque bosch = marque("Bosch");
        frostline8 = unique("VIVO-8");
        frostline16 = unique("VIVO-16");
        String coolmax8 = unique("IDEA-8");
        coolmax16 = unique("IDEA-16");
        String serie32 = unique("LAT-32");
        String kgn16 = unique("KGN-16");
        String expert16 = unique("EXP-16");
        String ancien16 = unique("ANC-16");

        frostline = produit("Frostline 15", haier, splits, p -> {
            p.ajouterVariante(frostline8, "8 L", 389_000, 7);
            p.ajouterVariante(frostline16, "16 L", 449_000, 2).setPrixBarre(479_000L);
            image(p);
        });
        caracteristiques(frostline, (em, p) -> {
            valeur(em, p, volumeSplits, frostline8, 8);
            valeur(em, p, volumeSplits, frostline16, 16);
            valeur(em, p, ecran, null, 15.6);
            valeur(em, p, systemeSplits, null, "Windows 11 Famille");
            valeur(em, p, stockage, null, "R32 Eco");
        });
        coolmax = produit("CoolMax Slim 3", whirlpool, splits, p -> {
            p.ajouterVariante(coolmax8, "8 L", 350_000, 5);
            p.ajouterVariante(coolmax16, "16 L", 420_000, 0);
            image(p);
        });
        caracteristiques(coolmax, (em, p) -> {
            valeur(em, p, volumeSplits, coolmax8, 8);
            valeur(em, p, volumeSplits, coolmax16, 16);
            valeur(em, p, ecran, null, 14);
            valeur(em, p, systemeSplits, null, "Windows 11 Famille");
            valeur(em, p, stockage, null, "R32 Eco");
        });
        latitude = produit("Serie 5420", bosch, splits, p -> {
            p.setEtat(EtatProduit.RECONDITIONNE);
            p.ajouterVariante(serie32, "32 L", 300_000, 3);
            image(p);
        });
        caracteristiques(latitude, (em, p) -> {
            valeur(em, p, volumeSplits, null, 32);
            valeur(em, p, ecran, null, 14);
            valeur(em, p, systemeSplits, null, "Windows 11 Pro");
            // Valeur avec une virgule : un filtre ne doit jamais être découpé sur les virgules
            valeur(em, p, stockage, null, "R32 Eco, PCIe 4.0");
        });
        Produit ancien = produit("Ancien split", haier, splits, p -> {
            p.setActif(false);
            p.ajouterVariante(ancien16, "16 L", 100_000, 9);
            image(p);
        });
        caracteristiques(ancien, (em, p) -> valeur(em, p, volumeSplits, ancien16, 16));
        kgn = produit("KGN Inverter A15", haier, inverter, p -> {
            p.setMisEnAvant(true);
            p.ajouterVariante(kgn16, "16 L", 650_000, 4);
            image(p);
        });
        caracteristiques(kgn, (em, p) -> {
            valeur(em, p, volumeGaming, kgn16, 16);
            valeur(em, p, systemeInverter, null, "Windows 11 Famille");
        });
        expertCenter = produit("ExpertCenter D5", haier, bureau, p -> {
            p.setNombreVentes(10);
            p.ajouterVariante(expert16, "16 L", 500_000, 1);
            image(p);
        });
        caracteristiques(expertCenter, (em, p) -> {
            valeur(em, p, volumeBureau, null, 16);
            valeur(em, p, systemeBureau, null, "Windows 11 Pro");
        });
    }

    // --- La variante retenue est la moins chère parmi celles qui conviennent ------------------------

    @Test
    void leFiltreVolume16AfficheLePrixDeLaVariante16Go() throws Exception {
        RequeteComptee requete = lireEnComptant(
                "/api/produits?categorie={c}&f.volume_l=16&tri=prix-croissant", splits.getSlug());

        JsonNode page = corps(requete.resultat());
        assertThat(slugs(page)).containsExactly(coolmax.getSlug(), frostline.getSlug());
        JsonNode carteFrostline = carte(page, frostline);
        assertThat(carteFrostline.get("prix").asLong()).isEqualTo(449_000);
        assertThat(carteFrostline.get("prixBarre").asLong()).isEqualTo(479_000);
        assertThat(carteFrostline.get("reduction").asInt()).isEqualTo(6);
        assertThat(carteFrostline.get("skuParDefaut").asString()).isEqualTo(frostline16);
        assertThat(carteFrostline.get("disponibilite").asString()).isEqualTo("STOCK_FAIBLE");
        assertThat(carteFrostline.get("varianteId").asLong()).isEqualTo(idVariante(frostline16));
        // La variante 16 L de l'CoolMax est en rupture : c'est elle qui est montrée, avec sa disponibilité
        assertThat(carte(page, coolmax).get("prix").asLong()).isEqualTo(420_000);
        assertThat(carte(page, coolmax).get("disponibilite").asString()).isEqualTo("RUPTURE");
        assertThat(page.get("totalElements").asLong()).isEqualTo(2);
        assertThat(requete.requetesSql()).as("requêtes SQL de la liste").isLessThanOrEqualTo(4);
    }

    @Test
    void leFiltreDePrixPorteSurLesPrixDesVariantes() throws Exception {
        JsonNode page = corps(lire("/api/produits?categorie={c}&prixMin=400000&prixMax=500000&tri=prix-croissant",
                splits.getSlug()));

        // Frostline : prix minimum 389 000 hors plage, mais sa variante 16 L (449 000) y est
        assertThat(slugs(page)).containsExactly(coolmax.getSlug(), frostline.getSlug());
        assertThat(carte(page, frostline).get("prix").asLong()).isEqualTo(449_000);
        assertThat(carte(page, frostline).get("skuParDefaut").asString()).isEqualTo(frostline16);
        assertThat(carte(page, coolmax).get("skuParDefaut").asString()).isEqualTo(coolmax16);
    }

    @Test
    void tousLesFiltresDeVarianteDoiventEtreSatisfaitsParLaMemeVariante() throws Exception {
        // CoolMax : la variante 16 L est en rupture et la variante en stock a 8 L → écarté
        JsonNode page = corps(lire("/api/produits?categorie={c}&f.volume_l=16&disponible=true", splits.getSlug()));
        assertThat(slugs(page)).containsExactly(frostline.getSlug());

        // Sans filtre de variante, la carte montre la variante la moins chère, même en rupture d'autres
        JsonNode sansFiltre = corps(lire("/api/produits?categorie={c}", splits.getSlug()));
        assertThat(carte(sansFiltre, frostline).get("skuParDefaut").asString()).isEqualTo(frostline8);
    }

    @Test
    void lesValeursRepeteesSontCombineesEtUneValeurAvecVirguleNestPasDecoupee() throws Exception {
        JsonNode page = corps(lire("/api/produits?categorie={c}&f.volume_l=16&f.volume_l=32&tri=prix-croissant",
                splits.getSlug()));
        // Serie : 32 L au niveau du produit, valable pour sa variante
        assertThat(slugs(page)).containsExactly(latitude.getSlug(), coolmax.getSlug(), frostline.getSlug());

        JsonNode virgule = corps(lire("/api/produits?categorie={c}&f.type_stockage={v}", splits.getSlug(),
                "R32 Eco, PCIe 4.0"));
        assertThat(slugs(virgule)).containsExactly(latitude.getSlug());

        JsonNode marques = corps(lire("/api/produits?categorie={c}&marque={a}&marque={l}&etat=NEUF",
                splits.getSlug(), haier.getSlug(), whirlpool.getSlug()));
        assertThat(slugs(marques)).containsExactlyInAnyOrder(frostline.getSlug(), coolmax.getSlug());
        assertThat(slugs(corps(lire("/api/produits?categorie={c}&etat=RECONDITIONNE", splits.getSlug()))))
                .containsExactly(latitude.getSlug());
    }

    // --- Catégorie parente, tris et pagination ------------------------------------------------------

    @Test
    void uneCategorieParenteListeSaSousArborescenceDansLOrdreRecommande() throws Exception {
        JsonNode page = corps(lire("/api/produits?categorie={c}", climatiseurs.getSlug()));

        // Mis en avant, puis ventes, puis nouveauté (les plus récents d'abord) ; l'inactif n'apparaît pas
        assertThat(slugs(page)).containsExactly(kgn.getSlug(), expertCenter.getSlug(), latitude.getSlug(),
                coolmax.getSlug(), frostline.getSlug());
        assertThat(page.get("totalElements").asLong()).isEqualTo(5);
        // Les filtres de caractéristiques communs à toutes les sous-catégories sont acceptés
        assertThat(slugs(corps(lire("/api/produits?categorie={c}&f.systeme={s}", climatiseurs.getSlug(),
                "Windows 11 Pro")))).containsExactlyInAnyOrder(latitude.getSlug(), expertCenter.getSlug());
    }

    @Test
    void lesTrisParPrixUtilisentLePrixAffiche() throws Exception {
        assertThat(slugs(corps(lire("/api/produits?categorie={c}&tri=prix-croissant", splits.getSlug()))))
                .containsExactly(latitude.getSlug(), coolmax.getSlug(), frostline.getSlug());
        assertThat(slugs(corps(lire("/api/produits?categorie={c}&tri=prix-decroissant", splits.getSlug()))))
                .containsExactly(frostline.getSlug(), coolmax.getSlug(), latitude.getSlug());
        lire("/api/produits?categorie={c}&tri=pertinence", splits.getSlug())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PARAMETRE_INVALIDE"))
                .andExpect(jsonPath("$.parametre").value("tri"));
    }

    @Test
    void laPaginationDonneLeTotalMemeAuDelaDeLaDernierePage() throws Exception {
        lire("/api/produits?categorie={c}&taille=2&page=3&tri=prix-croissant", climatiseurs.getSlug())
                .andExpect(jsonPath("$.elements.length()").value(1))
                .andExpect(jsonPath("$.totalElements").value(5))
                .andExpect(jsonPath("$.totalPages").value(3))
                .andExpect(jsonPath("$.page").value(3));
        lire("/api/produits?categorie={c}&taille=2&page=9", climatiseurs.getSlug())
                .andExpect(jsonPath("$.elements.length()").value(0))
                .andExpect(jsonPath("$.totalElements").value(5));
    }

    @ParameterizedTest
    @ValueSource(strings = {"f.inconnu=1", "f.volume_l=seize", "f.frequence_hz=144", "tri=au-hasard", "taille=100",
            "page=0", "prixMin=500000&prixMax=100000", "prixMin=-1", "etat=NEUVE", "disponible=oui",
            "tri=prix-croissant&tri=nouveaute"})
    void unParametreInvalideRenvoie400(String parametres) throws Exception {
        lire("/api/produits?categorie=" + splits.getSlug() + "&" + parametres)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PARAMETRE_INVALIDE"));
    }

    @Test
    void lesFiltresDeCaracteristiquesDemandentUneCategorieExistante() throws Exception {
        lire("/api/produits?f.volume_l=16").andExpect(status().isBadRequest());
        lire("/api/produits?categorie=categorie-inconnue").andExpect(status().isNotFound());
    }

    // --- Facettes -----------------------------------------------------------------------------------

    @Test
    void lesFacettesIgnorentLeurPropreFiltreEtSuiventLaLogiqueDesVariantes() throws Exception {
        RequeteComptee requete = lireEnComptant("/api/categories/{c}/filtres?f.volume_l=16", splits.getSlug());

        JsonNode filtres = corps(requete.resultat());
        assertThat(filtres.get("totalProduits").asLong()).isEqualTo(2);
        // Volume, calculée sans le filtre Volume : 8 L (Frostline, CoolMax), 16 L (les mêmes), 32 L (Serie)
        assertThat(options(filtres, "volume_l")).containsExactly("8:2:false:8 L", "16:2:true:16 L", "32:1:false:32 L");
        // Les autres facettes appliquent le filtre Volume, variante par variante
        assertThat(marques(filtres)).containsExactlyInAnyOrder(haier.getSlug() + ":1", whirlpool.getSlug() + ":1");
        assertThat(filtres.get("prix").get("min").asLong()).isEqualTo(420_000);
        assertThat(filtres.get("prix").get("max").asLong()).isEqualTo(449_000);
        assertThat(filtres.get("disponible").get("enStock").asLong()).isEqualTo(1);
        assertThat(options(filtres, "systeme")).containsExactly("Windows 11 Famille:2:false:Windows 11 Famille");
        assertThat(filtres.get("etats").get(0).get("libelle").asString()).isEqualTo("Neuf");
        assertThat(requete.requetesSql()).as("requêtes SQL des filtres").isLessThanOrEqualTo(4);
    }

    @Test
    void lesFacettesDeCaracteristiquesRespectentLeFiltreDePrixVarianteParVariante() throws Exception {
        JsonNode filtres = corps(lire("/api/categories/{c}/filtres?prixMin=400000&prixMax=500000",
                splits.getSlug()));

        // Seules les variantes 16 L sont dans la plage : 8 L et 32 L disparaissent
        assertThat(options(filtres, "volume_l")).containsExactly("16:2:false:16 L");
        // Le prix, calculé sans son propre filtre, couvre toutes les variantes actives
        assertThat(filtres.get("prix").get("min").asLong()).isEqualTo(300_000);
        assertThat(filtres.get("prix").get("max").asLong()).isEqualTo(449_000);
        assertThat(options(filtres, "ecran_pouces")).containsExactly("14:1:false:14 pouces", "15.6:1:false:15,6 pouces");
    }

    @Test
    void uneCategorieParenteProposeSesSousCategoriesEtLesClesCommunes() throws Exception {
        JsonNode filtres = corps(lire("/api/categories/{c}/filtres", climatiseurs.getSlug()));

        assertThat(filtres.get("totalProduits").asLong()).isEqualTo(5);
        assertThat(filtres.get("sousCategories").valueStream()
                .map(o -> o.get("libelle").asString() + ":" + o.get("nombre").asLong()).toList())
                .containsExactly("Splits muraux:3", "Split Inverter:1", "Climatiseur armoire:1");
        assertThat(filtres.get("caracteristiques").valueStream().map(c -> c.get("cle").asString()).toList())
                .containsExactly("volume_l", "systeme");
        assertThat(options(filtres, "volume_l")).containsExactly("8:2:false:8 L", "16:4:false:16 L", "32:1:false:32 L");
    }

    // --- Facettes de la page marque -----------------------------------------------------------------

    @Test
    void lesFiltresDUneMarqueProposentSesCategoriesSansCaracteristiques() throws Exception {
        // Haier actifs : Frostline (splits, 389 000 / 449 000), KGN (inverter, 650 000), ExpertCenter (bureau, 500 000)
        JsonNode filtres = corps(lire("/api/marques/{m}/filtres?marque=" + whirlpool.getSlug(), haier.getSlug()));

        assertThat(filtres.get("totalProduits").asLong()).as("le paramètre marque est ignoré").isEqualTo(3);
        assertThat(categoriesProposees(filtres))
                .containsExactly("Climatiseur armoire:1:false", "Split Inverter:1:false", "Splits muraux:1:false");
        assertThat(filtres.get("marques").size()).isZero();
        assertThat(filtres.get("caracteristiques").size()).isZero();
        assertThat(filtres.get("prix").get("min").asLong()).isEqualTo(389_000);
        assertThat(filtres.get("prix").get("max").asLong()).isEqualTo(650_000);
        assertThat(filtres.get("etats").get(0).get("nombre").asLong()).isEqualTo(3);
        assertThat(filtres.get("disponible").get("enStock").asLong()).isEqualTo(3);
    }

    @Test
    void laFacetteDesCategoriesDUneMarqueIgnoreSonPropreFiltre() throws Exception {
        JsonNode filtres = corps(lire("/api/marques/{m}/filtres?categorie=" + splits.getSlug(), haier.getSlug()));

        assertThat(filtres.get("totalProduits").asLong()).isEqualTo(1);
        assertThat(categoriesProposees(filtres))
                .containsExactly("Climatiseur armoire:1:false", "Split Inverter:1:false", "Splits muraux:1:true");
        // Les autres facettes appliquent le filtre de catégorie
        assertThat(filtres.get("prix").get("max").asLong()).isEqualTo(449_000);

        // Catégorie parente choisie : elle reste affichée, cochée, avec le total de ses descendants
        JsonNode parente = corps(lire("/api/marques/{m}/filtres?categorie=" + climatiseurs.getSlug(), haier.getSlug()));
        assertThat(categoriesProposees(parente)).first().isEqualTo("Climatiseurs:3:true");
    }

    @Test
    void lesFiltresDUneMarqueRefusentLesCaracteristiquesEtLesMarquesInconnues() throws Exception {
        lire("/api/marques/{m}/filtres?f.volume_l=16", haier.getSlug())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PARAMETRE_INVALIDE"));
        lire("/api/marques/{m}/filtres", "marque-inconnue").andExpect(status().isNotFound());
        lire("/api/marques/{m}/filtres?categorie=categorie-inconnue", haier.getSlug()).andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------------------------------------------

    /** Catégories proposées : « libellé:nombre:sélectionnée ». */
    private static List<String> categoriesProposees(JsonNode filtres) {
        return filtres.get("sousCategories").valueStream()
                .map(o -> "%s:%d:%s".formatted(o.get("libelle").asString(), o.get("nombre").asLong(),
                        o.get("selectionne").asBoolean()))
                .toList();
    }

    private static void image(Produit produit) {
        produit.ajouterMedia(TypeMedia.IMAGE, "https://exemple.sn/" + produit.getSlug() + ".jpg", produit.getNom());
    }

    private long idVariante(String sku) {
        return enTransaction(em -> em.createQuery("select v.id from VarianteProduit v where v.sku = :sku", Long.class)
                .setParameter("sku", sku).getSingleResult());
    }

    private static List<String> slugs(JsonNode page) {
        return page.get("elements").valueStream().map(carte -> carte.get("slug").asString()).toList();
    }

    private static JsonNode carte(JsonNode page, Produit produit) {
        return page.get("elements").valueStream()
                .filter(carte -> carte.get("slug").asString().equals(produit.getSlug())).findFirst().orElseThrow();
    }

    private static List<String> marques(JsonNode filtres) {
        return filtres.get("marques").valueStream()
                .map(o -> o.get("valeur").asString() + ":" + o.get("nombre").asLong()).toList();
    }

    /** Valeurs d'une facette de caractéristique : « valeur:nombre:sélectionnée:libellé ». */
    private static List<String> options(JsonNode filtres, String cle) {
        return filtres.get("caracteristiques").valueStream()
                .filter(c -> c.get("cle").asString().equals(cle))
                .flatMap(c -> c.get("valeurs").valueStream())
                .map(o -> "%s:%d:%s:%s".formatted(o.get("valeur").asString(), o.get("nombre").asLong(),
                        o.get("selectionne").asBoolean(), o.get("libelle").asString()))
                .toList();
    }
}
