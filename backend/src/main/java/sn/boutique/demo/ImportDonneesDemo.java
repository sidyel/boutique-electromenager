package sn.boutique.demo;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.HashMap;
import sn.boutique.demo.DonneesDemo.AvisDemo;
import org.springframework.jdbc.core.simple.JdbcClient;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.catalogue.depot.CategorieDepot;
import sn.boutique.catalogue.evenement.DonneesPubliquesModifiees;
import sn.boutique.catalogue.depot.DefinitionCaracteristiqueDepot;
import sn.boutique.catalogue.depot.MarqueDepot;
import sn.boutique.catalogue.depot.ProduitDepot;
import sn.boutique.catalogue.modele.Categorie;
import sn.boutique.catalogue.modele.DefinitionCaracteristique;
import sn.boutique.catalogue.modele.Marque;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.catalogue.modele.TypeMedia;
import sn.boutique.catalogue.modele.ValeurCaracteristique;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.commande.depot.ZoneLivraisonDepot;
import sn.boutique.commande.modele.ZoneLivraison;
import sn.boutique.installation.depot.PrestationDepot;
import sn.boutique.pack.depot.PackDepot;
import sn.boutique.pack.modele.Pack;
import sn.boutique.installation.depot.SupplementDepot;
import sn.boutique.installation.modele.Prestation;
import sn.boutique.installation.modele.Supplement;
import sn.boutique.compte.depot.UtilisateurDepot;
import sn.boutique.compte.modele.Role;
import sn.boutique.compte.modele.Utilisateur;
import sn.boutique.contenu.depot.ArticleDepot;
import sn.boutique.contenu.depot.PageStatiqueDepot;
import sn.boutique.contenu.depot.ParametresSiteDepot;
import sn.boutique.contenu.modele.Article;
import sn.boutique.contenu.modele.PageStatique;
import sn.boutique.contenu.modele.ParametresSite;
import sn.boutique.demo.DonneesDemo.ArticleDemo;
import sn.boutique.demo.DonneesDemo.BanniereDemo;
import sn.boutique.demo.DonneesDemo.Catalogue;
import sn.boutique.demo.DonneesDemo.CategorieDemo;
import sn.boutique.demo.DonneesDemo.CodePromoDemo;
import sn.boutique.demo.DonneesDemo.CollectionDemo;
import sn.boutique.demo.DonneesDemo.DefinitionDemo;
import sn.boutique.demo.DonneesDemo.PageDemo;
import sn.boutique.demo.DonneesDemo.ProduitDemo;
import sn.boutique.demo.DonneesDemo.Site;
import sn.boutique.demo.DonneesDemo.VarianteDemo;
import sn.boutique.demo.DonneesDemo.ZoneDemo;
import sn.boutique.marketing.depot.BanniereDepot;
import sn.boutique.marketing.depot.CodePromoDepot;
import sn.boutique.marketing.depot.CollectionDepot;
import sn.boutique.marketing.modele.Banniere;
import sn.boutique.marketing.modele.CodePromo;
import sn.boutique.authentification.config.ProprietesSecondFacteur;
import sn.boutique.authentification.securite.ChiffrementSecrets;
import sn.boutique.marketing.modele.Collection;
import sn.boutique.stock.depot.MouvementStockDepot;
import sn.boutique.stock.modele.MouvementStock;
import sn.boutique.stock.modele.TypeMouvementStock;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Charge les données de démonstration de {@code classpath:demo/} (profil « demo »).
 * <p>
 * <strong>Idempotent</strong> : chaque objet est retrouvé par sa clé naturelle (slug, SKU, code, nom, e-mail)
 * et n'est créé que s'il manque. Relancer l'application ne duplique rien et ne modifie pas ce que
 * l'équipe a changé depuis l'admin.
 * <p>
 * Les images sont des WebP neutres servis par le frontend ({@code /demo/images/…}) : aucune photo de fabricant
 * (sources SVG dans {@code infra/demo/images-sources}, rendues en WebP comme les photos de production).
 */
@Slf4j
@Service
@Profile("demo")
@RequiredArgsConstructor
public class ImportDonneesDemo {

    static final String DOSSIER_IMAGES = "/demo/images/";
    static final String AUTEUR = "SYSTEME";
    private static final String CONTENU_PAGE_PAR_DEFAUT =
            "<p><em>Contenu de démonstration : à remplacer par le texte validé par la boutique.</em></p>";
    private static final int LONGUEUR_MIN_MOT_DE_PASSE_ADMIN = 12;

