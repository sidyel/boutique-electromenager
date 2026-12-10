package sn.boutique.commande;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.web.servlet.ResultActions;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.commande.depot.CommandeDepot;
import sn.boutique.commande.facture.FactureDepot;
import sn.boutique.commande.facture.FactureDepot.FactureArchivee;
import sn.boutique.commande.facture.FactureDepot.LigneArchivee;
import sn.boutique.commande.facture.FactureDepot.TypeLigne;
import sn.boutique.commande.modele.Commande;
import sn.boutique.commande.modele.LigneCommande;
import sn.boutique.commande.modele.TypeLigneCommande;
import sn.boutique.compte.modele.Role;
import sn.boutique.marketing.modele.TypeCodePromo;

/**
 * Lignes de commande de plusieurs natures (V45) : contraintes en base, ligne liée de la même commande, filtrage des
 * produits (stock, retours, statistiques, flux), facture et avoir d'une prestation, remise réservée aux produits,
 * TVA figée à la commande.
 */
class LignesPolymorphesTest extends CommandeTestBase {

    private static final AtomicLong COMPTEUR = new AtomicLong(System.nanoTime() % 1_000_000 + 8_000_000);

    @Autowired
    CommandeDepot commandes;
    @Autowired
    FactureDepot factures;

    private static String telephone() {
        return "77%07d".formatted(COMPTEUR.incrementAndGet() % 10_000_000);
    }

    private String admin() {
        return acces(utilisateur(Role.ADMIN));
    }

    private ResultActions action(String numero, String action, String acces, String corps) throws Exception {
        return envoyer(post("/api/admin/commandes/{numero}/{action}", numero, action), null, acces, corps);
    }

    /** Commande à la livraison d'un produit (prix × quantité + 2 000 de livraison), sans code promo. */
    private String commande(VarianteProduit variante, int quantite) throws Exception {
        String jeton = panierAvec(variante, quantite);
        return corps(commander(jeton, null, cle(),
                requete(telephone(), "A_LA_LIVRAISON", variante.getPrix() * quantite + 2_000))
                .andExpect(status().isCreated())).path("numero").asString();
    }

    private long idCommande(String numero) {
        return jdbc.sql("select id from commande where numero = :n").param("n", numero).query(Long.class).single();
    }

    private long idLigneProduit(String numero) {
        return jdbc.sql("select id from ligne_commande where commande_id = :c and type = 'PRODUIT' order by id limit 1")
                .param("c", idCommande(numero)).query(Long.class).single();
    }

    /** Ajoute une ligne de service par le modèle, puis met les totaux à jour comme le fera E2a. */
    private long ajouterService(String numero, TypeLigneCommande type, Long ligneLieeId, String code, long prix, int quantite) {
        return transaction.execute(statut -> {
            Commande c = commandes.findByNumero(numero).orElseThrow();
            LigneCommande liee = ligneLieeId == null ? null : em.find(LigneCommande.class, ligneLieeId);
            LigneCommande ligne = c.ajouterLigneService(type, liee, code, "Installation " + code, prix, quantite);
            ligne.figerTauxTva(1800);
            c.recalculerTotaux();
            em.flush();
            return ligne.getId();
        });
    }

    private long total(String numero) {
        return jdbc.sql("select total from commande where numero = :n").param("n", numero).query(Long.class).single();
    }

    private void insererLigne(long commandeId, String type, Long varianteId, Long ligneLieeId) {
        jdbc.sql("""
                insert into ligne_commande (commande_id, type, variante_id, ligne_liee_id, nom_produit, sku,
                                            libelle_variante, prix_unitaire, quantite, total_ligne)
                values (:c, :t, :v, :l, 'Ligne de test', 'TEST', '', 1000, 1, 1000)
                """).param("c", commandeId).param("t", type).param("v", varianteId).param("l", ligneLieeId).update();
    }

    // ------------------------------------------------------------------ contraintes en base

