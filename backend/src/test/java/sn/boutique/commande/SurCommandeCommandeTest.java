package sn.boutique.commande;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.commande.service.ExpirationCommandes;
import tools.jackson.databind.JsonNode;

/** Vente sur commande (C2) : fiche, panier, création de la commande sans paiement, limites. */
class SurCommandeCommandeTest extends CommandeTestBase {

    private static final AtomicLong COMPTEUR = new AtomicLong(System.nanoTime() % 1_000_000 + 4_000_000);

    @Autowired
    ExpirationCommandes expiration;

    private static String telephone() {
        return "77%07d".formatted(COMPTEUR.incrementAndGet() % 10_000_000);
    }

    /** Les paramètres du site sont restaurés après chaque test (RestaurationParametresSite). */
    private void activer(boolean interrupteur, String numeroWave) {
        jdbc.sql("""
                update parametres_site set vente_sur_commande_active = :a, numero_marchand_wave = :w,
                       numero_marchand_orange_money = null, sur_commande_acompte_pourcent = 50, sur_commande_quantite_max = 2
                 where id = 1
                """).param("a", interrupteur).param("w", numeroWave).update();
    }

    /** Variante publiée (produit actif, classe de livraison), cochée sur commande avec un délai. */
    private VarianteProduit surCommande(long prix, int stock, int delai) {
        VarianteProduit v = variante(prix, stock);
        jdbc.sql("update variante_produit set sur_commande = true, delai_sur_commande_jours = :d where id = :id")
                .param("d", delai).param("id", v.getId()).update();
        jdbc.sql("update produit set actif = true where id = :p").param("p", v.getProduit().getId()).update();
        return v;
    }

    private JsonNode fiche(VarianteProduit v) throws Exception {
        String slug = jdbc.sql("select slug from produit where id = :p").param("p", v.getProduit().getId()).query(String.class).single();
        return corps(mockMvc.perform(get("/api/produits/{s}", slug)).andExpect(status().isOk()));
    }

    private String requeteSurCommande(String tel, long total, boolean complet) {
        return requete(tel, "ACOMPTE_SOLDE", total).replace("\"totalAttendu\"", "\"paiementComplet\":" + complet + ",\"totalAttendu\"");
    }

    @Test
    void interrupteurCoupeRienNeChangeMemeVarianteCochee() throws Exception {
        activer(false, "771234567");
        VarianteProduit v = surCommande(300_000, 0, 21);
        JsonNode variante = fiche(v).get("variantes").get(0);
        assertThat(variante.get("disponibilite").asString()).isEqualTo("RUPTURE");
        assertThat(variante.get("delaiSurCommandeJours").isNull()).isTrue();
        assertThat(variante.get("surCommandeSurDevis").asBoolean()).isFalse();
        String jeton = panierAvec(variante(1_000, 5), 1);
        ajouterAuPanier(jeton, v, 1).andExpect(status().is4xxClientError());
    }

    @Test
    void sansMoyenDEncaisserLeProduitProposeUnDevis() throws Exception {
        activer(true, null);
        fournisseur.configurer(false);
        VarianteProduit v = surCommande(300_000, 0, 21);
        JsonNode variante = fiche(v).get("variantes").get(0);
        assertThat(variante.get("disponibilite").asString()).isEqualTo("RUPTURE");
        assertThat(variante.get("surCommandeSurDevis").asBoolean()).isTrue();
        String jeton = panierAvec(variante(1_000, 5), 1);
        ajouterAuPanier(jeton, v, 1).andExpect(status().is4xxClientError());
    }

    @Test
    void lePanierPasseLaLigneSurCommandeAuDelaDuStockEtPlafonneA2() throws Exception {
        activer(true, "771234567");
        VarianteProduit v = surCommande(300_000, 1, 21);
        assertThat(fiche(v).get("variantes").get(0).get("delaiSurCommandeJours").asInt()).isEqualTo(21);

        String jeton = panierAvec(v, 1);
        JsonNode ligne = corps(lirePanier(jeton)).get("lignes").get(0);
        assertThat(ligne.get("surCommande").asBoolean()).as("en stock : vente normale").isFalse();

        // 3 demandés : plafonné à 2 (quantité sur commande), toute la ligne passe sur commande
        JsonNode panier = corps(ajouterAuPanier(jeton, v, 2).andExpect(status().isOk()));
        ligne = panier.get("lignes").get(0);
        assertThat(ligne.get("quantite").asInt()).isEqualTo(2);
        assertThat(ligne.get("surCommande").asBoolean()).isTrue();
        assertThat(ligne.get("delaiSurCommandeJours").asInt()).isEqualTo(21);
        assertThat(panier.get("surCommande").asBoolean()).isTrue();
        assertThat(panier.get("delaiSurCommandeJours").asInt()).isEqualTo(21);
        assertThat(panier.get("commandable").asBoolean()).isTrue();
    }