    private final JsonMapper jsonMapper;
    private final ProprietesDemo proprietes;
    private final PasswordEncoder encodeurMotDePasse;
    private final Clock horloge;
    private final MarqueDepot marqueDepot;
    private final CategorieDepot categorieDepot;
    private final DefinitionCaracteristiqueDepot definitionDepot;
    private final ProduitDepot produitDepot;
    private final MouvementStockDepot mouvementDepot;
    private final ZoneLivraisonDepot zoneDepot;
    private final PrestationDepot prestationDepot;
    private final PackDepot packDepot;
    private final SupplementDepot supplementDepot;
    private final PageStatiqueDepot pageDepot;
    private final BanniereDepot banniereDepot;
    private final CodePromoDepot codePromoDepot;
    private final ArticleDepot articleDepot;
    private final CollectionDepot collectionDepot;
    private final ParametresSiteDepot parametresDepot;
    private final UtilisateurDepot utilisateurDepot;
    private final ApplicationEventPublisher evenements;
    private final ProprietesSecondFacteur secondFacteur;
    private final ChiffrementSecrets chiffrement;
    private final JdbcClient jdbc;

    /** Résumé de ce qui a été créé lors d'un chargement. */
    public record Bilan(int marques, int categories, int produits, int variantes, int autres, boolean admin) {

        public boolean rienCree() {
            return marques + categories + produits + variantes + autres == 0 && !admin;
        }
    }

    @Transactional
    public Bilan charger() {
        Catalogue catalogue = lire("demo/catalogue.json", Catalogue.class);
        Site site = lire("demo/site.json", Site.class);
        Compteurs compteurs = new Compteurs();

        Map<String, Marque> marques = importerMarques(catalogue, compteurs);
        Map<String, Categorie> categories = importerCategories(catalogue, compteurs);
        importerProduits(catalogue, marques, categories, compteurs);
        importerSite(site, categories, compteurs);
        importerInstallation(categories, compteurs);
        corrigerInstallationParPuissance(compteurs);
        importerPacks(compteurs);
        boolean admin = creerAdmin();
        creerClient();
        creerTechnicien(compteurs);

        Bilan bilan = new Bilan(compteurs.marques, compteurs.categories, compteurs.produits, compteurs.variantes,
                compteurs.autres, admin);
        log.info("Données de démonstration : {}", bilan.rienCree() ? "déjà présentes, rien à créer" : bilan);
        if (!bilan.rienCree()) {
            // Caches publics vidés après la validation : une liste vide mise en cache avant l'import disparaît
            evenements.publishEvent(new DonneesPubliquesModifiees("import des données de démonstration"));
        }
        return bilan;
    }

    // ------------------------------------------------------------------------------------------
    // Catalogue
    // ------------------------------------------------------------------------------------------

    private Map<String, Marque> importerMarques(Catalogue catalogue, Compteurs compteurs) {
        Map<String, Marque> marques = new HashMap<>();
        for (var demo : catalogue.marques()) {
            Marque marque = marqueDepot.findBySlug(demo.slug()).orElseGet(() -> {
                compteurs.marques++;
                return marqueDepot.save(new Marque(demo.nom(), demo.slug()));
            });
            marques.put(demo.slug(), marque);
        }
        return marques;
    }

    private Map<String, Categorie> importerCategories(Catalogue catalogue, Compteurs compteurs) {
        Map<String, Categorie> categories = new HashMap<>();
        // Les parents sont déclarés avant leurs enfants dans le fichier
        for (CategorieDemo demo : catalogue.categories()) {
            Categorie categorie = categorieDepot.findBySlug(demo.slug()).orElseGet(() -> {
                Categorie nouvelle = new Categorie(demo.nom(), demo.slug());
                nouvelle.setParent(demo.parent() == null ? null : exiger(categories, demo.parent(), "catégorie"));
                nouvelle.setPosition(demo.position());
                nouvelle.setDescription(demo.description());
                nouvelle.setImageUrl(image(demo.image()));
                nouvelle.setCategorieGoogle(demo.categorieGoogle());
                compteurs.categories++;
                return categorieDepot.save(nouvelle);
            });
            categories.put(demo.slug(), categorie);
            importerDefinitions(categorie, demo.caracteristiques());
        }
        return categories;
    }

    private void importerDefinitions(Categorie categorie, List<DefinitionDemo> definitions) {
        Map<String, DefinitionCaracteristique> existantes = definitionsParCle(categorie);
        int ordre = 0;
        for (DefinitionDemo demo : definitions) {
            if (!existantes.containsKey(demo.cle())) {
                var definition = new DefinitionCaracteristique(categorie, demo.cle(), demo.libelle(), demo.type(), demo.groupe());
                definition.setUnite(demo.unite());
                if (demo.options() != null) {
                    definition.setOptions(new ArrayList<>(demo.options()));
                }
                definition.setFiltrable(demo.filtrable());
                definition.setCleRecherche(demo.cleRecherche());
                definition.setOrdre(ordre);
                affecterCarte(definition, demo);
                definitionDepot.save(definition);
            } else {
                // Base importée avant la V13 : complète la carte, sans écraser un réglage de l'admin
                DefinitionCaracteristique existante = existantes.get(demo.cle());
                if (existante.getOrdreCarte() == null && existante.getLibelleCourt() == null
                        && demo.ordreCarte() != null) {
                    affecterCarte(existante, demo);
                }
            }
            ordre++;
        }
    }

