package sn.boutique.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.boutique.catalogue.modele.Categorie;
import sn.boutique.catalogue.modele.Marque;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.media.ImagesDeTest;
import sn.boutique.support.FauxStockageMedia;
import sn.boutique.support.JwtEquipe;
import tools.jackson.databind.JsonNode;

/**
 * Catégories et marques dans le back-office (6d) : arbre, ordre, déplacement, désactivation (301 vers la parente), changement
 * d'adresse (301), suppression refusée tant qu'il y a des produits, verrou optimiste, images, rôles et journal.
 */
class CategorieMarqueAdminTest extends CatalogueTestBase {

    @Autowired
    JdbcClient jdbc;
    @Autowired
    FauxStockageMedia stockage;

    private Marque marque;

    @BeforeEach
    void preparer() {
        stockage.reinitialiser();
        marque = marque("Marque structure");
    }

    // ------------------------------------------------------------------------------------------ aides

    private ResultActions appel(MockHttpServletRequestBuilder requete, Object corps, String role) throws Exception {
        requete.with(JwtEquipe.pour(jdbc, role));
        if (corps != null) {
            requete.contentType(MediaType.APPLICATION_JSON)
                    .content(corps instanceof String texte ? texte : jsonMapper.writeValueAsString(corps));
        }
        return mockMvc.perform(requete);
    }