    @Test
    void laCommandeSePasseSansPaiementEtAttendLaVerification() throws Exception {
        activer(true, "771234567");
        VarianteProduit enStock = variante(50_001, 5);
        VarianteProduit aCommander = surCommande(400_000, 0, 30);
        String jeton = panierAvec(enStock, 1);
        ajouterAuPanier(jeton, aCommander, 1).andExpect(status().isOk());
        long total = totalDuPanier(jeton) + 2_000;
        assertThat(total).isEqualTo(452_001);

        // Ni paiement à la livraison ni paiement en ligne immédiat
        commander(jeton, null, cle(), requete(telephone(), "A_LA_LIVRAISON", total))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("MODE_PAIEMENT_SUR_COMMANDE"));
        commander(jeton, null, cle(), requete(telephone(), "MOBILE_MONEY", total))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("MODE_PAIEMENT_SUR_COMMANDE"));

        fournisseur.configurer(true);
        JsonNode creee = corps(commander(jeton, null, cle(), requeteSurCommande(telephone(), total, false))
                .andExpect(status().isCreated()));
        String numero = creee.get("numero").asString();
        assertThat(creee.get("surCommande").asBoolean()).isTrue();
        assertThat(creee.get("urlPaiement").isNull()).as("aucun paiement avant la vérification").isTrue();
        assertThat(fournisseur.demandes()).as("aucune demande au prestataire").isEmpty();
        var ligneCommande = jdbc.sql("""
                        select statut, expire_le is null, sur_commande_etape, sur_commande_paiement_complet from commande
                         where numero = :n""").param("n", numero)
                .query((rs, i) -> List.of(rs.getString(1), rs.getBoolean(2), rs.getString(3), rs.getBoolean(4))).single();
        assertThat(ligneCommande).containsExactly("EN_ATTENTE_PAIEMENT", true, "A_VERIFIER", false);

        // L'article en stock est réservé, celui sur commande attend (stock jamais négatif)
        assertThat(stock(enStock)).isEqualTo(4);
        assertThat(stock(aCommander)).isZero();
        var lignes = jdbc.sql("""
                        select l.sur_commande, l.stock_a_reserver, l.delai_sur_commande_jours from ligne_commande l
                          join commande c on c.id = l.commande_id where c.numero = :n and l.type = 'PRODUIT' order by l.prix_unitaire""")
                .param("n", numero).query((rs, i) -> List.of(rs.getBoolean(1), rs.getBoolean(2), rs.getObject(3) == null ? 0 : rs.getInt(3)))
                .list();
        assertThat(lignes).containsExactly(List.of(false, false, 0), List.of(true, true, 30));

        // Acompte de 50 % arrondi au franc supérieur, solde exact, sans date tant que l'acompte n'est pas demandé
        var echeances = jdbc.sql("""
                        select e.nature, e.montant, e.date_echeance is null from echeance_commande e
                          join commande c on c.id = e.commande_id where c.numero = :n order by e.rang""")
                .param("n", numero).query((rs, i) -> List.of(rs.getString(1), rs.getLong(2), rs.getBoolean(3))).list();
        assertThat(echeances).containsExactly(List.of("ACOMPTE", 226_001L, true), List.of("SOLDE", 226_000L, true));

        // L'expiration automatique ne la voit pas, même bien plus tard
        horloge.avancer(Duration.ofDays(10));
        expiration.expirer();
        assertThat(statut(numero)).isEqualTo("EN_ATTENTE_PAIEMENT");
    }

    @Test
    void leClientPeutToutPayerDAvanceEnUnSeulVersement() throws Exception {
        activer(true, "771234567");
        VarianteProduit v = surCommande(300_001, 0, 10);
        String jeton = panierAvec(v, 1);
        long total = totalDuPanier(jeton) + 2_000;
        String numero = corps(commander(jeton, null, cle(), requeteSurCommande(telephone(), total, true))
                .andExpect(status().isCreated())).get("numero").asString();
        var echeances = jdbc.sql("""
                        select e.nature, e.libelle, e.montant from echeance_commande e join commande c on c.id = e.commande_id
                         where c.numero = :n order by e.rang""")
                .param("n", numero).query((rs, i) -> List.of(rs.getString(1), rs.getString(2), rs.getLong(3))).list();
        assertThat(echeances).containsExactly(List.of("ACOMPTE", "Paiement complet", total));
    }

    @Test
    void laLimiteDesCommandesEnAttenteParNumeroSApplique() throws Exception {
        activer(true, "771234567");
        String tel = telephone();
        for (int i = 0; i < 2; i++) {
            VarianteProduit v = surCommande(100_000, 0, 10);
            String jeton = panierAvec(v, 1);
            commander(jeton, null, cle(), requeteSurCommande(tel, totalDuPanier(jeton) + 2_000, false)).andExpect(status().isCreated());
        }
        VarianteProduit v = surCommande(100_000, 0, 10);
        String jeton = panierAvec(v, 1);
        commander(jeton, null, cle(), requeteSurCommande(tel, totalDuPanier(jeton) + 2_000, false))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("SUR_COMMANDE_LIMITE"));
    }
}