    private static void affecterCarte(DefinitionCaracteristique definition, DefinitionDemo demo) {
        definition.setOrdreCarte(demo.ordreCarte() == null ? null : demo.ordreCarte().shortValue());
        definition.setLibelleCourt(demo.libelleCourt());
    }

    private Map<String, DefinitionCaracteristique> definitionsParCle(Categorie categorie) {
        Map<String, DefinitionCaracteristique> parCle = new HashMap<>();
        if (categorie.getId() != null) {
            definitionDepot.findByCategorieIdOrderByGroupeAscOrdreAsc(categorie.getId())
                    .forEach(definition -> parCle.put(definition.getCle(), definition));
        }
        return parCle;
    }

    private void importerProduits(Catalogue catalogue, Map<String, Marque> marques, Map<String, Categorie> categories,
                                  Compteurs compteurs) {
        for (ProduitDemo demo : catalogue.produits()) {
            if (produitDepot.existsBySlug(demo.slug())) {
                continue;
            }
            Categorie categorie = exiger(categories, demo.categorie(), "catégorie");
            Map<String, DefinitionCaracteristique> definitions = definitionsParCle(categorie);

            Produit produit = new Produit(demo.nom(), demo.slug(), exiger(marques, demo.marque(), "marque"), categorie);
            produit.setEtat(demo.etat());
            produit.setGarantieMois(demo.garantieMois());
            produit.setMpn(demo.mpn());
            produit.setMisEnAvant(demo.misEnAvant());
            produit.setClasseLivraison(demo.classeLivraison());
            produit.setDescriptionCourte(demo.descriptionCourte());
            produit.setDescriptionLongue(demo.descriptionLongue());
            produit.ajouterMedia(TypeMedia.IMAGE, image(demo.image()), demo.nom() + " (image de démonstration)");
            Map<VarianteProduit, VarianteDemo> variantes = new LinkedHashMap<>();
            for (VarianteDemo varianteDemo : demo.variantes()) {
                VarianteProduit variante = produit.ajouterVariante(
                        varianteDemo.sku(), varianteDemo.libelle(), varianteDemo.prix(), varianteDemo.stock());
                variante.setAttributs(new LinkedHashMap<>(varianteDemo.attributs()));
                variante.setPrixBarre(varianteDemo.prixBarre());
                variante.setPoidsGrammes(varianteDemo.poidsGrammes());
                variante.setClasseLivraison(varianteDemo.classeLivraison());
                variantes.put(variante, varianteDemo);
                compteurs.variantes++;
            }
            // Produit et variantes d'abord : une valeur propre à une variante doit viser une variante
            // déjà en base (voir Produit.ajouterCaracteristique)
            produitDepot.save(produit);
            affecterCaracteristiques(produit, null, demo.caracteristiques(), definitions, demo.slug());
            variantes.forEach((variante, varianteDemo) -> affecterCaracteristiques(
                    produit, variante, varianteDemo.caracteristiques(), definitions, varianteDemo.sku()));
            enregistrerStockInitial(produit);
            compteurs.produits++;
        }
    }

    private void affecterCaracteristiques(Produit produit, VarianteProduit variante, Map<String, Object> valeurs,
                                          Map<String, DefinitionCaracteristique> definitions, String reference) {
        if (valeurs == null) {
            return;
        }
        valeurs.forEach((cle, valeur) -> {
            DefinitionCaracteristique definition = definitions.get(cle);
            if (definition == null) {
                throw new IllegalStateException("Données de démonstration : caractéristique « %s » inconnue pour %s (catégorie %s)"
                        .formatted(cle, reference, produit.getCategorie().getSlug()));
            }
            ValeurCaracteristique cible = produit.ajouterCaracteristique(definition);
            cible.setVariante(variante);
            switch (definition.getType()) {
                case NOMBRE -> cible.setValeurNombre(new BigDecimal(valeur.toString()));
                case BOOLEEN -> cible.setValeurBooleen((Boolean) valeur);
                case TEXTE, LISTE -> cible.setValeurTexte(valeur.toString());
            }
        });
    }

    /** Journal du stock cohérent dès le départ : une entrée par variante en stock. */
    private void enregistrerStockInitial(Produit produit) {
        for (VarianteProduit variante : produit.getVariantes()) {
            if (variante.getStock() > 0) {
                mouvementDepot.save(new MouvementStock(variante, variante.getStock(), variante.getStock(),
                        TypeMouvementStock.ENTREE, "Stock initial (données de démonstration)", null, AUTEUR));
            }
        }
    }

