package sn.boutique.catalogue.service;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import sn.boutique.catalogue.depot.CategorieDepot;
import sn.boutique.catalogue.depot.MarqueDepot;
import sn.boutique.catalogue.depot.ProduitDepot;
import sn.boutique.catalogue.depot.VarianteProduitDepot;
import sn.boutique.catalogue.evenement.DonneesPubliquesModifiees;
import sn.boutique.catalogue.modele.Categorie;
import sn.boutique.catalogue.modele.ClasseLivraison;
import sn.boutique.catalogue.modele.EtatProduit;
import sn.boutique.catalogue.modele.Marque;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.installation.modele.Prestation;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.html.NettoyeurHtml;
import sn.boutique.noyau.texte.Slugs;

/**
 * Import CSV du catalogue : aperçu des changements, puis application. Une ligne = une variante, identifiée par son SKU.
 * <p>
 * L'aperçu et l'application exécutent <strong>exactement le même traitement</strong> ; l'aperçu annule ses écritures
 * (transaction par produit, retour arrière). Rejouer le même fichier ne change donc rien : toutes les lignes sortent
 * « inchangées ». Une ligne en erreur n'empêche pas les autres ; chaque produit est écrit dans sa propre transaction.
 * <p>
 * Caractéristiques : colonnes {@code car_<clé>} pour le produit, {@code var_<clé>} pour la variante de la ligne.
 * <p>
 * Règles : une cellule vide laisse la valeur inchangée ; le stock et la publication ne s'importent pas (colonnes
 * {@code stock} et {@code publie} ignorées avec un avertissement) ; les nouveaux produits naissent en brouillon ; aucune
 * URL d'image n'est acceptée (les images passent par l'écran des médias : pas de téléchargement depuis un lien, donc pas
 * de SSRF) ; le prix, le prix barré, l'activation d'une variante et la création d'une variante sont réservés à
 * l'administration ; le SKU ne change que par {@code ancien_sku} et seulement s'il n'est pas figé.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ImportCatalogueService {

    public enum Statut { CREE, MODIFIE, INCHANGE, ERREUR }

    public record Changement(String champ, String avant, String apres) {
    }

    public record LigneRapport(int ligne, String sku, String produit, Statut statut, List<Changement> changements,
                               String code, String erreur) {
    }

    public record Rapport(boolean applique, String empreinte, int lignes, int creees, int modifiees, int inchangees,
                          int erreurs, List<String> avertissements, List<LigneRapport> details) {
    }

    static final Set<String> COLONNES_PRODUIT = Set.of("nom", "marque", "categorie", "etat", "garantie_mois", "gtin", "mpn",
            "description_courte", "description_longue", "meta_titre", "meta_description", "classe_livraison", "prestation");
    static final Set<String> COLONNES_VARIANTE = Set.of("libelle_variante", "attributs", "prix", "prix_barre",
            "poids_grammes", "quantite_max", "seuil_alerte", "variante_active", "variante_gtin", "variante_mpn",
            "variante_classe_livraison", "variante_prestation", "sur_commande", "delai_sur_commande_jours");
    private static final Set<String> COLONNES_IGNOREES = Set.of("stock", "publie");
    static final String PREFIXE_CARACTERISTIQUE = "car_";
    /** Valeur propre à la variante de la ligne (puissance, capacité…) : elle remplace celle du produit. */
    static final String PREFIXE_CARACTERISTIQUE_VARIANTE = "var_";
    private static final long PRIX_MAX = 1_000_000_000L;
    private static final Pattern GTIN = Pattern.compile("^[0-9]{8,14}$");

    private final ProduitDepot produitDepot;
    private final VarianteProduitDepot varianteDepot;
    private final MarqueDepot marqueDepot;
    private final CategorieDepot categorieDepot;
    private final ProduitAdminService produitAdmin;
    private final VarianteAdminService varianteAdmin;
    private final CaracteristiquesAdmin caracteristiques;
    private final ProprietesImportCatalogue proprietes;
    private final TransactionTemplate transaction;
    private final ApplicationEventPublisher evenements;
    private final JdbcClient jdbc;
    private final ReglageInstallationVariante reglageInstallation;
    private final sn.boutique.administration.journal.JournalAdministration journal;

    /** Une ligne du fichier, lue et rattachée à ses colonnes (cellules vides absentes). */
    private record Entree(int ligne, String sku, String ancienSku, String produit, Map<String, String> champs,
                          Map<String, String> caracteristiques, Map<String, String> caracteristiquesVariante) {
    }

    /** Le contenu est d'abord contrôlé (taille, encodage, colonnes), puis traité produit par produit. */
    public Rapport traiter(byte[] contenu, boolean appliquer, String empreinteAttendue, boolean administration) {
        if (contenu == null || contenu.length == 0) {
            throw new RegleMetierException("IMPORT_VIDE", "Le fichier est vide.");
        }
        if (contenu.length > proprietes.tailleMax().toBytes()) {
            throw new RegleMetierException("IMPORT_TROP_VOLUMINEUX", "Le fichier pèse %d Ko : l'import en accepte %d Ko au plus."
                    .formatted(contenu.length / 1024, proprietes.tailleMax().toKilobytes()));
        }
        String empreinte = sha256(contenu);
        if (appliquer && !empreinte.equalsIgnoreCase(empreinteAttendue == null ? "" : empreinteAttendue.strip())) {
            throw new RegleMetierException("FICHIER_DIFFERENT",
                    "Le fichier envoyé n'est pas celui dont vous avez vu l'aperçu : refaites l'aperçu avant d'appliquer.");
        }
        LecteurCsv.Table table = LecteurCsv.lire(contenu, proprietes.lignesMax());
        List<String> avertissements = new ArrayList<>(table.avertissements());
        Map<String, Integer> colonnes = colonnes(table.entetes(), avertissements);

        List<LigneRapport> details = new ArrayList<>();
        Map<String, List<Entree>> groupes = new LinkedHashMap<>();
        Map<String, Integer> skuVus = new HashMap<>();
        for (LecteurCsv.Ligne ligne : table.lignes()) {
            Entree entree = entree(ligne, colonnes);
            String erreur = null;
            if (entree.sku().isEmpty()) {
                erreur = "Le SKU est vide.";
            } else if (entree.produit().isEmpty()) {
                erreur = "Le produit (produit_slug) est vide.";
            } else if (skuVus.putIfAbsent(entree.sku().toLowerCase(Locale.ROOT), ligne.numero()) != null) {
                erreur = "Le SKU « " + entree.sku() + " » est déjà dans le fichier, ligne "
                        + skuVus.get(entree.sku().toLowerCase(Locale.ROOT)) + ".";
            }
            if (erreur != null) {
                details.add(erreur(entree, "LIGNE_INVALIDE", erreur));
            } else {
                groupes.computeIfAbsent(entree.produit().toLowerCase(Locale.ROOT), k -> new ArrayList<>()).add(entree);
            }
        }

        Referentiels referentiels = new Referentiels(marqueDepot.findAll(), categorieDepot.findAll());
        for (List<Entree> groupe : groupes.values()) {
            details.addAll(traiterGroupe(groupe, referentiels, administration, appliquer));
        }
        details.sort(Comparator.comparingInt(LigneRapport::ligne));

        int creees = (int) details.stream().filter(d -> d.statut() == Statut.CREE).count();
        int modifiees = (int) details.stream().filter(d -> d.statut() == Statut.MODIFIE).count();
        int inchangees = (int) details.stream().filter(d -> d.statut() == Statut.INCHANGE).count();
        int erreurs = (int) details.stream().filter(d -> d.statut() == Statut.ERREUR).count();
        if (appliquer && creees + modifiees > 0) {
            evenements.publishEvent(new DonneesPubliquesModifiees("import CSV du catalogue"));
        }
        log.info("Import CSV du catalogue ({}) : {} lignes, {} créées, {} modifiées, {} inchangées, {} erreurs",
                appliquer ? "appliqué" : "aperçu", table.lignes().size(), creees, modifiees, inchangees, erreurs);
        return new Rapport(appliquer, empreinte, table.lignes().size(), creees, modifiees, inchangees, erreurs,
                avertissements, details);
    }

    /** Ce que paie le client ou ce qui se vend : prix, activation, installation, vente sur commande et son délai. */
    private static final Set<String> CHAMPS_SENSIBLES = Set.of("prix", "prix_barre", "variante_active",
            "variante_prestation", "produit.prestation", "sur_commande", "delai_sur_commande_jours");

    /**
     * Vrai si l'import change (ou crée avec) un prix, un prix barré, l'activation d'une variante ou une installation :
     * l'application exige alors un code TOTP récent. Un import de textes, de caractéristiques, de GTIN ou de MPN n'en demande pas.
     */
    public static boolean toucheLesPrixOuLaPublication(Rapport apercu) {
        return apercu.details().stream()
                .filter(ligne -> ligne.statut() == Statut.CREE || ligne.statut() == Statut.MODIFIE)
                .flatMap(ligne -> ligne.changements().stream())
                .anyMatch(changement -> CHAMPS_SENSIBLES.contains(changement.champ()));
    }

    // ------------------------------------------------------------------------------------------ colonnes

    private static Map<String, Integer> colonnes(List<String> entetes, List<String> avertissements) {
        Map<String, Integer> colonnes = new LinkedHashMap<>();
        List<String> inconnues = new ArrayList<>();
        List<String> ignorees = new ArrayList<>();
        for (int i = 0; i < entetes.size(); i++) {
            String entete = entetes.get(i);
            if (entete.isEmpty()) {
                continue;
            }
            if (colonnes.putIfAbsent(entete, i) != null) {
                throw new RegleMetierException("IMPORT_COLONNE_EN_DOUBLE", "La colonne « " + entete + " » est en double.");
            }
            boolean connue = entete.equals("sku") || entete.equals("ancien_sku") || entete.equals("produit_slug")
                    || COLONNES_PRODUIT.contains(entete) || COLONNES_VARIANTE.contains(entete)
                    || (entete.startsWith(PREFIXE_CARACTERISTIQUE) && entete.length() > PREFIXE_CARACTERISTIQUE.length())
                    || (entete.startsWith(PREFIXE_CARACTERISTIQUE_VARIANTE)
                            && entete.length() > PREFIXE_CARACTERISTIQUE_VARIANTE.length());
            if (COLONNES_IGNOREES.contains(entete)) {
                ignorees.add(entete);
            } else if (!connue) {
                inconnues.add(entete);
            }
        }
        if (!inconnues.isEmpty()) {
            throw new RegleMetierException("IMPORT_COLONNE_INCONNUE",
                    "Colonne(s) inconnue(s) : " + String.join(", ", inconnues) + ". Une faute de frappe dans un en-tête "
                            + "empêcherait d'importer la colonne : corrigez l'en-tête.");
        }
        if (!colonnes.containsKey("sku") || !colonnes.containsKey("produit_slug")) {
            throw new RegleMetierException("IMPORT_COLONNE_MANQUANTE", "Les colonnes « sku » et « produit_slug » sont obligatoires.");
        }
        if (!ignorees.isEmpty()) {
            avertissements.add("Colonne(s) ignorée(s) : " + String.join(", ", ignorees) + ". Le stock se modifie par les "
                    + "mouvements de stock et la publication par l'écran du produit.");
        }
        return colonnes;
    }

    private static Entree entree(LecteurCsv.Ligne ligne, Map<String, Integer> colonnes) {
        Map<String, String> champs = new LinkedHashMap<>();
        Map<String, String> car = new LinkedHashMap<>();
        Map<String, String> carVariante = new LinkedHashMap<>();
        colonnes.forEach((nom, index) -> {
            String valeur = index < ligne.cellules().size() ? ligne.cellules().get(index).strip() : "";
            valeur = neutraliser(valeur);
            if (valeur.isEmpty() || nom.equals("sku") || nom.equals("ancien_sku") || nom.equals("produit_slug")) {
                return;
            }
            if (nom.startsWith(PREFIXE_CARACTERISTIQUE)) {
                car.put(nom.substring(PREFIXE_CARACTERISTIQUE.length()), valeur);
            } else if (nom.startsWith(PREFIXE_CARACTERISTIQUE_VARIANTE)) {
                carVariante.put(nom.substring(PREFIXE_CARACTERISTIQUE_VARIANTE.length()), valeur);
            } else if (!COLONNES_IGNOREES.contains(nom)) {
                champs.put(nom, valeur);
            }
        });
        return new Entree(ligne.numero(), texte(ligne, colonnes, "sku"), texte(ligne, colonnes, "ancien_sku"),
                texte(ligne, colonnes, "produit_slug"), champs, car, carVariante);
    }

    private static String texte(LecteurCsv.Ligne ligne, Map<String, Integer> colonnes, String nom) {
        Integer index = colonnes.get(nom);
        return index == null || index >= ligne.cellules().size() ? "" : neutraliser(ligne.cellules().get(index).strip());
    }

    /** Retire l'apostrophe que l'export ajoute devant un texte commençant par = + - @ (aller-retour sans déformation). */
    private static String neutraliser(String valeur) {
        return valeur.length() > 1 && valeur.charAt(0) == '\'' && "=+-@\t\r".indexOf(valeur.charAt(1)) >= 0
                ? valeur.substring(1) : valeur;
    }

    // ------------------------------------------------------------------------------------------ traitement

    private List<LigneRapport> traiterGroupe(List<Entree> groupe, Referentiels referentiels, boolean administration,
                                             boolean appliquer) {
        try {
            return transaction.execute(statut -> {
                List<LigneRapport> lignes = new TraitementProduit(groupe, referentiels, administration, appliquer).executer();
                if (!appliquer || lignes.stream().allMatch(l -> l.statut() == Statut.ERREUR)) {
                    statut.setRollbackOnly();
                }
                return lignes;
            });
        } catch (RuntimeException e) {
            log.warn("Import CSV : produit « {} » non traité", groupe.get(0).produit(), e);
            return groupe.stream().map(entree -> erreur(entree, "ERREUR_INATTENDUE",
                    "Ce produit n'a pas pu être enregistré (" + e.getClass().getSimpleName() + "). Rien n'a été modifié pour lui."))
                    .toList();
        }
    }

    private static LigneRapport erreur(Entree entree, String code, String message) {
        return new LigneRapport(entree.ligne(), entree.sku(), entree.produit(), Statut.ERREUR, List.of(), code, message);
    }

    /** Marques et catégories retrouvées par slug ou par nom, sans tenir compte des accents ni de la casse. */
    private static final class Referentiels {
        private final Map<String, List<Marque>> marques = new HashMap<>();
        private final Map<String, List<Categorie>> categories = new HashMap<>();

        Referentiels(List<Marque> toutesMarques, List<Categorie> toutesCategories) {
            toutesMarques.forEach(m -> {
                marques.computeIfAbsent(cle(m.getSlug()), k -> new ArrayList<>()).add(m);
                marques.computeIfAbsent(cle(m.getNom()), k -> new ArrayList<>()).add(m);
            });
            toutesCategories.forEach(c -> {
                categories.computeIfAbsent(cle(c.getSlug()), k -> new ArrayList<>()).add(c);
                categories.computeIfAbsent(cle(c.getNom()), k -> new ArrayList<>()).add(c);
            });
        }

        Marque marque(String texte) {
            return unique(marques.get(cle(texte)), "marque", texte, Marque::getId);
        }

        Categorie categorie(String texte) {
            return unique(categories.get(cle(texte)), "categorie", texte, Categorie::getId);
        }

        private static <T> T unique(List<T> trouvees, String nature, String texte, java.util.function.Function<T, Long> id) {
            if (trouvees == null || trouvees.isEmpty()) {
                throw new RegleMetierException("REFERENCE_INCONNUE", "La " + nature + " « " + texte + " » n'existe pas "
                        + "(indiquez son nom ou son slug).");
            }
            if (trouvees.stream().map(id).distinct().count() > 1) {
                throw new RegleMetierException("REFERENCE_AMBIGUE", "La " + nature + " « " + texte + " » désigne plusieurs "
                        + "éléments : indiquez son slug.");
            }
            return trouvees.get(0);
        }

        private static String cle(String texte) {
            return Normalizer.normalize(texte == null ? "" : texte, Normalizer.Form.NFD).replaceAll("\\p{M}+", "")
                    .strip().toLowerCase(Locale.ROOT);
        }
    }

    /** Traitement d'un produit et de ses variantes, dans la transaction ouverte par {@link #traiterGroupe}. */
    private final class TraitementProduit {
        private final List<Entree> entrees;
        private final Referentiels referentiels;
        private final boolean administration;
        private final boolean appliquer;
        private final String slug;
        /** Installations de variantes changées (SKU → ancien réglage), journalisées une fois les variantes en base. */
        private final Map<String, String> installationsChangees = new LinkedHashMap<>();
        /** Ancienne prestation du produit (code ou « AUCUNE ») si la colonne prestation l'a changée. */
        private String prestationProduitAvant;
        /** Valeurs propres aux variantes, validées ligne par ligne et écrites une fois les variantes en base. */
        private final Map<String, List<CaracteristiquesAdmin.Ecriture>> valeursVariantes = new LinkedHashMap<>();

        TraitementProduit(List<Entree> entrees, Referentiels referentiels, boolean administration, boolean appliquer) {
            this.entrees = entrees;
            this.referentiels = referentiels;
            this.administration = administration;
            this.appliquer = appliquer;
            this.slug = entrees.get(0).produit().toLowerCase(Locale.ROOT);
        }

        List<LigneRapport> executer() {
            // 1. Valeurs voulues pour le produit : celles des lignes, qui ne doivent pas se contredire
            Map<String, String> voulu = new LinkedHashMap<>();
            Map<String, String> voulues = new LinkedHashMap<>();
            Map<String, Integer> origine = new HashMap<>();
            Map<Integer, String> incoherences = new HashMap<>();
            for (Entree e : entrees) {
                fusionner(e, e.champs(), COLONNES_PRODUIT, voulu, origine, incoherences);
                Map<String, String> avecPrefixe = new LinkedHashMap<>();
                e.caracteristiques().forEach((cle, valeur) -> avecPrefixe.put(PREFIXE_CARACTERISTIQUE + cle, valeur));
                fusionner(e, avecPrefixe, null, voulues, origine, incoherences);
            }

            // 2. Le produit : existant, ou à créer en brouillon
            Optional<Produit> existant = produitDepot.findBySlug(slug);
            Produit produit;
            List<Changement> changementsProduit = new ArrayList<>();
            long versionLue = existant.map(Produit::getVersion).orElse(0L);
            try {
                produit = existant.isPresent() ? existant.get() : null;
                if (produit == null) {
                    produit = creer(voulu, voulues, changementsProduit);
                } else {
                    modifier(produit, voulu, voulues, changementsProduit);
                }
            } catch (RegleMetierException | ConflitException | org.springframework.security.access.AccessDeniedException e) {
                String code = e instanceof RegleMetierException r ? r.getCode()
                        : e instanceof ConflitException c ? c.getCode() : "ACCES_REFUSE";
                return entrees.stream().map(entree -> erreur(entree, code, e.getMessage())).toList();
            }

            // 3. Les variantes, ligne par ligne (une erreur n'arrête pas les autres lignes)
            List<LigneRapport> rapport = new ArrayList<>();
            boolean produitAttribue = false;
            for (Entree e : entrees) {
                if (incoherences.containsKey(e.ligne())) {
                    rapport.add(erreur(e, "PRODUIT_INCOHERENT", incoherences.get(e.ligne())));
                    continue;
                }
                List<Changement> changements = new ArrayList<>();
                try {
                    boolean cree = variante(produit, e, changements);
                    if (!produitAttribue) {
                        produitAttribue = true;
                        changementsProduit.forEach(c -> changements.add(0, new Changement("produit." + c.champ(), c.avant(), c.apres())));
                    }
                    Statut statut = cree ? Statut.CREE : changements.isEmpty() ? Statut.INCHANGE : Statut.MODIFIE;
                    rapport.add(new LigneRapport(e.ligne(), e.sku(), e.produit(), statut, changements, null, null));
                } catch (RegleMetierException | ConflitException | org.springframework.security.access.AccessDeniedException ex) {
                    String code = ex instanceof RegleMetierException r ? r.getCode()
                            : ex instanceof ConflitException c ? c.getCode() : "ACCES_REFUSE";
                    rapport.add(erreur(e, code, ex.getMessage()));
                }
            }
            if (rapport.stream().noneMatch(r -> r.statut() != Statut.ERREUR)) {
                return rapport; // rien d'exploitable dans ce groupe : aucune écriture
            }
            produitDepot.saveAndFlush(produit);
            if (!valeursVariantes.isEmpty()) {
                Produit enregistre = produit;
                valeursVariantes.forEach((sku, ecritures) -> caracteristiques.ecrire(enregistre,
                        varianteDepot.findBySkuIgnoreCase(sku).orElseThrow(), ecritures));
                produitDepot.saveAndFlush(produit);
            }
            if (appliquer) {
                // Ce que paie le client : ancienne et nouvelle valeur au journal (l'aperçu n'écrit rien)
                Produit enregistre = produit;
                if (prestationProduitAvant != null) {
                    journal.enregistrer("PRODUIT_INSTALLATION_MODIFIEE", "Produit", produit.getId(),
                            Map.of("installation", prestationProduitAvant), Map.of("installation", codePrestation(enregistre)));
                }
                installationsChangees.forEach((sku, avant) -> reglageInstallation.journaliser(
                        enregistre.getVariantes().stream().filter(v -> v.getSku().equalsIgnoreCase(sku)).findFirst().orElseThrow(),
                        avant));
            }
            if (existant.isPresent() && (!changementsProduit.isEmpty() || !valeursVariantes.isEmpty())
                    && produit.getVersion() == versionLue) {
                // Seules des collections ont changé : la version monte quand même (verrou optimiste des formulaires)
                jdbc.sql("update produit set version = version + 1 where id = :id").param("id", produit.getId()).update();
            }
            return rapport;
        }

        private void fusionner(Entree e, Map<String, String> champs, Set<String> permis, Map<String, String> voulu,
                               Map<String, Integer> origine, Map<Integer, String> incoherences) {
            champs.forEach((colonne, valeur) -> {
                if (permis != null && !permis.contains(colonne)) {
                    return;
                }
                String deja = voulu.putIfAbsent(colonne, valeur);
                if (deja == null) {
                    origine.put(colonne, e.ligne());
                } else if (!deja.equals(valeur)) {
                    incoherences.putIfAbsent(e.ligne(), "La colonne « " + colonne + " » a une autre valeur que la ligne "
                            + origine.get(colonne) + " pour le même produit.");
                }
            });
        }

        private Produit creer(Map<String, String> voulu, Map<String, String> voulues, List<Changement> changements) {
            if (!Slugs.valide(slug) || slug.length() > ProduitAdminService.LONGUEUR_SLUG) {
                throw new RegleMetierException("SLUG_INVALIDE", "Le produit « " + slug + " » n'existe pas et ne peut pas être "
                        + "créé : un slug ne contient que des minuscules, des chiffres et des tirets.");
            }
            for (String obligatoire : List.of("nom", "marque", "categorie")) {
                if (!voulu.containsKey(obligatoire)) {
                    throw new RegleMetierException("PRODUIT_INCOMPLET", "Le produit « " + slug + " » n'existe pas : pour le "
                            + "créer, renseignez nom, marque et categorie.");
                }
            }
            produitAdmin.verifierSlugLibre(slug, null);
            Marque marque = referentiels.marque(voulu.get("marque"));
            Categorie categorie = referentiels.categorie(voulu.get("categorie"));
            Produit produit = new Produit(texteMax("nom", voulu.get("nom"), 200), slug, marque, categorie);
            produit.setActif(false);
            produit.setEtat(etat(voulu.getOrDefault("etat", "NEUF")));
            produit.setGarantieMois(voulu.containsKey("garantie_mois") ? (int) entier("garantie_mois", voulu.get("garantie_mois"), 0, 120) : 0);
            String gtinProduit = gtin(voulu.get("gtin"));
            RegleGtin.verifierLibre(jdbc, gtinProduit, null);
            produit.setGtin(gtinProduit);
            produit.setMpn(texteMax("mpn", voulu.get("mpn"), 70));
            produit.setDescriptionCourte(texteMax("description_courte", voulu.get("description_courte"), 500));
            produit.setDescriptionLongue(voulu.get("description_longue"));
            produit.setMetaTitre(texteMax("meta_titre", voulu.get("meta_titre"), 70));
            produit.setMetaDescription(texteMax("meta_description", voulu.get("meta_description"), 170));
            produit.setClasseLivraison(classeLivraison("classe_livraison", voulu.get("classe_livraison")));
            if (voulu.containsKey("prestation")) {
                Prestation prestation = prestationProduit(voulu.get("prestation"), produit, categorie);
                if (prestation != null) {
                    produit.setPrestation(prestation);
                    prestationProduitAvant = ReglageInstallationVariante.AUCUNE;
                    changements.add(new Changement("prestation", null, prestation.getCode()));
                }
            }
            List<CaracteristiquesAdmin.ChangementValeur> valeurs = caracteristiques.fusionner(produit,
                    sansPrefixe(voulues), caracteristiques.applicables(categorie));
            changements.add(new Changement("nouveau produit", null, voulu.get("nom") + " (brouillon)"));
            valeurs.forEach(v -> changements.add(new Changement(v.libelle(), v.avant(), v.apres())));
            return produit;
        }

        private void modifier(Produit produit, Map<String, String> voulu, Map<String, String> voulues,
                              List<Changement> changements) {
            // Tout est lu et vérifié avant la première écriture : une valeur invalide ne laisse rien de modifié
            Marque marque = voulu.containsKey("marque") ? referentiels.marque(voulu.get("marque")) : produit.getMarque();
            Categorie categorie = voulu.containsKey("categorie") ? referentiels.categorie(voulu.get("categorie"))
                    : produit.getCategorie();
            String nom = voulu.containsKey("nom") ? texteMax("nom", voulu.get("nom"), 200) : produit.getNom();
            EtatProduit etat = voulu.containsKey("etat") ? etat(voulu.get("etat")) : produit.getEtat();
            int garantie = voulu.containsKey("garantie_mois") ? (int) entier("garantie_mois", voulu.get("garantie_mois"), 0, 120)
                    : produit.getGarantieMois();
            String gtin = voulu.containsKey("gtin") ? gtin(voulu.get("gtin")) : produit.getGtin();
            if (!Objects.equals(gtin, produit.getGtin())) {
                RegleGtin.verifierLibre(jdbc, gtin, produit.getId());
            }
            String mpn = voulu.containsKey("mpn") ? texteMax("mpn", voulu.get("mpn"), 70) : produit.getMpn();
            String courte = voulu.containsKey("description_courte")
                    ? texteMax("description_courte", voulu.get("description_courte"), 500) : produit.getDescriptionCourte();
            String longue = voulu.containsKey("description_longue")
                    ? NettoyeurHtml.descriptionProduit(voulu.get("description_longue")) : produit.getDescriptionLongue();
            String metaTitre = voulu.containsKey("meta_titre") ? texteMax("meta_titre", voulu.get("meta_titre"), 70)
                    : produit.getMetaTitre();
            String metaDescription = voulu.containsKey("meta_description")
                    ? texteMax("meta_description", voulu.get("meta_description"), 170) : produit.getMetaDescription();
            ClasseLivraison classe = voulu.containsKey("classe_livraison")
                    ? classeLivraison("classe_livraison", voulu.get("classe_livraison")) : produit.getClasseLivraison();
            if (!categorie.getId().equals(produit.getCategorie().getId())) {
                // Les valeurs propres à l'ancienne catégorie (produit ou variantes) : à retirer à la main dans la fiche
                List<String> perimees = caracteristiques.libellesInapplicables(produit, caracteristiques.applicables(categorie));
                if (!perimees.isEmpty()) {
                    throw new RegleMetierException("CARACTERISTIQUE_INAPPLICABLE", "Changer la catégorie laisserait des "
                            + "caractéristiques qui ne s'appliquent plus : " + String.join(", ", perimees)
                            + ". Retirez-les dans la fiche du produit d'abord.");
                }
            }
            Prestation prestation = voulu.containsKey("prestation")
                    ? prestationProduit(voulu.get("prestation"), produit, categorie) : produit.getPrestation();
            List<CaracteristiquesAdmin.ChangementValeur> valeurs = List.of();
            if (!voulues.isEmpty()) {
                Map<String, String> copie = sansPrefixe(voulues);
                // Validation sans écriture : la fusion écrit, mais le groupe entier est abandonné en cas d'erreur
                valeurs = caracteristiques.fusionner(produit, copie, caracteristiques.applicables(categorie));
            }

            comparer(changements, "marque", produit.getMarque().getNom(), marque.getNom(), !marque.getId().equals(produit.getMarque().getId()),
                    () -> produit.setMarque(marque));
            comparer(changements, "categorie", produit.getCategorie().getNom(), categorie.getNom(),
                    !categorie.getId().equals(produit.getCategorie().getId()), () -> produit.setCategorie(categorie));
            comparer(changements, "nom", produit.getNom(), nom, !nom.equals(produit.getNom()), () -> produit.setNom(nom));
            comparer(changements, "etat", produit.getEtat().name(), etat.name(), etat != produit.getEtat(), () -> produit.setEtat(etat));
            comparer(changements, "garantie_mois", String.valueOf(produit.getGarantieMois()), String.valueOf(garantie),
                    garantie != produit.getGarantieMois(), () -> produit.setGarantieMois(garantie));
            comparer(changements, "gtin", produit.getGtin(), gtin, !Objects.equals(gtin, produit.getGtin()), () -> produit.setGtin(gtin));
            comparer(changements, "mpn", produit.getMpn(), mpn, !Objects.equals(mpn, produit.getMpn()), () -> produit.setMpn(mpn));
            comparer(changements, "description_courte", court(produit.getDescriptionCourte()), court(courte),
                    !Objects.equals(courte, produit.getDescriptionCourte()), () -> produit.setDescriptionCourte(courte));
            comparer(changements, "description_longue", court(produit.getDescriptionLongue()), court(longue),
                    !Objects.equals(longue, produit.getDescriptionLongue()), () -> produit.setDescriptionLongue(longue));
            comparer(changements, "meta_titre", produit.getMetaTitre(), metaTitre, !Objects.equals(metaTitre, produit.getMetaTitre()),
                    () -> produit.setMetaTitre(metaTitre));
            comparer(changements, "meta_description", produit.getMetaDescription(), metaDescription,
                    !Objects.equals(metaDescription, produit.getMetaDescription()), () -> produit.setMetaDescription(metaDescription));
            comparer(changements, "classe_livraison", nom(produit.getClasseLivraison()), nom(classe),
                    classe != produit.getClasseLivraison(), () -> produit.setClasseLivraison(classe));
            String prestationAvant = codePrestation(produit);
            comparer(changements, "prestation", prestationAvant, prestation == null ? ReglageInstallationVariante.AUCUNE
                    : prestation.getCode(), !Objects.equals(prestation, produit.getPrestation()), () -> {
                        produit.setPrestation(prestation);
                        prestationProduitAvant = prestationAvant;
                    });
            valeurs.forEach(v -> changements.add(new Changement(v.libelle(), v.avant(), v.apres())));
        }

        /**
         * Colonne {@code prestation} (le produit) : le code d'une prestation, ou « AUCUNE ». Le changement est réservé à
         * l'administration et contrôlé comme dans la fiche (active, bonne catégorie, installation obligatoire).
         */
        private Prestation prestationProduit(String texte, Produit produit, Categorie categorie) {
            Prestation prestation = texte.strip().equalsIgnoreCase(ReglageInstallationVariante.AUCUNE) ? null
                    : reglageInstallation.prestationParCode(texte);
            if (Objects.equals(prestation, produit.getPrestation())) {
                return prestation;
            }
            if (!administration) {
                throw new org.springframework.security.access.AccessDeniedException("Le choix de l'installation d'un "
                        + "produit change ce que paie le client : il est réservé à l'administration.");
            }
            if (prestation != null) {
                if (!prestation.isActif()) {
                    throw new RegleMetierException("PRESTATION_INACTIVE",
                            "La prestation « %s » est désactivée : choisissez-en une autre.".formatted(prestation.getNom()));
                }
                ReglageInstallationVariante.verifierCategorie(prestation, categorie);
            }
            if (prestation == null && produit.isInstallationObligatoire()) {
                throw new RegleMetierException("INSTALLATION_OBLIGATOIRE_SANS_PRESTATION", "L'installation est obligatoire "
                        + "pour ce produit : il garde une prestation (retirez d'abord l'obligation dans sa fiche).");
            }
            return prestation;
        }

        /** @return vrai si la variante a été créée par cette ligne */
        private boolean variante(Produit produit, Entree e, List<Changement> changements) {
            Optional<VarianteProduit> parSku = varianteDepot.findBySkuIgnoreCase(e.sku());
            VarianteProduit variante = parSku.orElse(null);
            boolean renommer = false;
            if (variante == null && !e.ancienSku().isEmpty()) {
                variante = varianteDepot.findBySkuIgnoreCase(e.ancienSku()).orElse(null);
                renommer = variante != null;
            }
            if (variante != null && !variante.getProduit().getId().equals(produit.getId())) {
                throw new RegleMetierException("SKU_AUTRE_PRODUIT", "Le SKU « " + e.sku() + " » appartient au produit « "
                        + variante.getProduit().getSlug() + " », pas à « " + slug + " ».");
            }
            // Validées avant toute écriture : une valeur fausse ne laisse rien de modifié sur la ligne
            List<CaracteristiquesAdmin.Ecriture> ecritures = e.caracteristiquesVariante().isEmpty() ? List.of()
                    : caracteristiques.preparer(produit, variante, e.caracteristiquesVariante(),
                            caracteristiques.applicables(produit.getCategorie()));
            // Installation : contrôlée avant toute écriture de la ligne
            ReglageInstallationVariante.Reglage reglage = e.champs().containsKey("variante_prestation")
                    ? reglageInstallation.depuisTexte(e.champs().get("variante_prestation")) : null;
            boolean installationChange = reglage != null && reglageInstallation.verifier(produit, variante, reglage, administration);
            boolean creation = variante == null;
            if (creation) {
                creerVariante(produit, e, changements);
            } else {
                if (renommer) {
                    String ancien = variante.getSku();
                    varianteAdmin.changerSku(variante, e.sku());
                    changements.add(new Changement("sku", ancien, e.sku()));
                }
                modifierVariante(produit, variante, e, changements);
            }
            if (installationChange) {
                VarianteProduit cible = creation
                        ? produit.getVariantes().stream().filter(v -> v.getSku().equals(e.sku())).findFirst().orElseThrow()
                        : variante;
                String avant = cible.reglageInstallation();
                cible.setSansInstallation(reglage.sansInstallation());
                cible.setPrestation(reglage.prestation());
                installationsChangees.put(cible.getSku(), avant);
                changements.add(new Changement("variante_prestation", creation ? null : avant, reglage.texte()));
            }
            if (!ecritures.isEmpty()) {
                valeursVariantes.put(e.sku(), ecritures);
                ecritures.forEach(x -> changements.add(new Changement(x.changement().libelle() + " (variante)",
                        x.changement().avant(), x.changement().apres())));
            }
            return creation;
        }

        private void creerVariante(Produit produit, Entree e, List<Changement> changements) {
            if (!administration) {
                throw new org.springframework.security.access.AccessDeniedException(
                        "Créer une variante (donc fixer son prix) est réservé à l'administration.");
            }
            VarianteAdminService.verifierFormeSku(e.sku());
            if (VarianteAdminService.skuExiste(jdbc, e.sku(), null)) {
                throw new ConflitException("SKU_DEJA_UTILISE", "Le SKU « " + e.sku() + " » existe déjà.");
            }
            String libelle = e.champs().get("libelle_variante");
            if (libelle == null || !e.champs().containsKey("prix")) {
                throw new RegleMetierException("VARIANTE_INCOMPLETE", "Le SKU « " + e.sku() + " » n'existe pas : pour créer la "
                        + "variante, renseignez libelle_variante et prix.");
            }
            long prix = entier("prix", e.champs().get("prix"), 1, PRIX_MAX);
            Long prixBarre = e.champs().containsKey("prix_barre") ? entier("prix_barre", e.champs().get("prix_barre"), 1, PRIX_MAX) : null;
            if (prixBarre != null && prixBarre <= prix) {
                throw new RegleMetierException("PRIX_BARRE_INVALIDE", "Le prix barré (%d FCFA) doit être supérieur au prix (%d FCFA)."
                        .formatted(prixBarre, prix));
            }
            Map<String, String> attributs = e.champs().containsKey("attributs") ? attributs(e.champs().get("attributs")) : Map.of();
            Integer poids = e.champs().containsKey("poids_grammes") ? (int) entier("poids_grammes", e.champs().get("poids_grammes"), 0, 1_000_000) : null;
            Integer quantiteMax = e.champs().containsKey("quantite_max") ? (int) entier("quantite_max", e.champs().get("quantite_max"), 1, 10_000) : null;
            Integer seuil = e.champs().containsKey("seuil_alerte") ? (int) entier("seuil_alerte", e.champs().get("seuil_alerte"), 0, 100_000) : null;
            boolean actif = e.champs().containsKey("variante_active") && booleen("variante_active", e.champs().get("variante_active"));
            String gtinVariante = gtin(e.champs().get("variante_gtin"));
            RegleGtin.verifierLibre(jdbc, gtinVariante, produit.getId());
            String mpnVariante = texteMax("variante_mpn", e.champs().get("variante_mpn"), 70);
            ClasseLivraison classe = classeLivraison("variante_classe_livraison", e.champs().get("variante_classe_livraison"));
            if (actif && produit.isActif() && classe == null && produit.getClasseLivraison() == null) {
                throw classeRequise();
            }
            boolean surCommande = e.champs().containsKey("sur_commande") && booleen("sur_commande", e.champs().get("sur_commande"));
            Integer delaiSurCommande = e.champs().containsKey("delai_sur_commande_jours")
                    ? Integer.valueOf((int) entier("delai_sur_commande_jours", e.champs().get("delai_sur_commande_jours"), 1, 90)) : null;

            VarianteProduit variante = produit.ajouterVariante(e.sku(), texteMax("libelle_variante", libelle, 150), prix, 0);
            variante.setPrixBarre(prixBarre);
            variante.setAttributs(new LinkedHashMap<>(attributs));
            variante.setPoidsGrammes(poids);
            variante.setQuantiteMax(quantiteMax);
            if (seuil != null) {
                variante.setSeuilAlerte(seuil);
            }
            variante.setActif(actif);
            variante.setGtin(gtinVariante);
            variante.setMpn(mpnVariante);
            variante.setClasseLivraison(classe);
            variante.setSurCommande(surCommande);
            variante.setDelaiSurCommandeJours(delaiSurCommande);
            VarianteAdminService.verifierSurCommande(variante);
            changements.add(new Changement("variante", null, "créée (stock 0)"));
            if (surCommande) {
                changements.add(new Changement("sur_commande", null, "oui, " + delaiSurCommande + " jours"));
            }
            if (classe != null) {
                changements.add(new Changement("variante_classe_livraison", null, classe.name()));
            }
            if (gtinVariante != null) {
                changements.add(new Changement("variante_gtin", null, gtinVariante));
            }
            if (mpnVariante != null) {
                changements.add(new Changement("variante_mpn", null, mpnVariante));
            }
            changements.add(new Changement("prix", null, String.valueOf(prix)));
            changements.add(new Changement("libelle_variante", null, variante.getLibelle()));
            if (actif) {
                changements.add(new Changement("variante_active", null, "oui"));
            }
        }

        private void modifierVariante(Produit produit, VarianteProduit variante, Entree e, List<Changement> changements) {
            Map<String, String> c = e.champs();
            String libelle = c.containsKey("libelle_variante") ? texteMax("libelle_variante", c.get("libelle_variante"), 150)
                    : variante.getLibelle();
            Map<String, String> attributs = c.containsKey("attributs") ? attributs(c.get("attributs")) : variante.getAttributs();
            Integer poids = c.containsKey("poids_grammes") ? Integer.valueOf((int) entier("poids_grammes", c.get("poids_grammes"), 0, 1_000_000))
                    : variante.getPoidsGrammes();
            Integer quantiteMax = c.containsKey("quantite_max") ? Integer.valueOf((int) entier("quantite_max", c.get("quantite_max"), 1, 10_000))
                    : variante.getQuantiteMax();
            int seuil = c.containsKey("seuil_alerte") ? (int) entier("seuil_alerte", c.get("seuil_alerte"), 0, 100_000)
                    : variante.getSeuilAlerte();
            long prix = c.containsKey("prix") ? entier("prix", c.get("prix"), 1, PRIX_MAX) : variante.getPrix();
            Long prixBarre = c.containsKey("prix_barre") ? Long.valueOf(entier("prix_barre", c.get("prix_barre"), 1, PRIX_MAX))
                    : variante.getPrixBarre();
            boolean actif = c.containsKey("variante_active") ? booleen("variante_active", c.get("variante_active")) : variante.isActif();
            String gtin = c.containsKey("variante_gtin") ? gtin(c.get("variante_gtin")) : variante.getGtin();
            String mpn = c.containsKey("variante_mpn") ? texteMax("variante_mpn", c.get("variante_mpn"), 70) : variante.getMpn();
            if (!Objects.equals(gtin, variante.getGtin())) {
                RegleGtin.verifierLibre(jdbc, gtin, produit.getId());
            }

            ClasseLivraison classe = c.containsKey("variante_classe_livraison")
                    ? classeLivraison("variante_classe_livraison", c.get("variante_classe_livraison")) : variante.getClasseLivraison();
            if (actif && produit.isActif() && classe == null && produit.getClasseLivraison() == null) {
                throw classeRequise();
            }

            boolean surCommande = c.containsKey("sur_commande") ? booleen("sur_commande", c.get("sur_commande"))
                    : variante.isSurCommande();
            Integer delaiSurCommande = c.containsKey("delai_sur_commande_jours")
                    ? Integer.valueOf((int) entier("delai_sur_commande_jours", c.get("delai_sur_commande_jours"), 1, 90))
                    : variante.getDelaiSurCommandeJours();
            if (surCommande && delaiSurCommande == null) {
                throw new RegleMetierException("DELAI_SUR_COMMANDE_REQUIS", "Le SKU « " + variante.getSku()
                        + " » est vendu sur commande : renseignez delai_sur_commande_jours (1 à 90).");
            }
            // La vente sur commande est une décision commerciale, comme le prix : administration seulement
            boolean touchePrix = prix != variante.getPrix() || !Objects.equals(prixBarre, variante.getPrixBarre())
                    || actif != variante.isActif() || surCommande != variante.isSurCommande()
                    || !Objects.equals(delaiSurCommande, variante.getDelaiSurCommandeJours());
            if (touchePrix && !administration) {
                throw new org.springframework.security.access.AccessDeniedException(
                        "Le prix, le prix barré et l'activation d'une variante sont réservés à l'administration.");
            }
            if (prixBarre != null && prixBarre <= prix) {
                throw new RegleMetierException("PRIX_BARRE_INVALIDE", "Le prix barré (%d FCFA) doit être supérieur au prix (%d FCFA)."
                        .formatted(prixBarre, prix));
            }
            if (!actif && variante.isActif() && produit.isActif()
                    && produit.getVariantes().stream().noneMatch(autre -> autre != variante && autre.isActif())) {
                throw new RegleMetierException("DERNIERE_VARIANTE_ACTIVE",
                        "C'est la dernière variante active d'un produit publié : masquez d'abord le produit.");
            }

            comparer(changements, "variante_gtin", variante.getGtin(), gtin, !Objects.equals(gtin, variante.getGtin()),
                    () -> variante.setGtin(gtin));
            comparer(changements, "variante_classe_livraison", nom(variante.getClasseLivraison()), nom(classe),
                    classe != variante.getClasseLivraison(), () -> variante.setClasseLivraison(classe));
            comparer(changements, "variante_mpn", variante.getMpn(), mpn, !Objects.equals(mpn, variante.getMpn()),
                    () -> variante.setMpn(mpn));
            comparer(changements, "libelle_variante", variante.getLibelle(), libelle, !libelle.equals(variante.getLibelle()),
                    () -> variante.setLibelle(libelle));
            comparer(changements, "attributs", variante.getAttributs().toString(), attributs.toString(),
                    !attributs.equals(variante.getAttributs()), () -> variante.setAttributs(new LinkedHashMap<>(attributs)));
            comparer(changements, "poids_grammes", String.valueOf(variante.getPoidsGrammes()), String.valueOf(poids),
                    !Objects.equals(poids, variante.getPoidsGrammes()), () -> variante.setPoidsGrammes(poids));
            comparer(changements, "quantite_max", String.valueOf(variante.getQuantiteMax()), String.valueOf(quantiteMax),
                    !Objects.equals(quantiteMax, variante.getQuantiteMax()), () -> variante.setQuantiteMax(quantiteMax));
            comparer(changements, "seuil_alerte", String.valueOf(variante.getSeuilAlerte()), String.valueOf(seuil),
                    seuil != variante.getSeuilAlerte(), () -> variante.setSeuilAlerte(seuil));
            final long prixFinal = prix;
            final Long prixBarreFinal = prixBarre;
            comparer(changements, "prix", String.valueOf(variante.getPrix()), String.valueOf(prix), prix != variante.getPrix(),
                    () -> variante.setPrix(prixFinal));
            comparer(changements, "prix_barre", String.valueOf(variante.getPrixBarre()), String.valueOf(prixBarre),
                    !Objects.equals(prixBarre, variante.getPrixBarre()), () -> variante.setPrixBarre(prixBarreFinal));
            comparer(changements, "variante_active", variante.isActif() ? "oui" : "non", actif ? "oui" : "non",
                    actif != variante.isActif(), () -> variante.setActif(actif));
            comparer(changements, "sur_commande", variante.isSurCommande() ? "oui" : "non", surCommande ? "oui" : "non",
                    surCommande != variante.isSurCommande(), () -> variante.setSurCommande(surCommande));
            comparer(changements, "delai_sur_commande_jours", String.valueOf(variante.getDelaiSurCommandeJours()),
                    String.valueOf(delaiSurCommande), !Objects.equals(delaiSurCommande, variante.getDelaiSurCommandeJours()),
                    () -> variante.setDelaiSurCommandeJours(delaiSurCommande));
        }

        private Map<String, String> sansPrefixe(Map<String, String> voulues) {
            Map<String, String> resultat = new LinkedHashMap<>();
            voulues.forEach((colonne, valeur) -> resultat.put(colonne.substring(PREFIXE_CARACTERISTIQUE.length()), valeur));
            return resultat;
        }
    }

    // ------------------------------------------------------------------------------------------ valeurs

    private static String codePrestation(Produit produit) {
        return produit.getPrestation() == null ? ReglageInstallationVariante.AUCUNE : produit.getPrestation().getCode();
    }

    private static void comparer(List<Changement> changements, String champ, String avant, String apres, boolean different,
                                 Runnable appliquer) {
        if (different) {
            changements.add(new Changement(champ, avant, apres));
            appliquer.run();
        }
    }

    private static String court(String texte) {
        if (texte == null) {
            return null;
        }
        String propre = texte.replaceAll("\\s+", " ").strip();
        return propre.length() > 60 ? propre.substring(0, 60) + "…" : propre;
    }

    private static String texteMax(String colonne, String texte, int max) {
        if (texte == null) {
            return null;
        }
        if (texte.length() > max) {
            throw new RegleMetierException("VALEUR_TROP_LONGUE", "La colonne « " + colonne + " » dépasse " + max + " caractères.");
        }
        return texte;
    }

    private static long entier(String colonne, String texte, long min, long max) {
        String propre = texte.replace(" ", "").replace(" ", "").replace(" ", "");
        try {
            long valeur = Long.parseLong(propre);
            if (valeur < min || valeur > max) {
                throw new RegleMetierException("VALEUR_INVALIDE", "La colonne « " + colonne + " » doit être comprise entre "
                        + min + " et " + max + " (valeur : " + texte + ").");
            }
            return valeur;
        } catch (NumberFormatException e) {
            throw new RegleMetierException("VALEUR_INVALIDE", "La colonne « " + colonne + " » attend un nombre entier "
                    + "(valeur : « " + texte + " »).");
        }
    }

    private static boolean booleen(String colonne, String texte) {
        return switch (Referentiels.cle(texte)) {
            case "oui", "true", "vrai", "1" -> true;
            case "non", "false", "faux", "0" -> false;
            default -> throw new RegleMetierException("VALEUR_INVALIDE", "La colonne « " + colonne + " » attend oui ou non "
                    + "(valeur : « " + texte + " »).");
        };
    }

    private static EtatProduit etat(String texte) {
        try {
            return EtatProduit.valueOf(Referentiels.cle(texte).toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new RegleMetierException("VALEUR_INVALIDE", "La colonne « etat » attend NEUF, RECONDITIONNE ou OCCASION "
                    + "(valeur : « " + texte + " »).");
        }
    }

    private static String gtin(String texte) {
        if (texte == null) {
            return null;
        }
        if (!GTIN.matcher(texte).matches()) {
            throw new RegleMetierException("VALEUR_INVALIDE", "Le GTIN compte de 8 à 14 chiffres (valeur : « " + texte + " »).");
        }
        return texte;
    }

    private static ClasseLivraison classeLivraison(String colonne, String texte) {
        if (texte == null) {
            return null;
        }
        return ClasseLivraison.depuis(texte).orElseThrow(() -> new RegleMetierException("VALEUR_INVALIDE", "La colonne « "
                + colonne + " » attend PETIT, MOYEN, VOLUMINEUX ou TRES_VOLUMINEUX (valeur : « " + texte + " »)."));
    }

    private static String nom(ClasseLivraison classe) {
        return classe == null ? null : classe.name();
    }

    private static RegleMetierException classeRequise() {
        return new RegleMetierException("CLASSE_LIVRAISON_REQUISE", "Cette variante serait en vente sur un produit publié "
                + "sans classe de livraison : renseignez classe_livraison ou variante_classe_livraison.");
    }

    private static Map<String, String> attributs(String texte) {
        Map<String, String> attributs = new LinkedHashMap<>();
        for (String paire : texte.split("\\|")) {
            int egal = paire.indexOf('=');
            String cle = egal < 0 ? "" : paire.substring(0, egal).strip();
            String valeur = egal < 0 ? "" : paire.substring(egal + 1).strip();
            if (cle.isEmpty() || valeur.isEmpty() || cle.length() > 40 || valeur.length() > 100) {
                throw new RegleMetierException("VALEUR_INVALIDE", "La colonne « attributs » attend « cle=valeur|cle=valeur » "
                        + "(valeur : « " + texte + " »).");
            }
            attributs.put(cle, valeur);
        }
        if (attributs.size() > 20) {
            throw new RegleMetierException("VALEUR_INVALIDE", "20 attributs au plus par variante.");
        }
        return attributs;
    }

    private static String sha256(byte[] contenu) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(contenu);
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) {
                hex.append("%02x".formatted(b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
