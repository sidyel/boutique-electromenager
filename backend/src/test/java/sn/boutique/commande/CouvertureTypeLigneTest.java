package sn.boutique.commande;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Garde de couverture des lignes de commande polymorphes : tout endroit du code qui lit les lignes (SQL natif, JPQL,
 * méthodes dérivées du dépôt, Specifications, parcours de {@code getLignes()}) doit déclarer, par un commentaire
 * {@code type-ligne: produit} ou {@code type-ligne: tous} à proximité, s'il ne veut que les produits (stock, flux,
 * retours, statistiques par produit) ou tous les types (factures, totaux, exports). Une nouvelle lecture non déclarée
 * fait échouer la suite : on ne peut plus oublier qu'une ligne n'est pas toujours un produit.
 * <p>
 * Un endroit déclaré « produit » doit en plus le montrer dans son texte ({@code PRODUIT}, {@code lignesProduit},
 * {@code estProduit} ou une recherche par variante).
 */
class CouvertureTypeLigneTest {

    private static final Path SOURCES = Path.of("src/main/java");
    private static final int FENETRE = 12;
    private static final Pattern MARQUEUR = Pattern.compile("type-ligne:\\s*(produit|tous)");
    private static final Pattern PREUVE_PRODUIT = Pattern.compile("PRODUIT|lignesProduit|estProduit|ByVarianteId");

    /** Lecture de lignes de commande : SQL natif, JPQL, Specification, ou parcours des lignes d'une commande. */
    private static final List<Pattern> LECTURES = List.of(
            Pattern.compile("\\bligne_commande\\b(?!_id)"),
            Pattern.compile("(?i)\\b(from|join)\\s+LigneCommande\\b"),
            Pattern.compile("Specification<LigneCommande>"),
            Pattern.compile("\\.getLignes\\(\\)"));

    @Test
    void toute_lecture_des_lignes_de_commande_declare_son_type() throws IOException {
        List<String> manques = new ArrayList<>();
        List<String> sansPreuve = new ArrayList<>();
        int declarees = 0;
        try (Stream<Path> fichiers = Files.walk(SOURCES)) {
            for (Path fichier : fichiers.filter(f -> f.toString().endsWith(".java")).toList()) {
                String nom = SOURCES.relativize(fichier).toString().replace('\\', '/');
                if (nom.startsWith("sn/boutique/panier/") || nom.endsWith("commande/modele/Commande.java")) {
                    continue; // le panier a ses propres lignes ; le modèle définit lignesProduit()
                }
                List<String> lignes = Files.readAllLines(fichier);
                boolean concerneCommande = lignes.stream().anyMatch(l ->
                        l.contains("sn.boutique.commande.modele.Commande;") || l.contains("sn.boutique.commande.modele.LigneCommande;")
                                || l.startsWith("package sn.boutique.commande.modele"));
                for (int i = 0; i < lignes.size(); i++) {
                    String texte = lignes.get(i);
                    if (texte.trim().startsWith("*") || texte.trim().startsWith("//") && !texte.contains("getLignes")) {
                        continue; // commentaires
                    }
                    for (Pattern lecture : LECTURES) {
                        boolean getLignes = lecture.pattern().contains("getLignes");
                        // Le panier a ses propres lignes (LignePanier) : seul le parcours des lignes d'une commande compte
                        if (!lecture.matcher(texte).find() || (getLignes && (!concerneCommande || texte.contains("panier.getLignes")))) {
                            continue;
                        }
                        int debut = Math.max(0, i - FENETRE);
                        int fin = Math.min(lignes.size(), i + FENETRE + 1);
                        String fenetre = String.join("\n", lignes.subList(debut, fin));                        var marqueur = MARQUEUR.matcher(fenetre);
                        if (!marqueur.find()) {
                            manques.add(nom + ":" + (i + 1) + "  " + texte.trim());
                        } else {
                            declarees++;
                            if (marqueur.group(1).equals("produit") && !PREUVE_PRODUIT.matcher(fenetre).find()) {
                                sansPreuve.add(nom + ":" + (i + 1));
                            }
                        }
                    }
                }
            }
        }
        assertThat(manques)
                .as("lectures de lignes de commande sans « type-ligne: produit|tous » (voir TypeLigneCommande)")
                .isEmpty();
        assertThat(sansPreuve)
                .as("déclarées « produit » mais sans filtre visible (PRODUIT, lignesProduit, estProduit)")
                .isEmpty();
        assertThat(declarees).as("le garde doit trouver des lectures, sinon ses motifs sont faux").isGreaterThan(10);
    }

    /**
     * Les composants d'un pack sont des lignes de produit : toute lecture des produits d'une commande dans le suivi, les
     * flux ou les statistiques dit si elle les prend un par un ({@code packs: composants}) ou regroupés sous la
     * référence du pack ({@code packs: regroupes}). Voir docs/decisions/0018 §7.
     */
    @Test
    void toute_lecture_des_produits_pour_le_suivi_et_les_statistiques_dit_son_traitement_des_packs() throws IOException {
        List<Path> dossiers = List.of(SOURCES.resolve("sn/boutique/marketing"), SOURCES.resolve("sn/boutique/tableaudebord"),
                SOURCES.resolve("sn/boutique/commande/facture/VentesProduitService.java"));
        Pattern lecture = Pattern.compile("lignesProduit\\(\\)|type = 'PRODUIT'|\\.getLignes\\(\\)");
        Pattern traitement = Pattern.compile("packs:\\s*(composants|regroupes)");
        List<String> manques = new ArrayList<>();
        int trouvees = 0;
        for (Path dossier : dossiers) {
            try (Stream<Path> fichiers = Files.walk(dossier)) {
                for (Path fichier : fichiers.filter(f -> f.toString().endsWith(".java")).toList()) {
                    List<String> lignes = Files.readAllLines(fichier);
                    for (int i = 0; i < lignes.size(); i++) {
                        if (!lecture.matcher(lignes.get(i)).find()) {
                            continue;
                        }
                        trouvees++;
                        String fenetre = String.join("\n", lignes.subList(Math.max(0, i - FENETRE),
                                Math.min(lignes.size(), i + FENETRE + 1)));
                        if (!traitement.matcher(fenetre).find()) {
                            manques.add(SOURCES.relativize(fichier).toString().replace('\\', '/') + ":" + (i + 1));
                        }
                    }
                }
            }
        }
        assertThat(manques).as("lectures des produits sans « packs: composants|regroupes »").isEmpty();
        assertThat(trouvees).as("le garde doit trouver des lectures, sinon ses motifs sont faux").isGreaterThan(2);
    }

    @Test
    void les_methodes_du_depot_de_lignes_sont_toutes_declarees() throws IOException {
        List<String> lignes = Files.readAllLines(SOURCES.resolve("sn/boutique/commande/depot/LigneCommandeDepot.java"));
        List<String> manques = new ArrayList<>();
        for (int i = 0; i < lignes.size(); i++) {
            String texte = lignes.get(i).trim();
            boolean methode = texte.endsWith(");") && texte.contains("(") && !texte.startsWith("*") && !texte.startsWith("//");
            if (methode && !MARQUEUR.matcher(String.join("\n", lignes.subList(Math.max(0, i - 4), i + 1))).find()) {
                manques.add(texte);
            }
        }
        assertThat(manques).as("méthodes de LigneCommandeDepot sans déclaration de type").isEmpty();
    }
}
