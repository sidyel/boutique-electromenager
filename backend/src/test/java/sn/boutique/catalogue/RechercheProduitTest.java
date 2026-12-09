package sn.boutique.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static sn.boutique.support.FabriqueCatalogue.unique;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import sn.boutique.catalogue.depot.ProduitDepot;
import sn.boutique.catalogue.modele.Categorie;
import sn.boutique.catalogue.modele.DefinitionCaracteristique;
import sn.boutique.catalogue.modele.Marque;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.catalogue.modele.TypeCaracteristique;
import sn.boutique.catalogue.modele.ValeurCaracteristique;
import sn.boutique.support.TestDepot;

/**
 * Recherche plein texte (V7). D'autres tests peuvent avoir laissé des produits en base :
 * on vérifie donc la présence (ou l'absence) des produits créés ici, et des mots inventés
 * servent quand il faut un résultat exclusif.
 */
@TestDepot
class RechercheProduitTest {

    @Autowired
    private EntityManager em;

    @Autowired
    private ProduitDepot produitDepot;

    /** Mot inventé, en lettres seules, introuvable ailleurs dans la base. */
    private static String motInvente() {
        StringBuilder mot = new StringBuilder("zq");
        for (int i = 0; i < 8; i++) {
            mot.append((char) ('a' + ThreadLocalRandom.current().nextInt(26)));
        }
        return mot.toString();
    }

    private Marque marque(String nom) {
        Marque marque = new Marque(nom, unique(nom.toLowerCase()));
        em.persist(marque);
        return marque;
    }

    private Categorie categorie(String nom, Categorie parent) {
        Categorie categorie = new Categorie(nom, unique("categorie"));
        categorie.setParent(parent);
        em.persist(categorie);
        return categorie;
    }

    private Produit produit(String nom, Marque marque, Categorie categorie) {
        Produit produit = new Produit(nom, unique("produit"), marque, categorie);
        em.persist(produit);
        em.flush();
        return produit;
    }

    private List<Long> rechercher(String texte) {
        em.flush();
        return produitDepot.rechercher(texte, 500).stream().map(Produit::getId).toList();
    }

    @Test
    void haierSplitTrouveUnSplitHaierDontLeNomNeContientPasHaier() {
        Produit airplus = produit("AirPlus 14 Inox UX3405", marque("Haier"), categorie("Splits muraux", null));
        Produit evierHaier = produit("Bricel PA278QV", marque("Haier"), categorie("Éviers", null));
        Produit splitWhirlpool = produit("CoolMax Slim 3", marque("Whirlpool"), categorie("Splits muraux", null));

        assertThat(rechercher("haier split"))
                .contains(airplus.getId())
                .doesNotContain(evierHaier.getId(), splitWhirlpool.getId());
        // Casse, pluriel et accents sans importance
        assertThat(rechercher("HAIER Splits")).contains(airplus.getId());
        assertThat(rechercher("haier splít")).contains(airplus.getId());
    }

    @Test
    void laRechercheEstInsensibleAuxAccents() {
        Produit mixeur = produit("Mixeur 27 pouces", marque("Samsung"), categorie("Réfrigérateurs", null));

        assertThat(rechercher("refrigerateur")).contains(mixeur.getId());
        assertThat(rechercher("réfrigérateurs")).contains(mixeur.getId());
        assertThat(rechercher("RÉFRIGÉRATEUR")).contains(mixeur.getId());
    }

    @Test
    void laCategorieParenteEstCherchable() {
        Categorie climatiseurs = categorie("Climatiseurs", null);
        Produit brise = produit("Brise V 15", marque("Gree"), categorie("Splits muraux Inverter", climatiseurs));

        assertThat(rechercher("climatiseur inverter gree")).contains(brise.getId());
    }

    @Test
    void leMpnEstCherchable() {
        String mpn = "FA507NV-" + motInvente().toUpperCase();
        Produit kgn = new Produit("KGN Inverter A15", unique("kgn"), marque("Haier"), categorie("Splits muraux", null));
        kgn.setMpn(mpn);
        em.persist(kgn);

        assertThat(rechercher(mpn.toLowerCase())).containsExactly(kgn.getId());
    }

