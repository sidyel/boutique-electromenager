package sn.boutique.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.boutique.catalogue.modele.Categorie;
import sn.boutique.catalogue.modele.DefinitionCaracteristique;
import sn.boutique.catalogue.modele.Marque;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.catalogue.modele.TypeCaracteristique;
import sn.boutique.support.JwtEquipe;
import tools.jackson.databind.JsonNode;

/**
 * Définitions de caractéristiques dans le back-office (6d) : clé unique dans la branche de l'arbre, type figé dès qu'une valeur
 * existe, options de liste utilisées, position de la carte produit, ordre, héritage et suppression avec confirmation du nombre
 * de valeurs concernées.
 */
class DefinitionAdminTest extends CatalogueTestBase {

    private static final String URL = "/api/admin/definitions-caracteristiques";

    @Autowired
    JdbcClient jdbc;

    private Categorie racine;
    private Categorie splits;
    private Marque marque;

    @BeforeEach
    void preparer() {
        racine = categorie("Électroménager def", null, 0, true);
        splits = categorie("Splits def", racine, 0, true);
        marque = marque("Marque def");
    }

    // ------------------------------------------------------------------------------------------ aides

    private ResultActions appel(MockHttpServletRequestBuilder requete, Object corps, String role) throws Exception {
        requete.with(JwtEquipe.pour(jdbc, role));
        if (corps != null) {
            requete.contentType(MediaType.APPLICATION_JSON).content(jsonMapper.writeValueAsString(corps));
        }
        return mockMvc.perform(requete);
    }