    // ------------------------------------------------------------------------------------------
    // Site : paramètres, livraison, pages, bannières, codes promo, articles, collections
    // ------------------------------------------------------------------------------------------

    private static boolean notBlank(String valeur) {
        return valeur != null && !valeur.isBlank();
    }

    private void importerSite(Site site, Map<String, Categorie> categories, Compteurs compteurs) {
        ParametresSite parametres = parametresDepot.lire();
        // Ne remplace pas des paramètres déjà saisis dans l'admin
        if (parametres.getWhatsapp() == null) {
            var demo = site.parametres();
            parametres.setTelephone(demo.telephone());
            parametres.setWhatsapp(demo.whatsapp());
            parametres.setEmail(demo.email());
            parametres.setAdresse(demo.adresse());
            parametres.setHoraires(demo.horaires());
            parametres.getLiensReseauxSociaux().putAll(demo.liensReseauxSociaux());
            compteurs.autres++;
        }
        // Identifiants de suivi factices, seulement si l'équipe n'en a saisi aucun
        if (parametres.getIdGoogleTagManager() == null && notBlank(proprietes.idGoogleTagManager())) {
            parametres.setIdGoogleTagManager(proprietes.idGoogleTagManager());
            compteurs.autres++;
        }
        if (parametres.getIdPixelMeta() == null && notBlank(proprietes.idPixelMeta())) {
            parametres.setIdPixelMeta(proprietes.idPixelMeta());
            compteurs.autres++;
        }
        // Paiement en plusieurs fois : un numéro marchand fictif pour pouvoir tester l'encaissement à la main, et les
        // deux modes ouverts, seulement tant que rien n'a été réglé dans l'admin (version 0)
        if (parametres.getNumeroMarchandWave() == null && parametres.getNumeroMarchandOrangeMoney() == null) {
            parametres.setNumeroMarchandWave("77 000 00 00");
        }
        jdbc.sql("update reglage_echeancier set acompte_actif = true, echelonne_actif = true, credit_prevu = true "
                + "where id = 1 and version = 0").update();
        // Promesses commerciales (V13) : seulement si l'équipe n'en a saisi aucune
        if (parametres.getMessageBarreSuperieure() == null && parametres.getElementsConfiance().isEmpty()) {
            parametres.setMessageBarreSuperieure(site.parametres().messageBarreSuperieure());
            parametres.getElementsConfiance().addAll(site.parametres().elementsConfiance());
            compteurs.autres++;
        }
        // Délai de la fiche produit (V14) : seulement s'il n'a pas été saisi
        if (parametres.getDelaiLivraison() == null) {
            parametres.setDelaiLivraison(site.parametres().delaiLivraison());
            compteurs.autres++;
        }

        for (ZoneDemo demo : site.zones()) {
            if (!zoneDepot.existsByNom(demo.nom())) {
                ZoneLivraison zone = new ZoneLivraison(demo.nom(), demo.tarif(), demo.delaiJours());
                zone.getVillesQuartiers().addAll(demo.villesQuartiers());
                zone.setInstallationDisponible(Boolean.TRUE.equals(demo.installationDisponible()));
                if (demo.delaiInstallationJours() != null) {
                    zone.setDelaiInstallationJours(demo.delaiInstallationJours());
                }
                if (demo.capaciteCreneau() != null) {
                    zone.setCapaciteCreneau(demo.capaciteCreneau());
                }
                if (demo.supplementDeplacement() != null) {
                    zone.setSupplementDeplacement(demo.supplementDeplacement());
                }
                zoneDepot.save(zone);
                compteurs.autres++;
            }
        }

        for (PageDemo demo : site.pages()) {
            if (!pageDepot.existsBySlug(demo.slug())) {
                String contenu = demo.contenu() != null ? demo.contenu() : CONTENU_PAGE_PAR_DEFAUT;
                pageDepot.save(new PageStatique(demo.slug(), demo.titre(), contenu));
                compteurs.autres++;
            }
        }

        for (BanniereDemo demo : site.bannieres()) {
            String imageOrdinateur = image(demo.image() + "-ordinateur");
            if (!banniereDepot.existsByImageOrdinateurUrl(imageOrdinateur)) {
                Banniere banniere = new Banniere(demo.emplacement(), imageOrdinateur, image(demo.image() + "-mobile"),
                        demo.texteAlternatif());
                banniere.setTitre(demo.titre());
                banniere.setSousTitre(demo.sousTitre());
                banniere.setTexteBouton(demo.texteBouton());
                banniere.setLien(demo.lien());
                banniere.setPosition(demo.position());
                banniereDepot.save(banniere);
                compteurs.autres++;
            }
        }

        for (CodePromoDemo demo : site.codesPromo()) {
            if (codePromoDepot.trouverParCode(demo.code()).isEmpty()) {
                CodePromo code = new CodePromo(demo.code(), demo.type(), demo.valeur());
                code.setMontantMinimum(demo.montantMinimum());
                code.setUtilisationsMax(demo.utilisationsMax());
                code.setUtilisationsParClient(demo.utilisationsParClient());
                codePromoDepot.save(code);
                compteurs.autres++;
            }
        }

        for (ArticleDemo demo : site.articles()) {
            if (!articleDepot.existsBySlug(demo.slug())) {
                Article article = new Article(demo.titre(), demo.slug(), "La rédaction");
                article.setExtrait(demo.extrait());
                article.setContenu(demo.contenu());
                article.setImageCouverture(image(demo.image()));
                article.setCategorie(exiger(categories, demo.categorie(), "catégorie"));
                demo.produitsLies().forEach(slug -> article.getProduitsLies().add(produit(slug)));
                article.publier(horloge.instant());
                articleDepot.save(article);
                compteurs.autres++;
            }
        }

        for (CollectionDemo demo : site.collections()) {
            if (!collectionDepot.existsBySlug(demo.slug())) {
                Collection collection = new Collection(demo.titre(), demo.slug());
                collection.setDescription(demo.description());
                collection.setIndexable(demo.indexable());
                demo.produits().forEach(slug -> collection.getProduits().add(produit(slug)));
                collectionDepot.save(collection);
                compteurs.autres++;
            }
        }

        // Sans compte ni achat vérifié : ces avis ne se font pas passer pour de vrais
        for (AvisDemo demo : site.avis()) {
            Long produitId = produit(demo.produit()).getId();
            compteurs.autres += jdbc.sql("""
                    insert into avis (produit_id, nom_auteur, note, titre, commentaire, achat_verifie, statut)
                    select :p, :a, :n, :t, :c, false, 'APPROUVE'
                     where not exists (select 1 from avis where produit_id = :p and titre = :t)""")
                    .param("p", produitId).param("a", demo.auteur()).param("n", demo.note())
                    .param("t", demo.titre()).param("c", demo.commentaire()).update();
        }
    }