    private Map<String, Object> requete(String nom, Long parentId, Long version) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("nom", nom);
        m.put("parentId", parentId);
        m.put("version", version);
        return m;
    }

    private JsonNode creerCategorie(String nom, Long parentId) throws Exception {
        return corps(appel(post("/api/admin/categories"), requete(nom, parentId, null), "ADMIN").andExpect(status().isCreated()));
    }

    private JsonNode lireCategorie(long id) throws Exception {
        return corps(appel(get("/api/admin/categories/{id}", id), null, "ADMIN").andExpect(status().isOk()));
    }

    /** Corps de modification : les champs de la fiche lue, avec les changements voulus. */
    private Map<String, Object> pourModifier(JsonNode fiche) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("nom", fiche.get("nom").asString());
        m.put("slug", fiche.get("slug").asString());
        m.put("parentId", estNul(fiche.path("parentId")) ? null : fiche.path("parentId").asLong());
        m.put("actif", fiche.get("actif").asBoolean());
        m.put("version", fiche.get("version").asLong());
        return m;
    }

    private static boolean estNul(JsonNode noeud) {
        return noeud.isNull() || noeud.isMissingNode();
    }

    private String uniqueNom(String base) {
        return base + " " + unique("n").replace("-", "");
    }

    private ResultActions redirection(String chemin) throws Exception {
        return lire("/api/redirections?chemin={chemin}", chemin);
    }

    private long compter(String table, String condition, Object... valeurs) {
        var requete = jdbc.sql("select count(*) from " + table + " where " + condition);
        for (int i = 0; i < valeurs.length; i++) {
            requete = requete.param(valeurs[i]);
        }
        return requete.query(Long.class).single();
    }

    // ------------------------------------------------------------------------------------------ catégories

    @Test
    void ladministrationCreeUneCategorieAvecSonAdresseEtLitLArbre() throws Exception {
        String nom = uniqueNom("Climatiseurs");
        JsonNode racine = creerCategorie(nom, null);
        assertThat(racine.get("slug").asString()).startsWith("climatiseurs-");
        assertThat(racine.get("actif").asBoolean()).isTrue();

        JsonNode enfant = creerCategorie(uniqueNom("Splits"), racine.get("id").asLong());
        assertThat(enfant.get("parentId").asLong()).isEqualTo(racine.get("id").asLong());
        assertThat(enfant.get("position").asInt()).isZero();

        JsonNode arbre = corps(appel(get("/api/admin/categories"), null, "ADMIN").andExpect(status().isOk()));
        long presentes = 0;
        for (JsonNode noeud : arbre) {
            if (noeud.get("id").asLong() == racine.get("id").asLong() || noeud.get("id").asLong() == enfant.get("id").asLong()) {
                presentes++;
            }
        }
        assertThat(presentes).isEqualTo(2);
        assertThat(compter("journal_administration", "action = 'CATEGORIE_CREEE' and entite_id = ?",
                String.valueOf(racine.get("id").asLong()))).isEqualTo(1);
    }

    @Test
    void laStructureDuCatalogueEstReserveeAdministration() throws Exception {
        for (String role : List.of("GESTIONNAIRE_STOCK", "SERVICE_CLIENT")) {
            appel(get("/api/admin/categories"), null, role).andExpect(status().isForbidden());
            appel(post("/api/admin/categories"), requete("Refusée", null, null), role).andExpect(status().isForbidden());
            appel(get("/api/admin/marques"), null, role).andExpect(status().isForbidden());
        }
        mockMvc.perform(get("/api/admin/categories")).andExpect(status().isUnauthorized());
    }

    @Test
    void unNomVideOuUneAdresseInvalideSontRefuses() throws Exception {
        appel(post("/api/admin/categories"), requete(" ", null, null), "ADMIN").andExpect(status().isBadRequest());
        Map<String, Object> mauvaise = requete(uniqueNom("Valide"), null, null);
        mauvaise.put("slug", "Pas Valide");
        appel(post("/api/admin/categories"), mauvaise, "ADMIN").andExpect(status().isBadRequest());
    }

    @Test
    void changerLAdresseRedirigeLesAnciennesAdressesVersLaNouvelleSansChaine() throws Exception {
        JsonNode fiche = creerCategorie(uniqueNom("Éviers"), null);
        String premier = fiche.get("slug").asString();
        String deuxieme = "eviers-" + unique("b");
        String troisieme = "eviers-" + unique("c");

        Map<String, Object> corps = pourModifier(fiche);
        corps.put("slug", deuxieme);
        fiche = corps(appel(put("/api/admin/categories/{id}", fiche.get("id").asLong()), corps, "ADMIN").andExpect(status().isOk()));
        corps = pourModifier(fiche);
        corps.put("slug", troisieme);
        appel(put("/api/admin/categories/{id}", fiche.get("id").asLong()), corps, "ADMIN").andExpect(status().isOk());

        // Les deux anciennes adresses mènent directement à l'adresse actuelle (une seule redirection, pas de chaîne)
        for (String ancien : List.of(premier, deuxieme)) {
            redirection("/categorie/" + ancien).andExpect(status().isOk()).andExpect(jsonPath("$.statut").value(301))
                    .andExpect(jsonPath("$.destination").value("/categorie/" + troisieme));
        }
        // Revenir à une ancienne adresse la rend de nouveau courante : elle ne redirige plus
        fiche = lireCategorie(fiche.get("id").asLong());
        corps = pourModifier(fiche);
        corps.put("slug", premier);
        appel(put("/api/admin/categories/{id}", fiche.get("id").asLong()), corps, "ADMIN").andExpect(status().isOk());
        redirection("/categorie/" + premier).andExpect(status().isNotFound());
        redirection("/categorie/" + troisieme).andExpect(jsonPath("$.destination").value("/categorie/" + premier));
    }

    @Test
    void uneAdresseDejaPriseOuAncienneAdresseDUneAutreCategorieEstRefusee() throws Exception {
        JsonNode a = creerCategorie(uniqueNom("Réseau"), null);
        JsonNode b = creerCategorie(uniqueNom("Stockage"), null);

        Map<String, Object> corps = pourModifier(b);
        corps.put("slug", a.get("slug").asString());
        appel(put("/api/admin/categories/{id}", b.get("id").asLong()), corps, "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SLUG_DEJA_UTILISE"));

        // A change d'adresse : son ancienne adresse redirige vers elle, B ne peut pas la prendre
        String ancienneDeA = a.get("slug").asString();
        corps = pourModifier(a);
        corps.put("slug", "reseau-" + unique("x"));
        appel(put("/api/admin/categories/{id}", a.get("id").asLong()), corps, "ADMIN").andExpect(status().isOk());
        corps = pourModifier(b);
        corps.put("slug", ancienneDeA);
        appel(put("/api/admin/categories/{id}", b.get("id").asLong()), corps, "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SLUG_DEJA_UTILISE"));
    }

    @Test
    void desactiverUneCategorieRedirigeVersLaParenteMaisPasTantQueDesSousCategoriesSontActives() throws Exception {
        JsonNode parente = creerCategorie(uniqueNom("Accessoires pro"), null);
        JsonNode enfant = creerCategorie(uniqueNom("Cartes graphiques"), parente.get("id").asLong());
        assertThat(enfant.get("adresseSiDesactivee").asString()).isEqualTo("/categorie/" + parente.get("slug").asString());
        assertThat(estNul(parente.path("adresseSiDesactivee"))).isTrue();

        // La parente a une sous-catégorie active : refus, avec la raison
        Map<String, Object> corps = pourModifier(parente);
        corps.put("actif", false);
        appel(put("/api/admin/categories/{id}", parente.get("id").asLong()), corps, "ADMIN").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("CATEGORIE_ENFANTS_ACTIFS"));

        // L'enfant désactivé : son adresse redirige (301) vers la parente
        corps = pourModifier(enfant);
        corps.put("actif", false);
        appel(put("/api/admin/categories/{id}", enfant.get("id").asLong()), corps, "ADMIN").andExpect(status().isOk())
                .andExpect(jsonPath("$.actif").value(false));
        redirection("/categorie/" + enfant.get("slug").asString()).andExpect(status().isOk())
                .andExpect(jsonPath("$.statut").value(301)).andExpect(jsonPath("$.destination").value("/categorie/" + parente.get("slug").asString()));

        // Réactiver l'enfant sous une parente désactivée est refusé
        JsonNode parenteLue = lireCategorie(parente.get("id").asLong());
        corps = pourModifier(parenteLue);
        corps.put("actif", false);
        appel(put("/api/admin/categories/{id}", parente.get("id").asLong()), corps, "ADMIN").andExpect(status().isOk());
        corps = pourModifier(lireCategorie(enfant.get("id").asLong()));
        corps.put("actif", true);
        appel(put("/api/admin/categories/{id}", enfant.get("id").asLong()), corps, "ADMIN").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("CATEGORIE_PARENT_INACTIF"));
    }

    @Test
    void deplacerUneCategorieRefuseLesBouclesEtUnArbreTropProfond() throws Exception {
        JsonNode niveau1 = creerCategorie(uniqueNom("N1"), null);
        JsonNode niveau2 = creerCategorie(uniqueNom("N2"), niveau1.get("id").asLong());
        JsonNode niveau3 = creerCategorie(uniqueNom("N3"), niveau2.get("id").asLong());

        // Un quatrième niveau dépasse la limite
        appel(post("/api/admin/categories"), requete(uniqueNom("N4"), niveau3.get("id").asLong(), null), "ADMIN")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("CATEGORIE_TROP_PROFONDE"));

        // Placer N1 sous N3 (sa descendante) ferait une boucle
        Map<String, Object> corps = pourModifier(niveau1);
        corps.put("parentId", niveau3.get("id").asLong());
        appel(put("/api/admin/categories/{id}", niveau1.get("id").asLong()), corps, "ADMIN").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("CATEGORIE_PARENT_INVALIDE"));

        // Placer N1 (3 niveaux avec ses descendantes) sous une autre racine dépasserait la limite
        JsonNode autre = creerCategorie(uniqueNom("Autre racine"), null);
        corps.put("parentId", autre.get("id").asLong());
        appel(put("/api/admin/categories/{id}", niveau1.get("id").asLong()), corps, "ADMIN").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("CATEGORIE_TROP_PROFONDE"));

        // Une feuille se déplace sans difficulté, en fin de liste du nouveau parent
        corps = pourModifier(niveau3);
        corps.put("parentId", autre.get("id").asLong());
        appel(put("/api/admin/categories/{id}", niveau3.get("id").asLong()), corps, "ADMIN").andExpect(status().isOk())
                .andExpect(jsonPath("$.parentId").value(autre.get("id").asLong()));
    }

    @Test
    void reordonnerLesCategoriesDUnNiveauExigeLaListeComplete() throws Exception {
        JsonNode racine = creerCategorie(uniqueNom("Rayon"), null);
        long a = creerCategorie(uniqueNom("A"), racine.get("id").asLong()).get("id").asLong();
        long b = creerCategorie(uniqueNom("B"), racine.get("id").asLong()).get("id").asLong();
        long c = creerCategorie(uniqueNom("C"), racine.get("id").asLong()).get("id").asLong();

        appel(post("/api/admin/categories/ordre"), Map.of("parentId", racine.get("id").asLong(), "ids", List.of(c, a, b)), "ADMIN")
                .andExpect(status().isOk());
        assertThat(jdbc.sql("select id from categorie where parent_id = :p order by position").param("p", racine.get("id").asLong())
                .query(Long.class).list()).containsExactly(c, a, b);

        // Liste incomplète ou avec un intrus : refusée, rien ne change
        appel(post("/api/admin/categories/ordre"), Map.of("parentId", racine.get("id").asLong(), "ids", List.of(a, b)), "ADMIN")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("ORDRE_INCOMPLET"));
        appel(post("/api/admin/categories/ordre"), Map.of("parentId", racine.get("id").asLong(), "ids", List.of(a, b, c, racine.get("id").asLong())), "ADMIN")
                .andExpect(status().isUnprocessableContent());
        assertThat(jdbc.sql("select id from categorie where parent_id = :p order by position").param("p", racine.get("id").asLong())
                .query(Long.class).list()).containsExactly(c, a, b);
    }

    @Test
    void uneCategorieAvecDesProduitsOuDesSousCategoriesNeSeSupprimePas() throws Exception {
        JsonNode parente = creerCategorie(uniqueNom("Périphériques"), null);
        JsonNode enfant = creerCategorie(uniqueNom("Mixeurs"), parente.get("id").asLong());
        Categorie entite = enTransaction(em -> em.find(Categorie.class, enfant.get("id").asLong()));
        Produit produit = produit("Mixeur test", marque, entite, true);

        appel(delete("/api/admin/categories/{id}", parente.get("id").asLong()), null, "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CATEGORIE_A_DES_SOUS_CATEGORIES"));
        appel(delete("/api/admin/categories/{id}", enfant.get("id").asLong()), null, "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CATEGORIE_NON_VIDE")).andExpect(jsonPath("$.detail").value(containsString("1 produit")));

        // Une fois le produit parti, l'enfant puis la parente se suppriment ; l'historique d'adresses est nettoyé
        enTransaction(em -> {
            em.remove(em.find(Produit.class, produit.getId()));
            return null;
        });
        Map<String, Object> corps = pourModifier(enfant);
        corps.put("slug", "mixeurs-" + unique("z"));
        appel(put("/api/admin/categories/{id}", enfant.get("id").asLong()), corps, "ADMIN").andExpect(status().isOk());
        assertThat(compter("historique_slug", "type_entite = 'CATEGORIE' and entite_id = ?", enfant.get("id").asLong())).isEqualTo(1);

        appel(delete("/api/admin/categories/{id}", enfant.get("id").asLong()), null, "ADMIN").andExpect(status().isNoContent());
        appel(delete("/api/admin/categories/{id}", parente.get("id").asLong()), null, "ADMIN").andExpect(status().isNoContent());
        assertThat(compter("categorie", "id = ?", enfant.get("id").asLong())).isZero();
        assertThat(compter("historique_slug", "type_entite = 'CATEGORIE' and entite_id = ?", enfant.get("id").asLong())).isZero();
        assertThat(compter("journal_administration", "action = 'CATEGORIE_SUPPRIMEE' and entite_id = ?",
                String.valueOf(enfant.get("id").asLong()))).isEqualTo(1);
    }

    @Test
    void uneCategorieModifieeEntreTempsNEstJamaisEcrasee() throws Exception {
        JsonNode fiche = creerCategorie(uniqueNom("Aspirateurs"), null);
        Map<String, Object> premiere = pourModifier(fiche);
        premiere.put("nom", uniqueNom("Aspirateurs laser"));
        appel(put("/api/admin/categories/{id}", fiche.get("id").asLong()), premiere, "ADMIN").andExpect(status().isOk());

        // Même version lue au départ : la seconde sauvegarde est refusée
        Map<String, Object> seconde = pourModifier(fiche);
        seconde.put("nom", uniqueNom("Aspirateurs jet"));
        appel(put("/api/admin/categories/{id}", fiche.get("id").asLong()), seconde, "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MODIFICATION_CONCURRENTE"));
        // Sans version : refusée aussi
        seconde.put("version", null);
        appel(put("/api/admin/categories/{id}", fiche.get("id").asLong()), seconde, "ADMIN").andExpect(status().isConflict());
    }

    @Test
    void lImageEtLaBanniereSEnvoientSeRemplacentEtLAncienFichierEstSupprime() throws Exception {
        JsonNode fiche = creerCategorie(uniqueNom("Accessoires"), null);
        long id = fiche.get("id").asLong();

        mockMvc.perform(multipart("/api/admin/categories/{id}/image", id)
                        .file(new MockMultipartFile("fichier", "tuile.png", "image/png", ImagesDeTest.image("png", 800, 800)))
                        .with(JwtEquipe.pour(jdbc, "ADMIN")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.imageUrl").isNotEmpty());
        String premier = jdbc.sql("select image_id_public from categorie where id = :i").param("i", id).query(String.class).single();
        assertThat(premier).isNotBlank();
        assertThat(stockage.contient(premier)).isTrue();

        mockMvc.perform(multipart("/api/admin/categories/{id}/image", id)
                        .file(new MockMultipartFile("fichier", "tuile2.png", "image/png", ImagesDeTest.image("png", 900, 900)))
                        .with(JwtEquipe.pour(jdbc, "ADMIN")))
                .andExpect(status().isOk());
        // Suppression asynchrone, après validation de la transaction
        await().untilAsserted(() -> assertThat(stockage.suppressions()).contains(premier));

        mockMvc.perform(multipart("/api/admin/categories/{id}/banniere", id)
                        .file(new MockMultipartFile("fichier", "banniere.png", "image/png", ImagesDeTest.image("png", 1920, 600)))
                        .with(JwtEquipe.pour(jdbc, "ADMIN")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.banniereUrl").isNotEmpty());

        // Retirer l'image efface l'URL et supprime le fichier ; un fichier qui n'est pas une image est refusé
        appel(delete("/api/admin/categories/{id}/image", id), null, "ADMIN").andExpect(status().isOk())
                .andExpect(jsonPath("$.imageUrl").doesNotExist());
        mockMvc.perform(multipart("/api/admin/categories/{id}/banniere", id)
                        .file(new MockMultipartFile("fichier", "faux.png", "image/png", "pas une image".getBytes()))
                        .with(JwtEquipe.pour(jdbc, "ADMIN")))
                .andExpect(status().isUnprocessableContent());
    }

    // ------------------------------------------------------------------------------------------ marques

    private Map<String, Object> requeteMarque(String nom, Long version) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("nom", nom);
        m.put("version", version);
        return m;
    }

    @Test
    void lesMarquesSeCreentSeModifientEtRedirigentLAncienneAdresse() throws Exception {
        String nom = uniqueNom("Westpoint");
        JsonNode creee = corps(appel(post("/api/admin/marques"), requeteMarque(nom, null), "ADMIN").andExpect(status().isCreated()));
        String ancien = creee.get("slug").asString();
        assertThat(ancien).startsWith("westpoint-");

        Map<String, Object> corps = requeteMarque(nom, creee.get("version").asLong());
        corps.put("slug", "westpoint-" + unique("nouveau"));
        corps.put("metaTitre", "Westpoint au Sénégal");
        JsonNode modifiee = corps(appel(put("/api/admin/marques/{id}", creee.get("id").asLong()), corps, "ADMIN").andExpect(status().isOk()));
        assertThat(modifiee.get("version").asLong()).isGreaterThan(creee.get("version").asLong());
        redirection("/marque/" + ancien).andExpect(status().isOk()).andExpect(jsonPath("$.statut").value(301))
                .andExpect(jsonPath("$.destination").value("/marque/" + modifiee.get("slug").asString()));

        // Verrou optimiste : la version d'avant la modification est refusée
        appel(put("/api/admin/marques/{id}", creee.get("id").asLong()), corps, "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MODIFICATION_CONCURRENTE"));
        // L'ancienne adresse d'une marque ne peut pas être reprise par une autre
        JsonNode autre = corps(appel(post("/api/admin/marques"), requeteMarque(uniqueNom("Autre"), null), "ADMIN").andExpect(status().isCreated()));
        Map<String, Object> reprise = requeteMarque(autre.get("nom").asString(), autre.get("version").asLong());
        reprise.put("slug", ancien);
        appel(put("/api/admin/marques/{id}", autre.get("id").asLong()), reprise, "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SLUG_DEJA_UTILISE"));
    }

    @Test
    void uneMarquePorteeParDesProduitsNeSeSupprimePasEtSonLogoSeRemplace() throws Exception {
        Marque portee = marque(uniqueNom("Portée"));
        Categorie categorie = categorie("Rayon marque", null, 0, true);
        Produit produit = produit("Produit marque", portee, categorie, true);

        appel(delete("/api/admin/marques/{id}", portee.getId()), null, "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MARQUE_UTILISEE")).andExpect(jsonPath("$.detail").value(containsString("1 produit")));

        mockMvc.perform(multipart("/api/admin/marques/{id}/logo", portee.getId())
                        .file(new MockMultipartFile("fichier", "logo.png", "image/png", ImagesDeTest.image("png", 600, 300)))
                        .with(JwtEquipe.pour(jdbc, "ADMIN")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.logoUrl").isNotEmpty());
        appel(delete("/api/admin/marques/{id}/logo", portee.getId()), null, "ADMIN").andExpect(status().isOk())
                .andExpect(jsonPath("$.logoUrl").doesNotExist());

        enTransaction(em -> {
            em.remove(em.find(Produit.class, produit.getId()));
            return null;
        });
        appel(delete("/api/admin/marques/{id}", portee.getId()), null, "ADMIN").andExpect(status().isNoContent());
        assertThat(compter("marque", "id = ?", portee.getId())).isZero();
    }

    // ------------------------------------------------------------------------------------------ renommage confirmé

    @Test
    void renommerUneMarquePorteeParDesProduitsExigeUneConfirmationEtGardeLAdresse() throws Exception {
        Marque portee = marque(uniqueNom("Elactron"));
        Categorie categorie = categorie("Rayon renommage", null, 0, true);
        produit("Split renommage", portee, categorie, true);
        produit("Brouillon renommage", portee, categorie, false);
        JsonNode fiche = corps(appel(get("/api/admin/marques/{id}", portee.getId()), null, "ADMIN").andExpect(status().isOk()));
        String nouveauNom = uniqueNom("Roch");
        Map<String, Object> corps = requeteMarque(nouveauNom, fiche.get("version").asLong());

        // Sans confirmation : refus, rien ne change (aucun écran ni import ne renomme par mégarde)
        appel(put("/api/admin/marques/{id}", portee.getId()), corps, "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RENOMMAGE_A_CONFIRMER"))
                .andExpect(jsonPath("$.detail").value(containsString("2 produits (brouillons compris) passeront de « "
                        + portee.getNom() + " » à « " + nouveauNom + " »")))
                .andExpect(jsonPath("$.utilisations").value(2)).andExpect(jsonPath("$.adresseChangee").value(false));
        assertThat(jdbc.sql("select nom from marque where id = :id").param("id", portee.getId()).query(String.class).single())
                .isEqualTo(portee.getNom());

        // Confirmé : renommée, adresse inchangée (le slug vide garde l'adresse), aucune redirection créée
        appel(put("/api/admin/marques/{id}?confirmerRenommage=true", portee.getId()), corps, "ADMIN").andExpect(status().isOk())
                .andExpect(jsonPath("$.nom").value(nouveauNom)).andExpect(jsonPath("$.slug").value(portee.getSlug()));
        assertThat(compter("historique_slug", "type_entite = 'MARQUE' and entite_id = ?", portee.getId())).isZero();
    }

    @Test
    void changerLAdresseDUneMarqueUtiliseeLAnnonceEtRedirigeApresConfirmation() throws Exception {
        Marque portee = marque(uniqueNom("Finix"));
        produit("Congélateur adresse", portee, categorie("Rayon adresse", null, 0, true), true);
        JsonNode fiche = corps(appel(get("/api/admin/marques/{id}", portee.getId()), null, "ADMIN").andExpect(status().isOk()));
        Map<String, Object> corps = requeteMarque(portee.getNom(), fiche.get("version").asLong());
        String nouveau = "finix-" + unique("adr");
        corps.put("slug", nouveau);

        appel(put("/api/admin/marques/{id}", portee.getId()), corps, "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RENOMMAGE_A_CONFIRMER")).andExpect(jsonPath("$.adresseChangee").value(true))
                .andExpect(jsonPath("$.detail").value(containsString("/marque/" + portee.getSlug() + " redirigera définitivement (301)")));
        appel(put("/api/admin/marques/{id}?confirmerRenommage=true", portee.getId()), corps, "ADMIN").andExpect(status().isOk());
        redirection("/marque/" + portee.getSlug()).andExpect(jsonPath("$.statut").value(301))
                .andExpect(jsonPath("$.destination").value("/marque/" + nouveau));
    }

    @Test
    void uneMarqueSansProduitSeRenommeSansConfirmationEtLesAutresChampsNeLaDemandentJamais() throws Exception {
        JsonNode creee = corps(appel(post("/api/admin/marques"), requeteMarque(uniqueNom("Libre"), null), "ADMIN")
                .andExpect(status().isCreated()));
        appel(put("/api/admin/marques/{id}", creee.get("id").asLong()),
                requeteMarque(uniqueNom("Libre renommée"), creee.get("version").asLong()), "ADMIN").andExpect(status().isOk());

        Marque portee = marque(uniqueNom("Portée texte"));
        produit("Produit texte", portee, categorie("Rayon texte", null, 0, true), true);
        JsonNode fiche = corps(appel(get("/api/admin/marques/{id}", portee.getId()), null, "ADMIN").andExpect(status().isOk()));
        Map<String, Object> corps = requeteMarque(portee.getNom(), fiche.get("version").asLong());
        corps.put("metaTitre", "Texte pour Google");
        appel(put("/api/admin/marques/{id}", portee.getId()), corps, "ADMIN").andExpect(status().isOk());
    }

    @Test
    void renommerUneCategorieQuiContientDesProduitsExigeUneConfirmation() throws Exception {
        JsonNode parente = creerCategorie(uniqueNom("Froid"), null);
        JsonNode enfant = creerCategorie(uniqueNom("Congélateurs"), parente.get("id").asLong());
        Categorie entite = enTransaction(em -> em.find(Categorie.class, enfant.get("id").asLong()));
        produit("Congélateur coffre", marque, entite, false);

        // Les produits des sous-catégories comptent : le fil d'Ariane de la parente change aussi
        Map<String, Object> corps = pourModifier(parente);
        corps.put("nom", uniqueNom("Froid commercial"));
        appel(put("/api/admin/categories/{id}", parente.get("id").asLong()), corps, "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RENOMMAGE_A_CONFIRMER"))
                .andExpect(jsonPath("$.detail").value(containsString("1 produit (brouillons et sous-catégories compris) sera rangé")));
        appel(put("/api/admin/categories/{id}?confirmerRenommage=true", parente.get("id").asLong()), corps, "ADMIN")
                .andExpect(status().isOk()).andExpect(jsonPath("$.slug").value(parente.get("slug").asString()));
    }

    // ------------------------------------------------------------------------------------------ récupérer une ancienne adresse

    @Test
    void lAncienneAdresseDUneAutreMarqueSeRecupereApresConfirmationEtLaRedirectionDisparait() throws Exception {
        // « Roch » a gardé l'adresse de son ancien nom (« elactron-… ») en redirection 301
        String nomRoch = uniqueNom("Roch");
        JsonNode roch = corps(appel(post("/api/admin/marques"), requeteMarque(nomRoch, null), "ADMIN").andExpect(status().isCreated()));
        String ancienne = roch.get("slug").asString();
        Map<String, Object> changement = requeteMarque(nomRoch, roch.get("version").asLong());
        changement.put("slug", "roch-" + unique("r"));
        appel(put("/api/admin/marques/{id}", roch.get("id").asLong()), changement, "ADMIN").andExpect(status().isOk());

        JsonNode elactron = corps(appel(post("/api/admin/marques"), requeteMarque(uniqueNom("Elactron"), null), "ADMIN")
                .andExpect(status().isCreated()));
        Map<String, Object> reprise = requeteMarque(elactron.get("nom").asString(), elactron.get("version").asLong());
        reprise.put("slug", ancienne);

        // Sans accord : refus qui nomme la marque et propose la récupération
        appel(put("/api/admin/marques/{id}", elactron.get("id").asLong()), reprise, "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SLUG_DEJA_UTILISE")).andExpect(jsonPath("$.recuperable").value(true))
                .andExpect(jsonPath("$.detenteur").value("la marque « " + nomRoch + " »"))
                .andExpect(jsonPath("$.detail").value(containsString("/marque/" + ancienne + " redirige vers elle (301)")));
        redirection("/marque/" + ancienne).andExpect(jsonPath("$.statut").value(301));

        // Avec accord : l'adresse change de marque, la redirection de « Roch » est supprimée, le journal la garde
        appel(put("/api/admin/marques/{id}?recupererAdresse=true", elactron.get("id").asLong()), reprise, "ADMIN")
                .andExpect(status().isOk()).andExpect(jsonPath("$.slug").value(ancienne));
        assertThat(compter("historique_slug", "type_entite = 'MARQUE' and ancien_slug = ? and entite_id = ?", ancienne,
                roch.get("id").asLong())).isZero();
        redirection("/marque/" + ancienne).andExpect(status().isNotFound());
        assertThat(compter("journal_administration", "action = 'ADRESSE_RECUPEREE' and entite_id = ?",
                String.valueOf(elactron.get("id").asLong()))).isEqualTo(1);
    }

    @Test
    void lAdresseActuelleDUneAutreMarqueNeSeRecuperePas() throws Exception {
        JsonNode premiere = corps(appel(post("/api/admin/marques"), requeteMarque(uniqueNom("Sonashi"), null), "ADMIN")
                .andExpect(status().isCreated()));
        JsonNode seconde = corps(appel(post("/api/admin/marques"), requeteMarque(uniqueNom("Regal"), null), "ADMIN")
                .andExpect(status().isCreated()));
        Map<String, Object> reprise = requeteMarque(seconde.get("nom").asString(), seconde.get("version").asLong());
        reprise.put("slug", premiere.get("slug").asString());
        appel(put("/api/admin/marques/{id}?recupererAdresse=true", seconde.get("id").asLong()), reprise, "ADMIN")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SLUG_DEJA_UTILISE"))
                .andExpect(jsonPath("$.recuperable").value(false))
                .andExpect(jsonPath("$.detail").value(containsString("adresse actuelle de la marque « " + premiere.get("nom").asString())));
        assertThat(compter("journal_administration", "action = 'ADRESSE_RECUPEREE' and entite_id = ?",
                String.valueOf(seconde.get("id").asLong()))).isZero();
    }

    @Test
    void uneNouvelleCategoriePeutRecupererLAncienneAdresseDUneAutre() throws Exception {
        JsonNode ancienne = creerCategorie(uniqueNom("Clim"), null);
        String slug = ancienne.get("slug").asString();
        Map<String, Object> corps = pourModifier(ancienne);
        corps.put("slug", "climatisation-" + unique("c"));
        appel(put("/api/admin/categories/{id}", ancienne.get("id").asLong()), corps, "ADMIN").andExpect(status().isOk());

        Map<String, Object> nouvelle = requete(uniqueNom("Climatiseurs"), null, null);
        nouvelle.put("slug", slug);
        appel(post("/api/admin/categories"), nouvelle, "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.recuperable").value(true))
                .andExpect(jsonPath("$.detenteur").value("la catégorie « " + ancienne.get("nom").asString() + " »"));
        JsonNode creee = corps(appel(post("/api/admin/categories?recupererAdresse=true"), nouvelle, "ADMIN")
                .andExpect(status().isCreated()));
        assertThat(creee.get("slug").asString()).isEqualTo(slug);
        redirection("/categorie/" + slug).andExpect(status().isNotFound());
        assertThat(compter("journal_administration", "action = 'ADRESSE_RECUPEREE' and entite_type = 'CATEGORIE' and avant->>'slug' = ?",
                slug)).isEqualTo(1);
    }
}
