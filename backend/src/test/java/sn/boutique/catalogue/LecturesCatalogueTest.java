package sn.boutique.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import sn.boutique.catalogue.modele.Categorie;
import sn.boutique.catalogue.modele.HistoriqueSlug;
import sn.boutique.catalogue.modele.Marque;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.catalogue.modele.TypeEntiteSlug;
import sn.boutique.marketing.modele.Banniere;
import sn.boutique.marketing.modele.EmplacementBanniere;
import tools.jackson.databind.JsonNode;

/** Catégories, marques, paramètres, bannières et redirections : contenu, visibilité et nombre de requêtes. */
class LecturesCatalogueTest extends CatalogueTestBase {

    // --- Catégories -------------------------------------------------------------------------------

    @Test
    void lArbreCompteLesProduitsActifsDesSousCategoriesEtMasqueLesCategoriesInactives() throws Exception {
        Categorie racine = categorie("Climatiseurs", null, 0, true);
        Categorie splits = categorie("Splits muraux", racine, 1, true);
        Categorie bureau = categorie("Climatiseur armoire", racine, 0, true);
        Categorie archivee = categorie("Netbooks", racine, 2, false);
        Categorie sousArchivee = categorie("Netbooks 10 pouces", archivee, 0, true);
        Marque marque = marque("Haier");
        produit("Frostline 15", marque, splits, true);
        produit("KGN A15", marque, splits, true);
        produit("Ancien modèle", marque, splits, false);
        produit("ExpertCenter", marque, bureau, true);
        produit("Eee PC", marque, sousArchivee, true);

        RequeteComptee requete = lireEnComptant("/api/categories");

        requete.resultat().andExpect(status().isOk());
        assertThat(requete.requetesSql()).isEqualTo(1);
        JsonNode noeudRacine = noeud(corps(requete.resultat()), racine.getSlug());
        assertThat(noeudRacine.get("nombreProduits").asLong()).isEqualTo(3);
        // Ordre d'affichage (position) et sous-catégorie inactive absente, avec sa propre sous-catégorie
        assertThat(noeudRacine.get("enfants").findValuesAsString("slug"))
                .containsExactly(bureau.getSlug(), splits.getSlug());
        assertThat(noeud(noeudRacine.get("enfants"), splits.getSlug()).get("nombreProduits").asLong()).isEqualTo(2);
        assertThat(noeud(corps(requete.resultat()), sousArchivee.getSlug())).isNull();
    }

    @Test
    void uneCategorieDonneSonFilArianeSesEnfantsEtSesTextes() throws Exception {
        Categorie racine = categorie("Accessoires pro", null, 0, true);
        Categorie memoire = categorie("Mémoire Volume", racine, 0, true);
        Categorie ddr5 = categorie("DDR5", memoire, 0, true);
        enTransaction(em -> {
            Categorie c = em.find(Categorie.class, memoire.getId());
            c.setDescription("Barrettes pour Splits muraux et de bureau.");
            c.setTexteSeo("<p>Bien choisir sa mémoire</p>");
            c.setMetaTitre("Mémoire Volume DDR4 et DDR5");
            return c;
        });
        produit("Moulinex Fury 16 L", marque("Moulinex"), ddr5, true);

        RequeteComptee requete = lireEnComptant("/api/categories/{slug}", memoire.getSlug());

        requete.resultat().andExpect(status().isOk())
                .andExpect(jsonPath("$.nom").value("Mémoire Volume"))
                .andExpect(jsonPath("$.metaTitre").value("Mémoire Volume DDR4 et DDR5"))
                .andExpect(jsonPath("$.texteSeo").value("<p>Bien choisir sa mémoire</p>"))
                .andExpect(jsonPath("$.nombreProduits").value(1))
                .andExpect(jsonPath("$.filAriane.length()").value(1))
                .andExpect(jsonPath("$.filAriane[0].slug").value(racine.getSlug()))
                .andExpect(jsonPath("$.enfants[0].slug").value(ddr5.getSlug()))
                .andExpect(jsonPath("$.enfants[0].nombreProduits").value(1));
        assertThat(requete.requetesSql()).isLessThanOrEqualTo(2);
    }

    @Test
    void uneCategorieInactiveOuSousUnParentInactifRenvoie404() throws Exception {
        Categorie inactive = categorie("Archives", null, 0, false);
        Categorie enfant = categorie("Sous-archives", inactive, 0, true);

        for (String slug : List.of(inactive.getSlug(), enfant.getSlug(), "categorie-inexistante")) {
            lire("/api/categories/{slug}", slug)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESSOURCE_INTROUVABLE"));
        }
    }