    @Test
    void laBaseExigeUneVarianteSeulementPourUneLigneDeProduit() throws Exception {
        VarianteProduit variante = variante(10_000, 5);
        long commandeId = idCommande(commande(variante, 1));

        assertThatThrownBy(() -> insererLigne(commandeId, "PRODUIT", null, null))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insererLigne(commandeId, "PRESTATION", variante.getId(), null))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insererLigne(commandeId, "INCONNU", null, null))
                .isInstanceOf(DataIntegrityViolationException.class);
        insererLigne(commandeId, "PRESTATION", null, null);
        insererLigne(commandeId, "FRAIS", null, null);
        insererLigne(commandeId, "LIBRE", null, null);
    }

    @Test
    void uneLigneInsereeSansTypeComme_lAncienneVersionLeFaisaitResteUnProduit() throws Exception {
        VarianteProduit variante = variante(10_000, 5);
        long commandeId = idCommande(commande(variante, 1));
        jdbc.sql("""
                insert into ligne_commande (commande_id, variante_id, nom_produit, sku, libelle_variante,
                                            prix_unitaire, quantite, total_ligne)
                values (:c, :v, 'Ancienne écriture', 'ANC', 'Standard', 1000, 1, 1000)
                """).param("c", commandeId).param("v", variante.getId()).update();
        assertThat(jdbc.sql("select type from ligne_commande where commande_id = :c and sku = 'ANC'")
                .param("c", commandeId).query(String.class).single()).isEqualTo("PRODUIT");
    }

    @Test
    void laLigneLieeAppartientALaMemeCommandeEtEstUnProduit() throws Exception {
        VarianteProduit variante = variante(10_000, 10);
        String numeroA = commande(variante, 1);
        String numeroB = commande(variante, 1);
        long produitA = idLigneProduit(numeroA);
        long produitB = idLigneProduit(numeroB);

        // En base : clé étrangère composite (commande_id, ligne_liee_id)
        assertThatThrownBy(() -> insererLigne(idCommande(numeroA), "PRESTATION", null, produitB))
                .isInstanceOf(DataIntegrityViolationException.class);
        insererLigne(idCommande(numeroA), "PRESTATION", null, produitA);
        // Un produit n'est lié à rien ; une ligne ne se désigne pas elle-même
        assertThatThrownBy(() -> insererLigne(idCommande(numeroA), "PRODUIT", variante.getId(), produitA))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Dans le modèle : même commande, et de type PRODUIT
        assertThatThrownBy(() -> ajouterService(numeroA, TypeLigneCommande.PRESTATION, produitB, "INST", 5_000, 1))
                .isInstanceOf(IllegalArgumentException.class);
        long prestation = ajouterService(numeroA, TypeLigneCommande.PRESTATION, produitA, "INST", 5_000, 1);
        assertThatThrownBy(() -> ajouterService(numeroA, TypeLigneCommande.SUPPLEMENT, prestation, "TUYAU", 3_000, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(jdbc.sql("select ligne_liee_id from ligne_commande where id = :i").param("i", prestation)
                .query(Long.class).single()).isEqualTo(produitA);
    }

    // ------------------------------------------------------------------ stock, retours, statistiques, flux

    @Test
    void seulesLesLignesDeProduitTouchentAuStockEtAnnulerNeRendQueLeProduit() throws Exception {
        VarianteProduit variante = variante(10_000, 10);
        String numero = commande(variante, 2);
        assertThat(stock(variante)).isEqualTo(8);
        long produit = idLigneProduit(numero);
        ajouterService(numero, TypeLigneCommande.PRESTATION, produit, "INST", 5_000, 2);
        ajouterService(numero, TypeLigneCommande.FRAIS, null, "DEPL", 3_000, 1);

        action(numero, "annuler", admin(), "{\"motif\":\"AUTRE\",\"precision\":\"Test\"}").andExpect(status().isOk());

        assertThat(stock(variante)).as("seul le produit est remis en stock, une seule fois").isEqualTo(10);
        assertThat(jdbc.sql("select count(*) from mouvement_stock m join commande c on c.id = m.commande_id "
                + "where c.numero = :n").param("n", numero).query(Long.class).single())
                .as("un mouvement de stock par ligne de produit").isEqualTo(2);
    }

    @Test
    void lesPrestationsNeCompteNiDansLesVentesParProduitNiDansLesMeilleuresVentes() throws Exception {
        VarianteProduit variante = variante(10_000, 10);
        String numero = commande(variante, 1);
        ajouterService(numero, TypeLigneCommande.PRESTATION, idLigneProduit(numero), "INST-LIGNE-TEST", 5_000, 1);
        action(numero, "confirmer", admin(), null).andExpect(status().isOk());
        action(numero, "livrer", admin(), "{\"montantRecu\":%d,\"moyen\":\"ESPECES\"}".formatted(total(numero)))
                .andExpect(status().isOk());

        assertThat(jdbc.sql("select nombre_ventes from produit where id = :p")
                .param("p", variante.getProduit().getId()).query(Long.class).single())
                .as("les ventes du produit comptent ses unités, pas la prestation").isEqualTo(1);
        assertThat(jdbc.sql("select count(*) from ligne_commande l join commande c on c.id = l.commande_id "
                + "where c.numero = :n and l.type = 'PRESTATION'").param("n", numero).query(Long.class).single())
                .isEqualTo(1);
        // Le chiffre d'affaires de la commande, lui, compte tout
        assertThat(total(numero)).isEqualTo(10_000 + 2_000 + 5_000);
    }

    // ------------------------------------------------------------------ factures, avoirs, remises, TVA

    @Test
    void uneFactureMixteCompteToutEtUnAvoirRembourseLaPrestationSansToucherAuStock() throws Exception {
        jdbc.sql("update parametres_site set facture_regime_tva = 'ASSUJETTI', facture_taux_tva_bp = 1800 where id = 1").update();
        VarianteProduit variante = variante(10_000, 10);
        String numero = commande(variante, 2);
        ajouterService(numero, TypeLigneCommande.PRESTATION, idLigneProduit(numero), "INST", 5_000, 2);
        long attendu = total(numero);
        assertThat(attendu).isEqualTo(20_000 + 2_000 + 10_000);
        action(numero, "confirmer", admin(), null).andExpect(status().isOk());
        action(numero, "livrer", admin(), "{\"montantRecu\":%d,\"moyen\":\"ESPECES\"}".formatted(attendu))
                .andExpect(status().isOk());

        FactureArchivee facture = factures.trouverParCommande(idCommande(numero)).orElseThrow();
        List<LigneArchivee> lignes = factures.lignes(facture.id());
        assertThat(facture.totalTtc()).isEqualTo(attendu);
        assertThat(lignes.stream().map(LigneArchivee::type)).containsExactly(TypeLigne.ARTICLE, TypeLigne.PRESTATION,
                TypeLigne.LIVRAISON);
        assertThat(lignes.stream().mapToLong(LigneArchivee::totalTtc).sum()).isEqualTo(attendu);
        assertThat(lignes.stream().mapToLong(LigneArchivee::montantTva).sum()).isEqualTo(facture.totalTva());

        int stockAvant = stock(variante);
        // Avoir ordinaire sur la seule prestation (rang 2), avec demande de remise en stock : rien à remettre
        action(numero, "retour-client", admin(), "{\"motif\":\"Installation non réalisée\",\"lignes\":[{\"rang\":2,\"quantite\":2}]}")
                .andExpect(status().isCreated());
        assertThat(stock(variante)).as("une prestation ne revient jamais en stock").isEqualTo(stockAvant);
        assertThat(jdbc.sql("select a.total_ttc from avoir a join facture f on f.id = a.facture_id "
                + "where f.commande_id = :c").param("c", idCommande(numero)).query(Long.class).single())
                .isEqualTo(10_000);
    }

    @Test
    void unCodePromoDeDixPourCentNeRemisePasLaPrestation() throws Exception {
        jdbc.sql("update parametres_site set facture_regime_tva = 'ASSUJETTI', facture_taux_tva_bp = 1800 where id = 1").update();
        VarianteProduit variante = variante(20_000, 10);
        String code = code(TypeCodePromo.POURCENTAGE, 10, c -> { });
        String jeton = panierAvec(variante, 1);
        envoyer(put("/api/panier/code-promo"), jeton, null, "{\"code\":\"%s\"}".formatted(code));
        long totalPanier = totalDuPanier(jeton) + 2_000;
        String numero = corps(commander(jeton, null, cle(), requete(telephone(), "A_LA_LIVRAISON", totalPanier))
                .andExpect(status().isCreated())).path("numero").asString();
        assertThat(totalPanier).isEqualTo(20_000 - 2_000 + 2_000);
        ajouterService(numero, TypeLigneCommande.PRESTATION, idLigneProduit(numero), "INST", 5_000, 1);
        long attendu = total(numero);
        assertThat(attendu).isEqualTo(18_000 + 2_000 + 5_000);
        action(numero, "confirmer", admin(), null).andExpect(status().isOk());
        action(numero, "livrer", admin(), "{\"montantRecu\":%d,\"moyen\":\"ESPECES\"}".formatted(attendu))
                .andExpect(status().isOk());

        List<LigneArchivee> lignes = factures.lignes(factures.trouverParCommande(idCommande(numero)).orElseThrow().id());
        LigneArchivee prestation = lignes.stream().filter(l -> l.type() == TypeLigne.PRESTATION).findFirst().orElseThrow();
        LigneArchivee article = lignes.stream().filter(l -> l.type() == TypeLigne.ARTICLE).findFirst().orElseThrow();
        assertThat(prestation.remiseTtc()).as("la prestation n'est jamais remisée").isZero();
        assertThat(prestation.totalTtc()).isEqualTo(5_000);
        assertThat(article.remiseTtc()).isEqualTo(2_000);
    }

    @Test
    void laTvaEstFigeeSurLesLignesALaCommandeEtNeBougePasSiLeReglageChange() throws Exception {
        jdbc.sql("update parametres_site set facture_regime_tva = 'ASSUJETTI', facture_taux_tva_bp = 1800 where id = 1").update();
        VarianteProduit variante = variante(10_000, 10);
        String numero = commande(variante, 1);
        ajouterService(numero, TypeLigneCommande.PRESTATION, idLigneProduit(numero), "INST", 5_000, 1);
        assertThat(jdbc.sql("select count(*) from ligne_commande where commande_id = :c and taux_tva_bp = 1800")
                .param("c", idCommande(numero)).query(Long.class).single()).isEqualTo(2);

        // Le réglage change avant la livraison : la facture garde 18 %, celui de la commande
        jdbc.sql("update parametres_site set facture_taux_tva_bp = 1000 where id = 1").update();
        long attendu = total(numero);
        action(numero, "confirmer", admin(), null).andExpect(status().isOk());
        action(numero, "livrer", admin(), "{\"montantRecu\":%d,\"moyen\":\"ESPECES\"}".formatted(attendu))
                .andExpect(status().isOk());
        FactureArchivee facture = factures.trouverParCommande(idCommande(numero)).orElseThrow();
        assertThat(facture.totalTva()).isEqualTo(Math.round(attendu * 18.0 / 118.0));
    }

    @Test
    void uneCommandeCreeeParLeSiteFigeLeTauxDeTvaSurSesLignes() throws Exception {
        jdbc.sql("update parametres_site set facture_regime_tva = 'ASSUJETTI', facture_taux_tva_bp = 1800 where id = 1").update();
        String numero = commande(variante(10_000, 5), 1);
        assertThat(jdbc.sql("select taux_tva_bp from ligne_commande where commande_id = :c")
                .param("c", idCommande(numero)).query(Integer.class).single()).isEqualTo(1800);
    }
}