    private Map<String, Object> requete(Categorie categorie, String cle, String libelle, TypeCaracteristique type) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("categorieId", categorie.getId());
        m.put("cle", cle);
        m.put("libelle", libelle);
        m.put("type", type.name());
        m.put("groupe", "Général");
        m.put("filtrable", false);
        m.put("cleRecherche", false);
        return m;
    }

    private JsonNode creer(Map<String, Object> corps) throws Exception {
        return corps(appel(post(URL), corps, "ADMIN").andExpect(status().isCreated()));
    }

    /** Corps de modification : la ligne lue, avec les changements voulus par l'appelant. */
    private Map<String, Object> pourModifier(JsonNode ligne) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("libelle", ligne.get("libelle").asString());
        m.put("unite", ligne.path("unite").isString() ? ligne.get("unite").asString() : null);
        m.put("type", ligne.get("type").asString());
        m.put("groupe", ligne.get("groupe").asString());
        m.put("filtrable", ligne.get("filtrable").asBoolean());
        m.put("cleRecherche", ligne.get("cleRecherche").asBoolean());
        m.put("ordre", ligne.get("ordre").asInt());
        m.put("ordreCarte", ligne.path("ordreCarte").isNumber() ? ligne.get("ordreCarte").asInt() : null);
        m.put("libelleCourt", ligne.path("libelleCourt").isString() ? ligne.get("libelleCourt").asString() : null);
        m.put("options", ligne.path("options").isArray() ? jsonMapper.convertValue(ligne.get("options"), List.class) : null);
        m.put("version", ligne.get("version").asLong());
        return m;
    }

    private void valeurSur(DefinitionCaracteristique definition, Categorie categorie, Object valeur) {
        Produit produit = produit("Produit avec valeur", marque, categorie, true);
        enTransaction(em -> {
            valeur(em, em.find(Produit.class, produit.getId()), definition, null, valeur);
            return null;
        });
    }

    private DefinitionCaracteristique entite(long id) {
        return enTransaction(em -> em.find(DefinitionCaracteristique.class, id));
    }

    // ------------------------------------------------------------------------------------------ tests

    @Test
    void laCreationFabriqueUneDefinitionAvecSonOrdreEtSesOptions() throws Exception {
        Map<String, Object> corps = requete(splits, "systeme_" + unique("a").replace("-", "_"), "Système", TypeCaracteristique.LISTE);
        corps.put("options", List.of("Windows 11", "FreeDOS", "Windows 11", " Linux "));
        corps.put("filtrable", true);
        JsonNode creee = creer(corps);
        assertThat(creee.get("herite").asBoolean()).isFalse();
        assertThat(creee.get("filtrable").asBoolean()).isTrue();
        // Doublons et espaces superflus écartés, ordre conservé
        assertThat(jsonMapper.convertValue(creee.get("options"), List.class)).containsExactly("Windows 11", "FreeDOS", "Linux");
        assertThat(creee.get("ordre").asInt()).isEqualTo(1);

        // Un type autre que LISTE n'a pas d'options
        Map<String, Object> texte = requete(splits, "couleur_" + unique("b").replace("-", "_"), "Couleur", TypeCaracteristique.TEXTE);
        texte.put("options", List.of("Noir"));
        JsonNode simple = creer(texte);
        assertThat(simple.path("options").isArray()).isFalse();
        assertThat(simple.get("ordre").asInt()).isEqualTo(2);

        assertThat(jdbc.sql("select count(*) from journal_administration where action = 'DEFINITION_CREEE' and entite_id = :id")
                .param("id", String.valueOf(creee.get("id").asLong())).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void uneCleInvalideOuSansAmbiguiteEstExigee() throws Exception {
        Map<String, Object> invalide = requete(splits, "Mémoire Vive", "Volume", TypeCaracteristique.NOMBRE);
        appel(post(URL), invalide, "ADMIN").andExpect(status().isBadRequest());
        invalide.put("cle", "");
        appel(post(URL), invalide, "ADMIN").andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("CLE_REQUISE"));

        String cle = "volume_" + unique("c").replace("-", "_");
        creer(requete(racine, cle, "Mémoire", TypeCaracteristique.NOMBRE));
        // La même clé sur une sous-catégorie (qui hérite de la définition) serait ambiguë ; idem sur la catégorie elle-même
        appel(post(URL), requete(splits, cle, "Volume utile", TypeCaracteristique.NOMBRE), "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CLE_DEJA_UTILISEE"));
        appel(post(URL), requete(racine, cle, "Autre", TypeCaracteristique.NOMBRE), "ADMIN").andExpect(status().isConflict());
        // ... et sur la catégorie parente d'une définition déjà posée plus bas
        String cleBas = "gpu_" + unique("d").replace("-", "_");
        creer(requete(splits, cleBas, "Groupe frigorifique", TypeCaracteristique.TEXTE));
        appel(post(URL), requete(racine, cleBas, "Moteur", TypeCaracteristique.TEXTE), "ADMIN").andExpect(status().isConflict());
        // Une autre branche de l'arbre peut réutiliser la clé
        creer(requete(categorie("Aspirateurs def", null, 1, true), cleBas, "Moteur aspirateur", TypeCaracteristique.TEXTE));
    }

    @Test
    void laListeDUneCategorieMontreLesDefinitionsHeriteesEtLeNombreDeValeurs() throws Exception {
        JsonNode parente = creer(requete(racine, "poids_" + unique("e").replace("-", "_"), "Poids", TypeCaracteristique.NOMBRE));
        JsonNode propre = creer(requete(splits, "evier_" + unique("f").replace("-", "_"), "Évier", TypeCaracteristique.TEXTE));
        valeurSur(entite(propre.get("id").asLong()), splits, "15,6 pouces");

        JsonNode liste = corps(appel(get(URL).param("categorieId", String.valueOf(splits.getId())), null, "ADMIN").andExpect(status().isOk()));
        JsonNode heritee = null;
        JsonNode directe = null;
        for (JsonNode ligne : liste) {
            if (ligne.get("id").asLong() == parente.get("id").asLong()) heritee = ligne;
            if (ligne.get("id").asLong() == propre.get("id").asLong()) directe = ligne;
        }
        assertThat(heritee).isNotNull();
        assertThat(heritee.get("herite").asBoolean()).isTrue();
        assertThat(directe).isNotNull();
        assertThat(directe.get("herite").asBoolean()).isFalse();
        assertThat(directe.get("valeurs").asInt()).isEqualTo(1);
        assertThat(directe.get("produits").asInt()).isEqualTo(1);
    }

    @Test
    void leTypeNeChangePlusDesQuUneValeurExiste() throws Exception {
        JsonNode ligne = creer(requete(splits, "poids_" + unique("g").replace("-", "_"), "Poids", TypeCaracteristique.NOMBRE));
        // Sans valeur, le type peut changer
        Map<String, Object> corps = pourModifier(ligne);
        corps.put("type", "TEXTE");
        ligne = corps(appel(put(URL + "/{id}", ligne.get("id").asLong()), corps, "ADMIN").andExpect(status().isOk()));
        assertThat(ligne.get("type").asString()).isEqualTo("TEXTE");

        valeurSur(entite(ligne.get("id").asLong()), splits, "1,8 kg");
        corps = pourModifier(ligne);
        corps.put("type", "NOMBRE");
        appel(put(URL + "/{id}", ligne.get("id").asLong()), corps, "ADMIN").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TYPE_FIGE")).andExpect(jsonPath("$.detail").value(containsString("1 valeur")));
        // Le libellé, lui, peut changer, après confirmation : il s'affiche sur chaque fiche renseignée
        corps = pourModifier(ligne);
        corps.put("libelle", "Poids net");
        appel(put(URL + "/{id}", ligne.get("id").asLong()), corps, "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RENOMMAGE_A_CONFIRMER"))
                .andExpect(jsonPath("$.detail").value(containsString("1 fiche produit affichera « Poids net » au lieu de « Poids »")));
        appel(put(URL + "/{id}?confirmerRenommage=true", ligne.get("id").asLong()), corps, "ADMIN").andExpect(status().isOk())
                .andExpect(jsonPath("$.libelle").value("Poids net"));
        // Changer l'unité aussi change le sens des valeurs affichées
        corps = pourModifier(corps(appel(get(URL + "/{id}", ligne.get("id").asLong()), null, "ADMIN").andExpect(status().isOk())));
        corps.put("unite", "kg");
        appel(put(URL + "/{id}", ligne.get("id").asLong()), corps, "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString("« Poids net (kg) » au lieu de « Poids net »")));
    }

    @Test
    void uneOptionDeListeUtiliseeParUnProduitNePeutPasDisparaitre() throws Exception {
        Map<String, Object> corps = requete(splits, "systeme_" + unique("h").replace("-", "_"), "Système", TypeCaracteristique.LISTE);
        corps.put("options", List.of("Windows 11", "FreeDOS"));
        JsonNode ligne = creer(corps);
        valeurSur(entite(ligne.get("id").asLong()), splits, "FreeDOS");

        Map<String, Object> retrait = pourModifier(ligne);
        retrait.put("options", List.of("Windows 11", "Linux"));
        appel(put(URL + "/{id}", ligne.get("id").asLong()), retrait, "ADMIN").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("OPTION_UTILISEE")).andExpect(jsonPath("$.detail").value(containsString("FreeDOS")));
        Map<String, Object> ajout = pourModifier(ligne);
        ajout.put("options", List.of("Windows 11", "FreeDOS", "Linux"));
        appel(put(URL + "/{id}", ligne.get("id").asLong()), ajout, "ADMIN").andExpect(status().isOk());
    }

    @Test
    void laPositionSurLaCarteProduitEstUniqueDansLaCategorieEtLeLibelleCourtEstBorne() throws Exception {
        JsonNode premiere = creer(requete(splits, "volume_" + unique("i").replace("-", "_"), "Volume utile", TypeCaracteristique.NOMBRE));
        JsonNode seconde = creer(requete(splits, "cpu_" + unique("j").replace("-", "_"), "Compresseur", TypeCaracteristique.TEXTE));

        Map<String, Object> corps = pourModifier(premiere);
        corps.put("ordreCarte", 1);
        corps.put("libelleCourt", "Volume");
        appel(put(URL + "/{id}", premiere.get("id").asLong()), corps, "ADMIN").andExpect(status().isOk())
                .andExpect(jsonPath("$.ordreCarte").value(1)).andExpect(jsonPath("$.libelleCourt").value("Volume"));

        corps = pourModifier(seconde);
        corps.put("ordreCarte", 1);
        appel(put(URL + "/{id}", seconde.get("id").asLong()), corps, "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ORDRE_CARTE_PRIS")).andExpect(jsonPath("$.detail").value(containsString("Volume utile")));
        corps.put("ordreCarte", 5);
        appel(put(URL + "/{id}", seconde.get("id").asLong()), corps, "ADMIN").andExpect(status().isBadRequest());
        corps.put("ordreCarte", 2);
        corps.put("libelleCourt", "Un libellé beaucoup trop long pour la carte");
        appel(put(URL + "/{id}", seconde.get("id").asLong()), corps, "ADMIN").andExpect(status().isBadRequest());
    }

    @Test
    void uneModificationConcurrenteEstRefusee() throws Exception {
        JsonNode ligne = creer(requete(splits, "cle_" + unique("k").replace("-", "_"), "Libellé", TypeCaracteristique.TEXTE));
        Map<String, Object> premiere = pourModifier(ligne);
        premiere.put("libelle", "Première");
        appel(put(URL + "/{id}", ligne.get("id").asLong()), premiere, "ADMIN").andExpect(status().isOk());
        Map<String, Object> perimee = pourModifier(ligne);
        perimee.put("libelle", "Seconde");
        appel(put(URL + "/{id}", ligne.get("id").asLong()), perimee, "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MODIFICATION_CONCURRENTE"));
    }

    @Test
    void lOrdreDesDefinitionsPropresSeReordonneAvecLaListeComplete() throws Exception {
        long a = creer(requete(splits, "a_" + unique("l").replace("-", "_"), "A", TypeCaracteristique.TEXTE)).get("id").asLong();
        long b = creer(requete(splits, "b_" + unique("m").replace("-", "_"), "B", TypeCaracteristique.TEXTE)).get("id").asLong();
        long c = creer(requete(splits, "c_" + unique("n").replace("-", "_"), "C", TypeCaracteristique.TEXTE)).get("id").asLong();

        appel(post(URL + "/ordre"), Map.of("categorieId", splits.getId(), "ids", List.of(c, a, b)), "ADMIN").andExpect(status().isOk());
        assertThat(jdbc.sql("select id from definition_caracteristique where categorie_id = :c order by ordre")
                .param("c", splits.getId()).query(Long.class).list()).containsExactly(c, a, b);
        appel(post(URL + "/ordre"), Map.of("categorieId", splits.getId(), "ids", List.of(a, b)), "ADMIN")
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("ORDRE_INCOMPLET"));
    }

    @Test
    void supprimerUneDefinitionUtiliseeExigeLaConfirmationDuNombreDeValeurs() throws Exception {
        JsonNode ligne = creer(requete(splits, "poids_" + unique("o").replace("-", "_"), "Poids", TypeCaracteristique.TEXTE));
        long id = ligne.get("id").asLong();
        valeurSur(entite(id), splits, "1,8 kg");
        valeurSur(entite(id), splits, "2,1 kg");

        // Sans confirmation, ou avec un chiffre périmé : refusé, avec le nombre de valeurs concernées
        appel(delete(URL + "/{id}", id), null, "ADMIN").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFIRMATION_REQUISE")).andExpect(jsonPath("$.detail").value(containsString("2 valeur(s)")));
        appel(delete(URL + "/{id}", id).param("valeurs", "1"), null, "ADMIN").andExpect(status().isConflict());
        assertThat(jdbc.sql("select count(*) from valeur_caracteristique where definition_id = :i").param("i", id).query(Long.class).single()).isEqualTo(2);

        appel(delete(URL + "/{id}", id).param("valeurs", "2"), null, "ADMIN").andExpect(status().isNoContent());
        assertThat(jdbc.sql("select count(*) from valeur_caracteristique where definition_id = :i").param("i", id).query(Long.class).single()).isZero();
        assertThat(jdbc.sql("select count(*) from definition_caracteristique where id = :i").param("i", id).query(Long.class).single()).isZero();
        assertThat(jdbc.sql("select apres::text from journal_administration where action = 'DEFINITION_SUPPRIMEE' and entite_id = :i")
                .param("i", String.valueOf(id)).query(String.class).list()).isNotNull();

        // Sans valeur, la suppression ne demande rien
        JsonNode vide = creer(requete(splits, "vide_" + unique("p").replace("-", "_"), "Vide", TypeCaracteristique.TEXTE));
        appel(delete(URL + "/{id}", vide.get("id").asLong()), null, "ADMIN").andExpect(status().isNoContent());
    }
}