    // ------------------------------------------------------------------------------------------
    // Compte administrateur
    // ------------------------------------------------------------------------------------------

    /** Prestation de démonstration : code, nom, inclus, prix, créneaux, catégories, produits, obligatoire. */
    private record PrestationDemo(String code, String nom, String inclus, long prix, int creneaux,
                                  List<String> categories, List<String> produits, boolean obligatoire) {
    }

    private static final List<PrestationDemo> PRESTATIONS_DEMO = List.of(
            new PrestationDemo("INST-SPLIT-15", "Installation split mural jusqu'à 1,5 CV",
                    "3 m de liaison frigorifique, support mural, percement du mur, mise en service et essai",
                    45_000, 1, List.of("split-mural"),
                    List.of("samsung-split-inverter-windfree", "lg-split-dual-inverter", "hisense-split-classique",
                            "midea-split-inverter-xtreme", "haier-split-reconditionne"), false),
            new PrestationDemo("INST-SPLIT-25", "Installation split mural de 2 à 2,5 CV",
                    "3 m de liaison frigorifique, support mural, percement du mur, mise en service et essai",
                    60_000, 1, List.of("split-mural"), List.of("gree-split-fairy-inverter"), false),
            new PrestationDemo("INST-CASSETTE", "Installation climatiseur cassette",
                    "Fixation au plafond, liaison frigorifique jusqu'à 5 m, évacuation des condensats, mise en service",
                    150_000, 2, List.of("cassette"), List.of("midea-cassette-4-voies"), true),
            new PrestationDemo("INST-MACHINE-LAVER", "Installation machine à laver",
                    "Raccordement eau et évacuation, mise à niveau, premier cycle de contrôle",
                    15_000, 1, List.of("machines-a-laver"),
                    List.of("lg-machine-a-laver-frontale-inverter",
                            "samsung-machine-a-laver-a-chargement-par-le-dessus"), false),
            new PrestationDemo("RACC-CUISINIERE-GAZ", "Raccordement cuisinière gaz",
                    "Raccordement au gaz avec flexible conforme, contrôle d'étanchéité, réglage des brûleurs",
                    20_000, 1, List.of("cuisinieres"), List.of("beko-cuisiniere-4-feux-avec-four"), false),
            new PrestationDemo("MES-CHAMBRE-FROIDE", "Mise en service chambre froide standard",
                    "Montage des panneaux, groupe frigorifique, raccordement électrique, mise en température",
                    350_000, 2, List.of("chambres-froides"), List.of("froid-pro-chambre-froide-positive"), true));