    // --- Marques ------------------------------------------------------------------------------------

    @Test
    void seulesLesMarquesAyantUnProduitActifSontListees() throws Exception {
        Categorie categorie = categorie("Éviers", null, 0, true);
        Marque samsung = marque("Samsung");
        Marque sansProduitActif = marque("Marque retirée");
        produit("Brisair G5", samsung, categorie, true);
        produit("Brisair G7", samsung, categorie, true);
        produit("Modèle arrêté", sansProduitActif, categorie, false);

        RequeteComptee requete = lireEnComptant("/api/marques");

        assertThat(requete.requetesSql()).isEqualTo(1);
        JsonNode marques = corps(requete.resultat());
        assertThat(noeud(marques, samsung.getSlug()).get("nombreProduits").asLong()).isEqualTo(2);
        assertThat(noeud(marques, sansProduitActif.getSlug())).isNull();

        RequeteComptee detail = lireEnComptant("/api/marques/{slug}", samsung.getSlug());
        detail.resultat().andExpect(status().isOk())
                .andExpect(jsonPath("$.nom").value("Samsung"))
                .andExpect(jsonPath("$.nombreProduits").value(2));
        assertThat(detail.requetesSql()).isEqualTo(1);
        lire("/api/marques/{slug}", "marque-inexistante").andExpect(status().isNotFound());
    }

    // --- Paramètres ---------------------------------------------------------------------------------

    @Test
    void lesParametresPublicsSontLisiblesEnUneRequete() throws Exception {
        RequeteComptee requete = lireEnComptant("/api/parametres");

        requete.resultat().andExpect(status().isOk())
                .andExpect(jsonPath("$.nomSite").isNotEmpty())
                .andExpect(jsonPath("$.suivi").isMap())
                .andExpect(jsonPath("$.verification").isMap())
                .andExpect(jsonPath("$.liensReseauxSociaux").isMap())
                .andExpect(jsonPath("$.avisReservesAuxAcheteurs").value(true))
                // Fiche produit (V14) : panier en bouton principal par défaut
                .andExpect(jsonPath("$.boutonPrincipalFiche").value("PANIER"))
                // Politique de retour (V15) : 7 jours, gratuits, en boutique par défaut
                .andExpect(jsonPath("$.politiqueRetour.acceptes").value(true))
                .andExpect(jsonPath("$.politiqueRetour.delaiJours").value(7))
                .andExpect(jsonPath("$.politiqueRetour.frais").value("GRATUIT"))
                .andExpect(jsonPath("$.politiqueRetour.enBoutique").value(true))
                // Pas de boutique physique ni d'adresse structurée tant qu'elles ne sont pas saisies
                .andExpect(jsonPath("$.adresseStructuree").isEmpty())
                .andExpect(jsonPath("$.boutiquePhysique").isEmpty())
                // Indexation interdite hors production (INDEXATION_AUTORISEE absente : false)
                .andExpect(jsonPath("$.site.indexationAutorisee").value(false))
                .andExpect(jsonPath("$.site.url").isNotEmpty())
                // Les identifiants internes de stockage des images ne sont pas exposés
                .andExpect(jsonPath("$.logoIdPublic").doesNotExist());
        assertThat(requete.requetesSql()).isEqualTo(1);
    }

    // --- Bannières ----------------------------------------------------------------------------------

