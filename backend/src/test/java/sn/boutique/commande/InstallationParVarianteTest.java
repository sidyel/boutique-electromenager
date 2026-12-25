package sn.boutique.commande;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import sn.boutique.support.FabriqueCatalogue;
import sn.boutique.catalogue.modele.Categorie;
import sn.boutique.catalogue.modele.Marque;
import sn.boutique.catalogue.modele.Produit;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.installation.modele.Prestation;
import tools.jackson.databind.JsonNode;

/**
 * Installation par variante : un climatiseur de 2,5 CV s'installe au prix de la prestation de sa puissance, pas de celle
 * du produit. Fiche, panier et commande reprennent la prestation de la variante choisie.
 */
class InstallationParVarianteTest extends CommandeTestBase {

    private static final AtomicLong COMPTEUR = new AtomicLong(System.nanoTime() % 1_000_000 + 7_000_000);

    private static String telephone() {
        return "77%07d".formatted(COMPTEUR.incrementAndGet() % 10_000_000);
    }

    // ------------------------------------------------------------------ données

    Prestation prestation(long prix) {
        return enTransaction(e -> {
            Prestation p = new Prestation("V-" + Long.toString(COMPTEUR.incrementAndGet(), 36).toUpperCase(),
                    "Installation split " + prix, prix);
            p.setInclus("3 m de liaison, support mural, mise en service");
            p.setGarantieMois(12);
            e.persist(p);
            return p;
        });
    }

    /** Produit à plusieurs puissances (une variante par libellé), au même prix pour simplifier les totaux. */
    List<VarianteProduit> climatiseur(long prix, String... libelles) {
        return enTransaction(e -> {
            Produit produit = new Produit("Split " + FabriqueCatalogue.unique("p"), FabriqueCatalogue.unique("split"),
                    e.getReference(Marque.class, marque.getId()), e.getReference(Categorie.class, categorie.getId()));
            List<VarianteProduit> variantes = java.util.Arrays.stream(libelles)
                    .map(l -> produit.ajouterVariante(FabriqueCatalogue.unique("CLIM").toUpperCase(), l, prix, 10))
                    .toList();
            e.persist(produit);
            e.flush();
            return variantes;
        });
    }

    void prestationDuProduit(VarianteProduit variante, Prestation prestation, boolean obligatoire) {
        jdbc.sql("update produit set prestation_id = :p, installation_obligatoire = :o where id = :id")
                .param("p", prestation.getId()).param("o", obligatoire).param("id", variante.getProduit().getId()).update();
    }

    void prestationDeLaVariante(VarianteProduit variante, Prestation prestation) {
        jdbc.sql("update variante_produit set prestation_id = :p, sans_installation = false where id = :id")
                .param("p", prestation == null ? null : prestation.getId(), java.sql.Types.BIGINT)
                .param("id", variante.getId()).update();
    }

    void installationDisponible() {
        jdbc.sql("update zone_livraison set installation_disponible = true, supplement_deplacement = 0 where id = :z")
                .param("z", zoneId).update();
        jdbc.sql("update parametres_site set paiement_livraison_montant_max = 50000000 where id = 1").update();
    }

    ResultActions ajouter(String jeton, VarianteProduit variante, boolean installation) throws Exception {
        return envoyer(post("/api/panier/lignes?zone=" + zoneId), jeton, null,
                "{\"varianteId\":%d,\"quantite\":1,\"avecInstallation\":%s}".formatted(variante.getId(), installation));
    }

    String jeton(ResultActions r) {
        return r.andReturn().getResponse().getCookie(COOKIE).getValue();
    }

    JsonNode panier(String jeton) throws Exception {
        return corps(mockMvc.perform(get("/api/panier?zone=" + zoneId)
                .cookie(new jakarta.servlet.http.Cookie(COOKIE, jeton))));
    }

    JsonNode fiche(VarianteProduit variante) throws Exception {
        return corps(mockMvc.perform(get("/api/produits/" + variante.getProduit().getSlug())));
    }

    static JsonNode varianteDeLaFiche(JsonNode fiche, VarianteProduit variante) {
        for (JsonNode v : fiche.path("variantes")) {
            if (v.path("sku").asString().equals(variante.getSku())) {
                return v;
            }
        }
        throw new AssertionError("Variante absente de la fiche : " + variante.getSku());
    }

    // ------------------------------------------------------------------ le défaut

    @Test
    void unSplitDe25CvSInstalleAuPrixDeSaPuissanceSurLaFicheLePanierEtLaCommande() throws Exception {
        installationDisponible();
        Prestation jusqua15 = prestation(45_000);
        Prestation de2a25 = prestation(60_000);
        List<VarianteProduit> variantes = climatiseur(500_000, "1,5 CV", "2,5 CV");
        VarianteProduit petite = variantes.get(0);
        VarianteProduit grande = variantes.get(1);
        prestationDuProduit(petite, jusqua15, false);
        prestationDeLaVariante(grande, de2a25);

        JsonNode fiche = fiche(grande);
        assertThat(varianteDeLaFiche(fiche, petite).path("installation").path("prix").asLong())
                .as("sans réglage propre : celle du produit").isEqualTo(45_000);
        assertThat(varianteDeLaFiche(fiche, grande).path("installation").path("prix").asLong())
                .as("2,5 CV : sa propre prestation").isEqualTo(60_000);

        String jeton = jeton(ajouter(null, grande, true));
        JsonNode p = panier(jeton);
        assertThat(p.path("installation").asLong()).isEqualTo(60_000);
        assertThat(p.path("lignes").get(0).path("installation").path("prestationId").asLong()).isEqualTo(de2a25.getId());

        String numero = corps(commander(jeton, null, cle(), requete(telephone(), "A_LA_LIVRAISON", p.path("total").asLong()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isCreated()))
                .path("numero").asString();
        assertThat(jdbc.sql("""
                        select l.prix_unitaire from ligne_commande l join commande c on c.id = l.commande_id
                         where c.numero = :n and l.type = 'PRESTATION'""").param("n", numero).query(Long.class).single())
                .isEqualTo(60_000);
        assertThat(jdbc.sql("""
                        select l.prestation_id from ligne_commande l join commande c on c.id = l.commande_id
                         where c.numero = :n and l.type = 'PRESTATION'""").param("n", numero).query(Long.class).single())
                .isEqualTo(de2a25.getId());
    }
}