    /** Code de la correction V63 dans {@code correction_demo} : appliquée une seule fois par base. */
    static final String CORRECTION_INSTALLATION_PAR_PUISSANCE = "installation-par-puissance-v63";

    /** Installation propre à une puissance : SKU et code de la prestation, ou {@code null} pour « sans installation ». */
    private record InstallationPuissance(String sku, String prestation) {
    }

    private static final List<InstallationPuissance> INSTALLATION_PAR_PUISSANCE = List.of(
            new InstallationPuissance("SAM-WF-2CV", "INST-SPLIT-25"), new InstallationPuissance("SAM-WF-25CV", "INST-SPLIT-25"),
            new InstallationPuissance("LG-DI-2CV", "INST-SPLIT-25"), new InstallationPuissance("HIS-CL-2CV", "INST-SPLIT-25"),
            new InstallationPuissance("MID-XT-2CV", "INST-SPLIT-25"), new InstallationPuissance("GRE-FA-25CV", "INST-SPLIT-25"),
            new InstallationPuissance("GRE-FA-1CV", "INST-SPLIT-15"),
            // 3 CV : aucune prestation de démonstration ne couvre cette puissance, rien n'est inventé
            new InstallationPuissance("GRE-FA-3CV", null));

    /**
     * Corrige la démonstration (V63) : un split de 2 ou 2,5 CV s'installait au prix d'un 1,5 CV. Sur une base neuve comme
     * sur une base déjà chargée, la correction ne s'applique qu'une fois : son code est inscrit dans
     * {@code correction_demo} dans la même transaction que les mises à jour (deux démarrages simultanés : un seul
     * l'inscrit, l'autre ne fait rien). Elle ne touche que ce qui est encore dans son état d'origine : une variante
     * sans réglage propre et dont l'installation n'a jamais été modifiée au journal (écran ou CSV), une prestation sans
     * plage de puissance. Un choix fait dans l'administration, même « celle du produit », n'est donc jamais écrasé : ni à
     * ce passage, ni aux démarrages suivants.
     */
    private void corrigerInstallationParPuissance(Compteurs compteurs) {
        int inscrite = jdbc.sql("""
                        insert into correction_demo (code, appliquee_le) values (:code, :le) on conflict (code) do nothing""")
                .param("code", CORRECTION_INSTALLATION_PAR_PUISSANCE)
                .param("le", java.sql.Timestamp.from(horloge.instant())).update();
        if (inscrite == 0) {
            return;
        }
        jdbc.sql("""
                update prestation set puissance_cv_max = 1.5
                 where code = 'INST-SPLIT-15' and puissance_cv_min is null and puissance_cv_max is null""").update();
        jdbc.sql("""
                update prestation set puissance_cv_min = 2, puissance_cv_max = 2.5
                 where code = 'INST-SPLIT-25' and puissance_cv_min is null and puissance_cv_max is null""").update();
        int corrigees = 0;
        for (InstallationPuissance e : INSTALLATION_PAR_PUISSANCE) {
            corrigees += jdbc.sql("""
                            update variante_produit v
                               set prestation_id = (select id from prestation where code = :prestation and actif),
                                   sans_installation = :sans
                             where v.sku = :sku and v.prestation_id is null and not v.sans_installation
                               and (:sans or exists (select 1 from prestation where code = :prestation and actif))
                               and not exists (select 1 from journal_administration j
                                                where j.action = 'VARIANTE_INSTALLATION_MODIFIEE'
                                                  and j.entite_id = v.id::text)
                               and not exists (select 1 from produit p where p.id = v.produit_id and p.installation_obligatoire)
                            """).param("prestation", e.prestation(), java.sql.Types.VARCHAR).param("sans", e.prestation() == null)
                    .param("sku", e.sku()).update();
        }
        if (corrigees > 0) {
            compteurs.autres++;
            log.info("Démonstration : installation réglée par puissance pour {} variante(s)", corrigees);
        }
    }