    @Test
    void seulesLesBannieresActivesEtDansLeurPeriodeSontAffichees() throws Exception {
        Instant maintenant = horloge.instant();
        Banniere permanente = banniere(EmplacementBanniere.ACCUEIL_CARROUSEL, null, null, null, true, 2);
        Banniere enCours = banniere(EmplacementBanniere.ACCUEIL_CARROUSEL, null,
                maintenant.minus(Duration.ofDays(1)), maintenant.plus(Duration.ofDays(2)), true, 1);
        Banniere future = banniere(EmplacementBanniere.ACCUEIL_CARROUSEL, null,
                maintenant.plus(Duration.ofHours(3)), null, true, 0);
        Banniere terminee = banniere(EmplacementBanniere.ACCUEIL_CARROUSEL, null,
                null, maintenant.minus(Duration.ofMinutes(1)), true, 0);
        Banniere inactive = banniere(EmplacementBanniere.ACCUEIL_CARROUSEL, null, null, null, false, 0);

        RequeteComptee requete = lireEnComptant("/api/bannieres?emplacement=ACCUEIL_CARROUSEL");

        List<Long> ids = ids(corps(requete.resultat()));
        assertThat(ids).contains(enCours.getId(), permanente.getId())
                .doesNotContain(future.getId(), terminee.getId(), inactive.getId());
        assertThat(ids.indexOf(enCours.getId())).isLessThan(ids.indexOf(permanente.getId()));
        assertThat(requete.requetesSql()).isEqualTo(1);
        requete.resultat().andExpect(jsonPath("$[?(@.id == %d)].dateFin".formatted(enCours.getId())).isNotEmpty());

        // Trois heures plus tard, la bannière programmée apparaît
        horloge.avancer(Duration.ofHours(3));
        assertThat(ids(corps(lire("/api/bannieres?emplacement=ACCUEIL_CARROUSEL")))).contains(future.getId());
    }

    @Test
    void lEnteteDeCategorieFiltreParCategorieEtExigeLeParametre() throws Exception {
        Categorie eviers = categorie("Éviers", null, 0, true);
        Categorie reseau = categorie("Réseau", null, 0, true);
        Banniere banniereEviers = banniere(EmplacementBanniere.ENTETE_CATEGORIE, eviers, null, null, true, 0);
        Banniere banniereReseau = banniere(EmplacementBanniere.ENTETE_CATEGORIE, reseau, null, null, true, 0);

        assertThat(ids(corps(lire("/api/bannieres?emplacement=ENTETE_CATEGORIE&categorie={slug}", eviers.getSlug()))))
                .containsExactly(banniereEviers.getId())
                .doesNotContain(banniereReseau.getId());
        lire("/api/bannieres?emplacement=ENTETE_CATEGORIE").andExpect(status().isBadRequest());
        lire("/api/bannieres?emplacement=EMPLACEMENT_INCONNU").andExpect(status().isBadRequest());
        lire("/api/bannieres").andExpect(status().isBadRequest());
    }

    // --- Redirections -------------------------------------------------------------------------------

    @Test
    void unAncienSlugRedirigeEn301VersLeCheminActuel() throws Exception {
        Categorie categorie = categorie("Splits muraux", null, 0, true);
        Marque marque = marque("Whirlpool");
        Produit produit = produit("CoolMax Slim 3", marque, categorie, true);
        Produit desactive = produit("CoolMax 1", marque, categorie, false);
        String ancienProduit = unique("coolmax-slim-3-ancien");
        String ancienDesactive = unique("coolmax-1-ancien");
        String ancienneCategorie = unique("splits-ancien");
        String ancienneMarque = unique("whirlpool-ancien");
        enTransaction(em -> {
            em.persist(new HistoriqueSlug(TypeEntiteSlug.PRODUIT, ancienProduit, produit.getId()));
            em.persist(new HistoriqueSlug(TypeEntiteSlug.PRODUIT, ancienDesactive, desactive.getId()));
            em.persist(new HistoriqueSlug(TypeEntiteSlug.CATEGORIE, ancienneCategorie, categorie.getId()));
            em.persist(new HistoriqueSlug(TypeEntiteSlug.MARQUE, ancienneMarque, marque.getId()));
            return null;
        });

        lire("/api/redirections?chemin=/produit/{slug}", ancienProduit)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.destination").value("/produit/" + produit.getSlug()))
                .andExpect(jsonPath("$.statut").value(301));
        lire("/api/redirections?chemin=/categorie/{slug}/", ancienneCategorie)
                .andExpect(jsonPath("$.destination").value("/categorie/" + categorie.getSlug()));
        lire("/api/redirections?chemin=/marque/{slug}", ancienneMarque)
                .andExpect(jsonPath("$.destination").value("/marque/" + marque.getSlug()));

        // Produit désactivé (301 ou 410 : phase 3), slug inconnu, mauvais type, chemin invalide : 404
        for (String chemin : List.of("/produit/" + ancienDesactive, "/produit/slug-jamais-vu",
                "/marque/" + ancienProduit, "/produit/" + produit.getSlug(), "/admin/../produit/" + ancienProduit,
                "https://site-pirate.com/produit/" + ancienProduit)) {
            lire("/api/redirections?chemin={chemin}", chemin).andExpect(status().isNotFound());
        }
        lire("/api/redirections").andExpect(status().isBadRequest());
    }

