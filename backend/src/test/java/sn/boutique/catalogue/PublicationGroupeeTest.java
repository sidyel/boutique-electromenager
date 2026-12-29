package sn.boutique.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.LongStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.ResultActions;
import sn.boutique.catalogue.modele.Categorie;
import sn.boutique.catalogue.modele.Marque;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.catalogue.modele.TypeMedia;
import sn.boutique.catalogue.service.ProduitAdminService;
import sn.boutique.support.JwtEquipe;
import tools.jackson.databind.JsonNode;

/** Publier ou masquer une sélection : aperçu sans écriture, refus motivés, 200 au plus, filtre « Brouillons publiables ». */
class PublicationGroupeeTest extends CatalogueTestBase {

    @Autowired
    JdbcClient jdbc;

    private Categorie categorie;
    private Marque marque;

    @BeforeEach
    void preparer() {
        categorie = categorie("Rayon groupé " + unique("c"), null, 0, true);
        marque = marque("Marque groupée");
    }

    private Produit brouillon(String nom, Consumer<Produit> complement) {
        return produit(nom + " " + unique("p"), marque, categorie, p -> {
            p.ajouterVariante(unique("GRP"), "1 CV", 200_000, 1);
            complement.accept(p);
            p.setActif(false);
        });
    }

    private Produit complet(String nom) {
        return brouillon(nom, p -> p.ajouterMedia(TypeMedia.IMAGE, "https://exemple.sn/" + unique("i") + ".jpg", "Photo de face"));
    }

    private ResultActions envoyer(String chemin, String action, List<Long> ids, String role) throws Exception {
        return mockMvc.perform(post(chemin).with(JwtEquipe.pour(jdbc, role)).contentType(MediaType.APPLICATION_JSON)
                .content(jsonMapper.writeValueAsString(Map.of("action", action, "ids", ids))));
    }

    private boolean actif(Produit p) {
        return jdbc.sql("select actif from produit where id = :id").param("id", p.getId()).query(Boolean.class).single();
    }

    private static List<Long> ids(JsonNode liste) {
        List<Long> ids = new ArrayList<>();
        liste.forEach(e -> ids.add(e.get("id").asLong()));
        return ids;
    }

    @Test
    void lApercuNeChangeRienEtDitCeQuiSeraPublieDejaPublieOuRefuse() throws Exception {
        Produit pret = complet("Pret");
        Produit sansImage = brouillon("Sans image", p -> { });
        Produit enLigne = complet("En ligne");
        jdbc.sql("update produit set actif = true where id = :id").param("id", enLigne.getId()).update();
        Produit retire = complet("Retiré");
        jdbc.sql("update produit set date_retrait = now() where id = :id").param("id", retire.getId()).update();

        JsonNode apercu = corps(envoyer("/api/admin/produits/publication-groupee/apercu", "PUBLIER",
                List.of(pret.getId(), sansImage.getId(), enLigne.getId(), retire.getId(), 999_999_999L), "ADMIN")
                .andExpect(status().isOk()));
        assertThat(apercu.get("applique").asBoolean()).isFalse();
        assertThat(ids(apercu.get("traites"))).containsExactly(pret.getId());
        assertThat(ids(apercu.get("dejaFaits"))).containsExactly(enLigne.getId());
        assertThat(ids(apercu.get("refus"))).containsExactly(sansImage.getId(), retire.getId());
        assertThat(apercu.get("refus").get(0).get("motifs").get(0).asString()).isEqualTo("il manque une image principale");
        assertThat(apercu.get("refus").get(1).get("motifs").get(0).asString()).startsWith("retiré du catalogue");
        assertThat(apercu.get("introuvables").get(0).asLong()).isEqualTo(999_999_999L);
        assertThat(actif(pret)).as("l'aperçu n'écrit rien").isFalse();
    }