    /** Prestations, suppléments et produits qui les proposent (démonstration : créés une fois, jamais réécrits). */
    private void importerInstallation(Map<String, Categorie> categories, Compteurs compteurs) {
        for (PrestationDemo demo : PRESTATIONS_DEMO) {
            Prestation prestation = prestationDepot.findByCode(demo.code()).orElse(null);
            if (prestation == null) {
                prestation = new Prestation(demo.code(), demo.nom(), demo.prix());
                prestation.setInclus(demo.inclus());
                prestation.setDureeCreneaux(demo.creneaux());
                for (String slug : demo.categories()) {
                    prestation.getCategorieIds().add(exiger(categories, slug, "catégorie").getId());
                }
                prestation = prestationDepot.save(prestation);
                compteurs.autres++;
                for (String slug : demo.produits()) {
                    Produit produit = produit(slug);
                    if (produit.getPrestation() == null) {
                        produit.setPrestation(prestation);
                        produit.setInstallationObligatoire(demo.obligatoire());
                        // Une chambre froide se vend après étude : sur devis
                        produit.setSurDevis("MES-CHAMBRE-FROIDE".equals(demo.code()));
                    }
                }
            }
        }
        if (supplementDepot.count() == 0) {
            for (Object[] s : new Object[][] {
                    {"LIAISON-METRE", "Mètre de liaison frigorifique supplémentaire", "mètre", 8_000L},
                    {"SUPPORT-TOITURE", "Support sur toiture ou terrasse", "support", 25_000L},
                    {"PERCEMENT-BETON", "Percement de mur en béton armé", "percement", 10_000L}}) {
                Supplement supplement = new Supplement((String) s[0], (String) s[1], (long) s[3]);
                supplement.setUnite((String) s[2]);
                supplementDepot.save(supplement);
                compteurs.autres++;
            }
        }
    }

    private boolean creerAdmin() {
        String motDePasse = proprietes.adminMotDePasse();
        if (motDePasse == null || motDePasse.isBlank()) {
            log.warn("DEMO_ADMIN_MOT_DE_PASSE absent : le compte administrateur de démonstration n'est pas créé.");
            return false;
        }
        if (motDePasse.length() < LONGUEUR_MIN_MOT_DE_PASSE_ADMIN) {
            throw new IllegalStateException("DEMO_ADMIN_MOT_DE_PASSE doit contenir au moins %d caractères."
                    .formatted(LONGUEUR_MIN_MOT_DE_PASSE_ADMIN));
        }
        var existant = utilisateurDepot.trouverParEmail(proprietes.adminEmail());
        if (existant.isPresent()) {
            preEnroler(existant.get(), secondFacteur.secretFixeDemo());
            return false;
        }
        Utilisateur admin = new Utilisateur(proprietes.adminEmail(), encodeurMotDePasse.encode(motDePasse),
                "Admin", "Démo");
        admin.setRole(Role.SUPER_ADMIN);
        admin.setEmailVerifie(true);
        utilisateurDepot.save(admin);
        preEnroler(admin, secondFacteur.secretFixeDemo());
        log.info("Compte administrateur de démonstration créé : {}", admin.getEmail());
        return true;
    }

    /**
     * Second facteur d'un compte de démonstration avec un secret fixe (DEMO_*_TOTP_SECRET) : la CI de performance et les
     * captures calculent le code TOTP sans passer par l'enrôlement. Sans cette variable, le compte s'enrôle à sa première
     * connexion comme tout compte de l'équipe. Le démarrage est refusé en production quand la variable est définie
     * ({@code VerificationSecretTotpDemo}).
     */
    private void preEnroler(Utilisateur compte, String secret) {
        if (secret == null || secret.isBlank() || compte.secondFacteurActif()) {
            return;
        }
        compte.activerSecondFacteur(chiffrement.chiffrer(secret.strip(), compte.getId()), horloge.instant());
        compte.confirmerCodesSecours(horloge.instant());
        utilisateurDepot.save(compte);
        log.warn("Second facteur du compte de démonstration pré-enrôlé avec un secret FIXE (jamais en production).");
    }

    /**
     * Technicien de démonstration : compétent pour toutes les prestations et présent dans les zones avec installation.
     * Créé une seule fois : un compte désactivé ou des compétences modifiées depuis l'admin restent tels quels.
     */
    private void creerTechnicien(Compteurs compteurs) {
        String motDePasse = proprietes.technicienMotDePasse();
        if (motDePasse == null || motDePasse.isBlank()) {
            return;
        }
        if (motDePasse.length() < LONGUEUR_MIN_MOT_DE_PASSE_ADMIN) {
            throw new IllegalStateException("DEMO_TECHNICIEN_MOT_DE_PASSE doit contenir au moins %d caractères."
                    .formatted(LONGUEUR_MIN_MOT_DE_PASSE_ADMIN));
        }
        if (utilisateurDepot.emailExiste(proprietes.technicienEmail())) {
            return;
        }
        Utilisateur technicien = new Utilisateur(proprietes.technicienEmail(), encodeurMotDePasse.encode(motDePasse),
                "Modou", "Démo");
        technicien.setRole(Role.TECHNICIEN);
        technicien.setEmailVerifie(true);
        // Écrit aussi les prestations et les zones en attente, lues ensuite en SQL
        utilisateurDepot.saveAndFlush(technicien);
        preEnroler(technicien, secondFacteur.secretFixeDemoTechnicien());
        jdbc.sql("insert into technicien_competence (technicien_id, prestation_id) select :t, id from prestation")
                .param("t", technicien.getId()).update();
        jdbc.sql("""
                insert into technicien_zone (technicien_id, zone_id)
                select :t, id from zone_livraison where installation_disponible""")
                .param("t", technicien.getId()).update();
        compteurs.autres++;
        log.info("Compte technicien de démonstration créé : {}", technicien.getEmail());
    }

