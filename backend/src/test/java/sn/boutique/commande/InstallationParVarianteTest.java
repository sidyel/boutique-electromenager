package sn.boutique.commande;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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

    @org.springframework.beans.factory.annotation.Autowired
    org.springframework.cache.CacheManager caches;

    /** Les données sont écrites directement en base, sans événement : la fiche est relue sans cache. */
    JsonNode fiche(VarianteProduit variante) throws Exception {
        sn.boutique.noyau.cache.CachesPublics.TOUS.forEach(nom -> caches.getCache(nom).invalidate());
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
    // ------------------------------------------------------------------ trois états, sans repli

    void sansInstallation(VarianteProduit variante) {
        jdbc.sql("update variante_produit set prestation_id = null, sans_installation = true where id = :id")
                .param("id", variante.getId()).update();
    }

    void desactiver(Prestation prestation) {
        jdbc.sql("update prestation set actif = false where id = :id").param("id", prestation.getId()).update();
    }

    void changerPrix(Prestation prestation, long prix) {
        jdbc.sql("update prestation set prix = :p, version = version + 1 where id = :id")
                .param("p", prix).param("id", prestation.getId()).update();
    }

    String numero(String jeton, long total) throws Exception {
        return corps(commander(jeton, null, cle(), requete(telephone(), "A_LA_LIVRAISON", total))
                .andExpect(status().isCreated())).path("numero").asString();
    }

    long prixInstallationCommande(String numero) {
        return jdbc.sql("""
                select l.prix_unitaire from ligne_commande l join commande c on c.id = l.commande_id
                 where c.numero = :n and l.type = 'PRESTATION'""").param("n", numero).query(Long.class).single();
    }

    @Test
    void uneVarianteSansInstallationNeProposeRienEtSaPrestationDesactiveeNeRetombeJamaisSurCelleDuProduit() throws Exception {
        installationDisponible();
        Prestation duProduit = prestation(45_000);
        Prestation propre = prestation(60_000);
        List<VarianteProduit> v = climatiseur(400_000, "1 CV", "2,5 CV", "3 CV");
        prestationDuProduit(v.get(0), duProduit, false);
        prestationDeLaVariante(v.get(1), propre);
        sansInstallation(v.get(2));

        JsonNode fiche = fiche(v.get(0));
        assertThat(varianteDeLaFiche(fiche, v.get(2)).path("installation").isNull()).as("3 CV : sans installation").isTrue();
        envoyer(post("/api/panier/lignes?zone=" + zoneId), null, null,
                "{\"varianteId\":%d,\"quantite\":1,\"avecInstallation\":true}".formatted(v.get(2).getId()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INSTALLATION_INDISPONIBLE_PRODUIT"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("3 CV")));
        // Sans l'installation, la variante se vend normalement
        ajouter(null, v.get(2), false).andExpect(status().isOk());

        // Prestation propre désactivée : plus d'installation pour cette puissance, jamais celle du produit (45 000)
        desactiver(propre);
        fiche = fiche(v.get(0));
        assertThat(varianteDeLaFiche(fiche, v.get(1)).path("installation").isNull()).isTrue();
        assertThat(varianteDeLaFiche(fiche, v.get(0)).path("installation").path("prix").asLong()).isEqualTo(45_000);
        ajouter(null, v.get(1), true).andExpect(status().isUnprocessableContent());
    }

    // ------------------------------------------------------------------ panier : prix vu, prévenu, accepté

    @Test
    void unPrixDInstallationQuiChangeApresLAjoutPrevientLeClientQuiDoitAccepterAvantDeCommander() throws Exception {
        installationDisponible();
        Prestation duProduit = prestation(45_000);
        Prestation propre = prestation(60_000);
        List<VarianteProduit> v = climatiseur(500_000, "1,5 CV", "2,5 CV");
        prestationDuProduit(v.get(0), duProduit, false);
        prestationDeLaVariante(v.get(1), propre);
        String jeton = jeton(ajouter(null, v.get(1), true));

        changerPrix(propre, 65_000);
        JsonNode p = panier(jeton);
        JsonNode installation = p.path("lignes").get(0).path("installation");
        assertThat(installation.path("prixModifie").asBoolean()).isTrue();
        assertThat(installation.path("prixUnitairePrecedent").asLong()).isEqualTo(60_000);
        assertThat(installation.path("prixUnitaire").asLong()).isEqualTo(65_000);
        assertThat(p.path("prixModifies").asBoolean()).isTrue();
        assertThat(p.path("commandable").asBoolean()).isFalse();
        commander(jeton, null, cle(), requete(telephone(), "A_LA_LIVRAISON", p.path("total").asLong()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PRIX_MODIFIES"));

        envoyer(post("/api/panier/accepter-prix?zone=" + zoneId), jeton, null, null).andExpect(status().isOk());
        p = panier(jeton);
        assertThat(p.path("lignes").get(0).path("installation").path("prixModifie").asBoolean()).isFalse();
        assertThat(p.path("commandable").asBoolean()).isTrue();
        String numero = numero(jeton, p.path("total").asLong());
        assertThat(prixInstallationCommande(numero)).isEqualTo(65_000);

        // Une commande passée ne change jamais : le tarif peut bouger ensuite
        changerPrix(propre, 70_000);
        assertThat(prixInstallationCommande(numero)).isEqualTo(65_000);
    }

    @Test
    void uneInstallationQuiNEstPlusProposeeAuPanierPrevientLeClientEtSonAccordLaRetire() throws Exception {
        installationDisponible();
        Prestation duProduit = prestation(45_000);
        List<VarianteProduit> v = climatiseur(300_000, "1,5 CV", "3 CV");
        prestationDuProduit(v.get(0), duProduit, false);
        String jeton = jeton(ajouter(null, v.get(1), true));
        assertThat(panier(jeton).path("installation").asLong()).isEqualTo(45_000);

        sansInstallation(v.get(1));
        JsonNode p = panier(jeton);
        assertThat(p.path("lignes").get(0).path("installationRetiree").asBoolean()).isTrue();
        assertThat(p.path("installation").asLong()).isZero();
        assertThat(p.path("commandable").asBoolean()).isFalse();

        envoyer(post("/api/panier/accepter-prix?zone=" + zoneId), jeton, null, null).andExpect(status().isOk());
        p = panier(jeton);
        assertThat(p.path("lignes").get(0).path("installationRetiree").asBoolean()).isFalse();
        assertThat(p.path("commandable").asBoolean()).isTrue();
        String numero = numero(jeton, p.path("total").asLong());
        assertThat(compter("""
                select count(*) from ligne_commande l join commande c on c.id = l.commande_id
                 where c.numero = ? and l.type = 'PRESTATION'""", numero)).isZero();
    }

    @Test
    void uneLigneSansPrixVuParUneVersionAnterieureSeCompareAuPrixDeLaPrestationDuProduit() throws Exception {
        installationDisponible();
        Prestation duProduit = prestation(45_000);
        Prestation propre = prestation(60_000);
        List<VarianteProduit> v = climatiseur(500_000, "1,5 CV", "2,5 CV");
        prestationDuProduit(v.get(0), duProduit, false);
        String jeton = jeton(ajouter(null, v.get(1), true));
        String jeton2 = jeton(ajouter(null, v.get(0), true));
        // Lignes écrites par la version précédente pendant le déploiement : pas de prix vu
        jdbc.sql("update ligne_panier set prix_installation_vu = null where variante_id in (:a, :b)")
                .param("a", v.get(0).getId()).param("b", v.get(1).getId()).update();

        // Même prestation qu'avant : rien à signaler
        assertThat(panier(jeton2).path("commandable").asBoolean()).isTrue();

        // Le 2,5 CV a désormais sa propre prestation : 45 000 vus, 60 000 aujourd'hui, le client est prévenu
        prestationDeLaVariante(v.get(1), propre);
        JsonNode installation = panier(jeton).path("lignes").get(0).path("installation");
        assertThat(installation.path("prixModifie").asBoolean()).isTrue();
        assertThat(installation.path("prixUnitairePrecedent").asLong()).isEqualTo(45_000);
        envoyer(post("/api/panier/accepter-prix?zone=" + zoneId), jeton, null, null).andExpect(status().isOk());
        assertThat(panier(jeton).path("commandable").asBoolean()).isTrue();
    }

    @Test
    void laMigrationRemplitLePrixVuDesLignesDejaAuPanierAvecLaPrestationDuProduit() throws Exception {
        installationDisponible();
        Prestation duProduit = prestation(45_000);
        List<VarianteProduit> v = climatiseur(300_000, "1,5 CV", "2 CV");
        prestationDuProduit(v.get(0), duProduit, false);
        jeton(ajouter(null, v.get(0), true));
        jeton(ajouter(null, v.get(1), false));
        jdbc.sql("update ligne_panier set prix_installation_vu = null where variante_id in (:a, :b)")
                .param("a", v.get(0).getId()).param("b", v.get(1).getId()).update();

        // L'instruction de remplissage de V63, rejouée telle qu'elle est écrite
        String migration = Files.readString(Path.of("src/main/resources/db/migration/V63__installation_par_variante.sql"),
                StandardCharsets.UTF_8);
        String remplissage = migration.substring(migration.indexOf("UPDATE ligne_panier"));
        jdbc.sql(remplissage.substring(0, remplissage.indexOf(';'))).update();

        assertThat(jdbc.sql("select prix_installation_vu from ligne_panier where variante_id = :v")
                .param("v", v.get(0).getId()).query(Long.class).single()).isEqualTo(45_000);
        assertThat(jdbc.sql("select prix_installation_vu from ligne_panier where variante_id = :v")
                .param("v", v.get(1).getId()).query(Long.class).optional()).as("sans installation : reste vide").isEmpty();
    }

    // ------------------------------------------------------------------ installation obligatoire et packs

    @Test
    void unProduitAInstallationObligatoireNeSeVendJamaisSansInstallationActivePourLaVariante() throws Exception {
        installationDisponible();
        Prestation duProduit = prestation(150_000);
        List<VarianteProduit> v = climatiseur(900_000, "3 CV", "5 CV");
        prestationDuProduit(v.get(0), duProduit, true);
        // Réglage incohérent écrit directement en base (l'administration le refuse) : le panier le refuse aussi
        sansInstallation(v.get(1));
        ajouter(null, v.get(1), false).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INSTALLATION_INDISPONIBLE_PRODUIT"));
        // L'autre puissance : installation cochée d'office
        String jeton = jeton(ajouter(null, v.get(0), false));
        assertThat(panier(jeton).path("installation").asLong()).isEqualTo(150_000);
    }

    @Test
    void unPackAInstallationObligatoireExigeLaPrestationDeLaPuissanceChoisie() throws Exception {
        String admin = acces(utilisateur(sn.boutique.compte.modele.Role.ADMIN));
        Prestation duProduit = prestation(45_000);
        Prestation propre = prestation(60_000);
        List<VarianteProduit> v = climatiseur(500_000, "1,5 CV", "2,5 CV");
        prestationDuProduit(v.get(0), duProduit, true);
        prestationDeLaVariante(v.get(1), propre);
        String unique = FabriqueCatalogue.unique("pack");
        String modele = """
                {"nom":"Pack %s","sku":"%s","prix":520000,"actif":false,"dureeCreneaux":1,
                 "elements":[{"varianteId":%d,"quantite":1},{"prestationId":%d,"quantite":1}]}
                """;
        // La prestation du produit ne suffit pas pour le 2,5 CV
        envoyer(post("/api/admin/packs"), null, admin, modele.formatted(unique, unique.toUpperCase(), v.get(1).getId(),
                duProduit.getId())).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INSTALLATION_OBLIGATOIRE"));
        envoyer(post("/api/admin/packs"), null, admin, modele.formatted(unique, unique.toUpperCase(), v.get(1).getId(),
                propre.getId())).andExpect(status().isCreated());
    }
    // ------------------------------------------------------------------ prestations utilisées par une variante

    @Test
    void unePrestationPorteUnePlageDePuissanceEtNeSeDesactiveNiNeSeSupprimeSiUneVarianteEnDepend() throws Exception {
        String admin = acces(utilisateur(sn.boutique.compte.modele.Role.ADMIN));
        Prestation duProduit = prestation(150_000);
        Prestation propre = prestation(200_000);
        List<VarianteProduit> v = climatiseur(900_000, "3 CV", "5 CV");
        prestationDuProduit(v.get(0), duProduit, true);
        prestationDeLaVariante(v.get(1), propre);
        String modele = """
                {"code":"%s","nom":"Installation armoire","prix":200000,"dureeCreneaux":1,"garantieMois":12,"actif":%s,
                 "version":%d,"puissanceCvMin":%s,"puissanceCvMax":%s}""";

        JsonNode modifiee = corps(envoyer(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                "/api/admin/prestations/" + propre.getId()), null, admin, modele.formatted(propre.getCode(), true, 0, "3", "5"))
                .andExpect(status().isOk()));
        assertThat(modifiee.path("puissanceCvMin").decimalValue()).isEqualByComparingTo("3");
        assertThat(modifiee.path("puissanceCvMax").decimalValue()).isEqualByComparingTo("5");
        assertThat(modifiee.path("produits").asLong()).as("la variante qui la propose est comptée").isEqualTo(1);
        long version = modifiee.path("version").asLong();
        envoyer(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                "/api/admin/prestations/" + propre.getId()), null, admin, modele.formatted(propre.getCode(), true, version, "5", "3"))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("PUISSANCE_INVALIDE"));

        // Le 5 CV d'un produit à installation obligatoire en dépend : ni désactivation, ni suppression
        envoyer(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                "/api/admin/prestations/" + propre.getId()), null, admin, modele.formatted(propre.getCode(), false, version, "3", "5"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PRESTATION_OBLIGATOIRE"));
        envoyer(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(
                "/api/admin/prestations/" + propre.getId()), null, admin, null)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PRESTATION_UTILISEE"));
    }
}