    @Test
    void seulesLesCaracteristiquesClesSontCherchables() {
        String compresseur = motInvente();
        String connectique = motInvente();
        Categorie splits = categorie("Splits muraux", null);
        DefinitionCaracteristique cpu = new DefinitionCaracteristique(
                splits, "compresseur_modele", "Compresseur", TypeCaracteristique.TEXTE, "Compresseur");
        cpu.setCleRecherche(true);
        DefinitionCaracteristique ports = new DefinitionCaracteristique(
                splits, "ports", "Ports", TypeCaracteristique.TEXTE, "Connectique");
        em.persist(cpu);
        em.persist(ports);
        Produit produit = new Produit("Frostline 16", unique("frostline"), marque("Haier"), splits);
        produit.ajouterCaracteristique(cpu).setValeurTexte("Rotary 7 " + compresseur);
        produit.ajouterCaracteristique(ports).setValeurTexte("Inox " + connectique);
        em.persist(produit);

        assertThat(rechercher(compresseur)).containsExactly(produit.getId());
        assertThat(rechercher(connectique)).isEmpty();
    }

    @Test
    void lesCaracteristiquesNumeriquesSontIndexeesAvecLeurUnite() {
        Categorie splits = categorie("Splits muraux", null);
        DefinitionCaracteristique volume = new DefinitionCaracteristique(
                splits, "volume_l", "Volume utile", TypeCaracteristique.NOMBRE, "Mémoire");
        volume.setUnite("kg");
        volume.setCleRecherche(true);
        em.persist(volume);
        String nom = motInvente();
        Produit produit = new Produit(nom, unique("p"), marque("Sharp"), splits);
        produit.ajouterCaracteristique(volume).setValeurNombre(new java.math.BigDecimal("32.0000"));
        em.persist(produit);

        // 32.0000 est indexé « 32 kg », pas « 32.0000 »
        assertThat(rechercher(nom + " 32 kg")).containsExactly(produit.getId());
    }

    @Test
    void leNomPasseAvantLaDescription() {
        String mot = motInvente();
        Marque marque = marque("Bosch");
        Categorie categorie = categorie("Splits muraux", null);
        Produit parDescription = new Produit("Serie 5440", unique("latitude"), marque, categorie);
        parDescription.setDescriptionCourte("Compatible avec la station " + mot);
        em.persist(parDescription);
        Produit parNom = new Produit("Station " + mot, unique("station"), marque, categorie);
        em.persist(parNom);

        assertThat(rechercher(mot)).containsExactly(parNom.getId(), parDescription.getId());
    }

    @Test
    void lesVecteursSuiventLesModificationsDesTablesLiees() {
        String ancienNom = motInvente();
        String nouveauNom = motInvente();
        Marque marque = marque(ancienNom);
        Categorie categorie = categorie("Splits muraux", null);
        Produit produit = produit("Modèle X", marque, categorie);
        assertThat(rechercher(ancienNom)).containsExactly(produit.getId());

        // Marque renommée
        marque.setNom(nouveauNom);
        assertThat(rechercher(nouveauNom)).containsExactly(produit.getId());
        assertThat(rechercher(ancienNom)).isEmpty();

        // Catégorie renommée
        String nomCategorie = motInvente();
        categorie.setNom(nomCategorie);
        assertThat(rechercher(nomCategorie)).containsExactly(produit.getId());

        // Caractéristique clé ajoutée puis supprimée
        String gpu = motInvente();
        DefinitionCaracteristique carteGraphique = new DefinitionCaracteristique(
                categorie, "groupe_froid", "Groupe frigorifique", TypeCaracteristique.TEXTE, "Froid");
        carteGraphique.setCleRecherche(true);
        em.persist(carteGraphique);
        ValeurCaracteristique valeur = produit.ajouterCaracteristique(carteGraphique);
        valeur.setValeurTexte("KGX 4060 " + gpu);
        assertThat(rechercher(gpu)).containsExactly(produit.getId());

        produit.getCaracteristiques().remove(valeur);
        assertThat(rechercher(gpu)).isEmpty();

        // Caractéristique retirée de la recherche
        produit.ajouterCaracteristique(carteGraphique).setValeurTexte("KGX 4070 " + gpu);
        assertThat(rechercher(gpu)).containsExactly(produit.getId());
        carteGraphique.setCleRecherche(false);
        assertThat(rechercher(gpu)).isEmpty();
    }

    @Test
    void unProduitInactifNEstPasTrouve() {
        String nom = motInvente();
        Produit produit = produit(nom, marque("Nasco"), categorie("Splits muraux", null));
        assertThat(rechercher(nom)).containsExactly(produit.getId());

        produit.setActif(false);
        assertThat(rechercher(nom)).isEmpty();
    }

    @Test
    void laSuggestionTolereLesFautesDeFrappe() {
        Produit coolmax = produit("Whirlpool CoolMax Slim 3 15IAN8", marque("Whirlpool"), categorie("Splits muraux", null));
        em.flush();

        assertThat(produitDepot.suggerer("whirlpol coolmax", 50)).extracting(Produit::getId).contains(coolmax.getId());
        assertThat(produitDepot.suggerer("coolmáx", 50)).extracting(Produit::getId).contains(coolmax.getId());
    }
}