    @Test
    void unProduitRetireRedirigeVersSonSuccesseurPublieSinonRepond410() throws Exception {
        Categorie parente = categorie("Climatiseurs", null, 0, true);
        Categorie archivee = categorie("Netbooks", parente, 0, false);
        Marque marque = marque("Haier");
        Produit successeur = produit("Frostline 15 2026", marque, parente, true);
        Produit intermediaire = produit("Frostline 15 2025", marque, parente, false);
        Produit ancien = produit("Frostline 15 2024", marque, parente, false);
        Produit sansSuite = produit("Eee PC", marque, archivee, false);
        Produit masque = produit("Frostline L", marque, parente, false);
        Instant retrait = Instant.parse("2026-11-20T10:00:00Z");
        enTransaction(em -> {
            // Chaîne : 2024 → 2025 (retiré à son tour) → 2026 (publié) : une seule 301, vers 2026
            em.find(Produit.class, intermediaire.getId()).retirer(retrait, em.find(Produit.class, successeur.getId()));
            em.find(Produit.class, ancien.getId()).retirer(retrait, em.find(Produit.class, intermediaire.getId()));
            em.find(Produit.class, sansSuite.getId()).retirer(retrait, null);
            return null;
        });

        lire("/api/redirections?chemin=/produit/{slug}", ancien.getSlug())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.statut").value(301))
                .andExpect(jsonPath("$.destination").value("/produit/" + successeur.getSlug()));
        // Sans successeur : 410, avec le rayon actif le plus proche (la catégorie archivée est remplacée par sa parente)
        lire("/api/redirections?chemin=/produit/{slug}", sansSuite.getSlug())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.statut").value(410))
                .andExpect(jsonPath("$.destination").isEmpty())
                .andExpect(jsonPath("$.retrait.nom").value("Eee PC"))
                .andExpect(jsonPath("$.retrait.categorie.slug").value(parente.getSlug()));
        // Masqué temporairement (non retiré) : 404, Google réessaiera
        lire("/api/redirections?chemin=/produit/{slug}", masque.getSlug()).andExpect(status().isNotFound());
        // Les produits retirés restent introuvables sur la fiche (404 de l'API, la page demande la redirection)
        lire("/api/produits/{slug}", ancien.getSlug()).andExpect(status().isNotFound());
    }

    @Test
    void uneCategorieDesactiveeRedirigeVersSaParenteActiveSinonRepond410() throws Exception {
        Categorie racine = categorie("Climatiseurs", null, 0, true);
        Categorie archivee = categorie("Netbooks", racine, 0, false);
        Categorie sousArchivee = categorie("Netbooks 10 pouces", archivee, 0, false);
        Categorie racineArchivee = categorie("Disquettes", null, 1, false);

        lire("/api/redirections?chemin=/categorie/{slug}", sousArchivee.getSlug())
                .andExpect(jsonPath("$.statut").value(301))
                .andExpect(jsonPath("$.destination").value("/categorie/" + racine.getSlug()));
        lire("/api/redirections?chemin=/categorie/{slug}", racineArchivee.getSlug())
                .andExpect(jsonPath("$.statut").value(410))
                .andExpect(jsonPath("$.retrait.nom").value("Disquettes"))
                .andExpect(jsonPath("$.retrait.categorie").isEmpty());
        // Catégorie publiée à son adresse actuelle : rien à appliquer
        lire("/api/redirections?chemin=/categorie/{slug}", racine.getSlug()).andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------------------------------------------

    private Banniere banniere(EmplacementBanniere emplacement, Categorie categorie, Instant debut, Instant fin,
                              boolean actif, int position) {
        return enTransaction(em -> {
            Banniere banniere = new Banniere(emplacement, "https://exemple.sn/o.jpg", "https://exemple.sn/m.jpg",
                    "Promotion sur les Splits muraux");
            banniere.setCategorie(categorie == null ? null : em.getReference(Categorie.class, categorie.getId()));
            banniere.setDateDebut(debut);
            banniere.setDateFin(fin);
            banniere.setActif(actif);
            banniere.setPosition(position);
            em.persist(banniere);
            return banniere;
        });
    }

    private static List<Long> ids(JsonNode liste) {
        List<Long> ids = new ArrayList<>();
        liste.forEach(element -> ids.add(element.get("id").asLong()));
        return ids;
    }
}