    @Test
    void laPublicationTraiteChaqueProduitSeparementEtJournalise() throws Exception {
        Produit premier = complet("Premier");
        Produit second = complet("Second");
        Produit incomplet = brouillon("Incomplet", p -> { });

        JsonNode rapport = corps(envoyer("/api/admin/produits/publication-groupee", "PUBLIER",
                List.of(premier.getId(), incomplet.getId(), second.getId(), premier.getId()), "ADMIN").andExpect(status().isOk()));
        assertThat(rapport.get("applique").asBoolean()).isTrue();
        assertThat(ids(rapport.get("traites"))).as("doublon ignoré").containsExactly(premier.getId(), second.getId());
        assertThat(ids(rapport.get("refus"))).containsExactly(incomplet.getId());
        assertThat(actif(premier)).isTrue();
        assertThat(actif(second)).isTrue();
        assertThat(actif(incomplet)).isFalse();
        // Visible tout de suite sur le site : caches vidés
        lire("/api/produits/" + premier.getSlug()).andExpect(status().isOk());
        assertThat(jdbc.sql("select count(*) from journal_administration where action = 'PRODUIT_PUBLIE' and entite_id in (:a, :b)"
                        + " and details = 'publication groupée'")
                .param("a", String.valueOf(premier.getId())).param("b", String.valueOf(second.getId())).query(Long.class).single())
                .isEqualTo(2);

        // Masquer la sélection : le produit déjà hors ligne est laissé tel quel
        JsonNode masquage = corps(envoyer("/api/admin/produits/publication-groupee", "MASQUER",
                List.of(premier.getId(), incomplet.getId()), "ADMIN").andExpect(status().isOk()));
        assertThat(ids(masquage.get("traites"))).containsExactly(premier.getId());
        assertThat(ids(masquage.get("dejaFaits"))).containsExactly(incomplet.getId());
        assertThat(actif(premier)).isFalse();
        lire("/api/produits/" + premier.getSlug()).andExpect(status().isNotFound());
    }

    @Test
    void unLotDePlusDe200ProduitsOuVideEstRefuse() throws Exception {
        List<Long> trop = LongStream.rangeClosed(1, 201).boxed().toList();
        envoyer("/api/admin/produits/publication-groupee", "PUBLIER", trop, "ADMIN").andExpect(status().isBadRequest());
        envoyer("/api/admin/produits/publication-groupee/apercu", "PUBLIER", List.of(), "ADMIN").andExpect(status().isBadRequest());
        envoyer("/api/admin/produits/publication-groupee/apercu", "PUBLIER",
                LongStream.rangeClosed(1, 200).boxed().toList(), "ADMIN").andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"GESTIONNAIRE_STOCK", "SERVICE_CLIENT"})
    void reserveeALAdministration(String role) throws Exception {
        Produit pret = complet("Rôle");
        envoyer("/api/admin/produits/publication-groupee", "PUBLIER", List.of(pret.getId()), role).andExpect(status().isForbidden());
        assertThat(actif(pret)).isFalse();
    }

    @Test
    void leFiltreBrouillonsPubliablesDitLaMemeChoseQueLaRegleDePublication() throws Exception {
        Produit pret = complet("Filtre prêt");
        Produit sansImage = brouillon("Filtre sans image", p -> { });
        Produit sansTexte = brouillon("Filtre sans texte", p -> p.ajouterMedia(TypeMedia.IMAGE, "https://exemple.sn/x.jpg", " "));
        Produit sansVariante = brouillon("Filtre variante masquée", p -> {
            p.getVariantes().getFirst().setActif(false);
            p.ajouterMedia(TypeMedia.IMAGE, "https://exemple.sn/y.jpg", "Photo");
        });
        Produit sansClasse = brouillon("Filtre sans classe", p -> {
            p.setClasseLivraison(null);
            p.ajouterMedia(TypeMedia.IMAGE, "https://exemple.sn/z.jpg", "Photo");
        });
        Produit enLigne = complet("Filtre en ligne");
        jdbc.sql("update produit set actif = true where id = :id").param("id", enLigne.getId()).update();

        JsonNode page = corps(mockMvc.perform(get("/api/admin/produits").with(JwtEquipe.pour(jdbc, "ADMIN"))
                .param("statut", "PUBLIABLE").param("categorieId", String.valueOf(categorie.getId())).param("taille", "100"))
                .andExpect(status().isOk()));
        assertThat(ids(page.get("elements"))).containsExactly(pret.getId());

        for (Produit p : List.of(pret, sansImage, sansTexte, sansVariante, sansClasse)) {
            List<String> manques = enTransaction(em -> ProduitAdminService.manques(em.find(Produit.class, p.getId())));
            assertThat(manques.isEmpty()).as(p.getNom()).isEqualTo(p == pret);
        }
    }
}