    /** Compte client vérifié, dédié aux mesures Lighthouse connectées : jamais utilisé pour autre chose. */
    private void creerClient() {
        String motDePasse = proprietes.clientMotDePasse();
        if (motDePasse == null || motDePasse.isBlank() || utilisateurDepot.emailExiste(proprietes.clientEmail())) {
            return;
        }
        if (motDePasse.length() < LONGUEUR_MIN_MOT_DE_PASSE_ADMIN) {
            throw new IllegalStateException("DEMO_CLIENT_MOT_DE_PASSE doit contenir au moins %d caractères."
                    .formatted(LONGUEUR_MIN_MOT_DE_PASSE_ADMIN));
        }
        Utilisateur client = new Utilisateur(proprietes.clientEmail(), encodeurMotDePasse.encode(motDePasse),
                "Awa", "Démo");
        client.setEmailVerifie(true);
        utilisateurDepot.save(client);
        log.info("Compte client de démonstration créé : {}", client.getEmail());
    }

    // ------------------------------------------------------------------------------------------

    /** Packs de démonstration (créés une fois, jamais réécrits) : l'un avec installation, l'autre sans. */
    private void importerPacks(Compteurs compteurs) {
        if (!packDepot.existsBySkuIgnoreCase("PACK-CLIM-CHAMBRE")) {
            Pack pack = new Pack("Pack climatisation chambre", "pack-climatisation-chambre", "PACK-CLIM-CHAMBRE", 365_000);
            pack.setDescriptionCourte("Climatiseur LG Dual Inverter 1,5 CV et sa pose par nos techniciens.");
            pack.setDescription("Pour une chambre ou un bureau de 15 à 22 m².\n"
                    + "La pose est faite par nos techniciens, à la date choisie à la commande.");
            pack.setActif(true);
            pack.ajouter(variante("lg-split-dual-inverter", "LG-DI-15CV"), 1);
            pack.ajouter(prestationDepot.findByCode("INST-SPLIT-15").orElseThrow(), 1);
            packDepot.save(pack);
            compteurs.autres++;
        }
        if (!packDepot.existsBySkuIgnoreCase("PACK-CUISINE")) {
            Pack pack = new Pack("Pack équipement cuisine", "pack-equipement-cuisine", "PACK-CUISINE", 619_000);
            pack.setDescriptionCourte("Réfrigérateur deux portes, cuisinière 4 feux et micro-ondes.");
            pack.setActif(true);
            pack.ajouter(variante("lg-refrigerateur-deux-portes-smart-inverter", "LG-2P-335"), 1);
            pack.ajouter(variante("beko-cuisiniere-4-feux-avec-four", "BEK-C4-INO"), 1);
            pack.ajouter(variante("samsung-micro-ondes-avec-gril", "SAM-MO-28"), 1);
            packDepot.save(pack);
            compteurs.autres++;
        }
    }

    private VarianteProduit variante(String slug, String sku) {
        return produit(slug).getVariantes().stream().filter(v -> v.getSku().equals(sku)).findFirst().orElseThrow(
                () -> new IllegalStateException("Données de démonstration : variante « %s » introuvable".formatted(sku)));
    }

    private Produit produit(String slug) {
        return produitDepot.findBySlug(slug).orElseThrow(
                () -> new IllegalStateException("Données de démonstration : produit « %s » introuvable".formatted(slug)));
    }

    private static <T> T exiger(Map<String, T> index, String slug, String nature) {
        T valeur = index.get(slug);
        if (valeur == null) {
            throw new IllegalStateException("Données de démonstration : %s « %s » introuvable".formatted(nature, slug));
        }
        return valeur;
    }

    static String image(String nom) {
        return DOSSIER_IMAGES + nom + ".webp";
    }

    private <T> T lire(String chemin, Class<T> type) {
        // Strict : une faute de frappe dans un nom de champ doit arrêter le chargement
        JsonMapper strict = jsonMapper.rebuild().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
        try (InputStream flux = new ClassPathResource(chemin).getInputStream()) {
            return strict.readValue(flux, type);
        } catch (IOException e) {
            throw new IllegalStateException("Lecture impossible de " + chemin, e);
        }
    }

    private static final class Compteurs {
        private int marques;
        private int categories;
        private int produits;
        private int variantes;
        private int autres;
    }
}
