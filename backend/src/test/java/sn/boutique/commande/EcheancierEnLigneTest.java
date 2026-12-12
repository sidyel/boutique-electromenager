package sn.boutique.commande;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.commande.paiement.ConfirmationPaiementService;
import sn.boutique.commande.paiement.ConfirmationPaiementService.Resultat;
import sn.boutique.commande.paiement.FournisseurPaiement.Statut;
import sn.boutique.commande.service.ExpirationCommandes;
import tools.jackson.databind.JsonNode;

/** Paiement en ligne d'un échéancier (E5b) : un paiement par versement, vérifié auprès du prestataire. */
class EcheancierEnLigneTest extends CommandeTestBase {

    private static final AtomicLong COMPTEUR = new AtomicLong(System.nanoTime() % 1_000_000 + 7_000_000);

    @Autowired
    private ConfirmationPaiementService confirmation;
    @Autowired
    private ExpirationCommandes expiration;

    @AfterEach
    void remettre() {
        jdbc.sql("update reglage_echeancier set acompte_actif = false, echelonne_actif = false where id = 1").update();
    }

    private static String telephone() {
        return "77%07d".formatted(COMPTEUR.incrementAndGet() % 10_000_000);
    }

    private JsonNode commander(VarianteProduit variante, String mode, Integer nombre) throws Exception {
        jdbc.sql("update reglage_echeancier set acompte_actif = true, echelonne_actif = true where id = 1").update();
        String jeton = panierAvec(variante, 1);
        String corps = requete(telephone(), mode, totalDuPanier(jeton) + 2_000);
        if (nombre != null) {
            corps = corps.replace("\"totalAttendu\"", "\"nombreEcheances\":" + nombre + ",\"totalAttendu\"");
        }
        return corps(commander(jeton, null, cle(), corps).andExpect(status().isCreated()));
    }

    private long paiementId(String numero) {
        return jdbc.sql("select p.id from paiement p join commande c on c.id = p.commande_id where c.numero = :n "
                + "order by p.id desc limit 1").param("n", numero).query(Long.class).single();
    }

    private String reference(long paiementId) {
        return jdbc.sql("select reference_externe from paiement where id = :p").param("p", paiementId).query(String.class).single();
    }

    private long verse(String numero) {
        return jdbc.sql("""
                select coalesce(sum(e.montant), 0) from echeance_commande e join commande c on c.id = e.commande_id
                 where c.numero = :n and e.statut = 'PAYEE'
                """).param("n", numero).query(Long.class).single();
    }

    private Resultat payer(long paiementId) {
        fournisseur.repondreALaVerification(reference(paiementId), Statut.REUSSI);
        return confirmation.confirmer(paiementId);
    }

    @Test
    void chaqueVersementSePayeSeulEtLeDernierSoldeLaCommande() throws Exception {
        VarianteProduit variante = variante(300_000, 5);
        JsonNode creee = commander(variante, "ECHELONNE", 3);
        String numero = creee.path("numero").asString();
        long total = creee.path("total").asLong();
        assertThat(creee.path("urlPaiement").asString()).startsWith("https://");
        assertThat(fournisseur.demandes().getLast().montant()).isEqualTo(total / 3);

        assertThat(payer(paiementId(numero))).isEqualTo(Resultat.PAYE);
        assertThat(statut(numero)).as("le premier versement confirme la commande").isEqualTo("CONFIRMEE");
        assertThat(verse(numero)).isEqualTo(total / 3);
        // rejouer la même vérification ne paie pas deux fois
        assertThat(confirmation.confirmer(paiementId(numero))).isEqualTo(Resultat.SANS_OBJET);
        assertThat(verse(numero)).isEqualTo(total / 3);

        // deuxième versement : « reprendre le paiement » ouvre la facture du versement suivant
        String suivi = creee.path("jetonSuivi").asString();
        envoyer(post("/api/commandes/suivi/{j}/reprise-paiement", suivi), null, null, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.urlPaiement").exists());
        assertThat(fournisseur.demandes().getLast().montant()).isEqualTo(total / 3);
        assertThat(payer(paiementId(numero))).isEqualTo(Resultat.PAYE);
        assertThat(verse(numero)).isEqualTo(2 * (total / 3));

        // troisième : le dernier versement absorbe l'arrondi, et la somme est exactement le total
        envoyer(post("/api/commandes/suivi/{j}/reprise-paiement", suivi), null, null, null).andExpect(status().isOk());
        assertThat(fournisseur.demandes().getLast().montant()).isEqualTo(total - 2 * (total / 3));
        assertThat(payer(paiementId(numero))).isEqualTo(Resultat.PAYE);
        assertThat(verse(numero)).isEqualTo(total);
        assertThat(compter("select count(*) from echeance_commande e join commande c on c.id = e.commande_id "
                + "where c.numero = ? and e.statut = 'A_PAYER'", numero)).isZero();
        assertThat(compter("select count(*) from paiement p join commande c on c.id = p.commande_id "
                + "where c.numero = ? and p.statut = 'REUSSI'", numero)).isEqualTo(3);
        // plus rien à payer
        envoyer(post("/api/commandes/suivi/{j}/reprise-paiement", suivi), null, null, null).andExpect(status().isConflict());
    }

    @Test
    void unMontantQuiNeCorrespondPasAuVersementNEstPasEnregistre() throws Exception {
        JsonNode creee = commander(variante(300_000, 5), "ACOMPTE_SOLDE", null);
        String numero = creee.path("numero").asString();
        long id = paiementId(numero);
        assertThat(fournisseur.demandes().getLast().montant()).isEqualTo(Math.round(creee.path("total").asLong() * 0.30));
        // le prestataire annonce le total de la commande au lieu de l'acompte : rien n'est enregistré
        fournisseur.annoncerMontant(reference(id), creee.path("total").asLong());
        fournisseur.repondreALaVerification(reference(id), Statut.REUSSI);
        assertThat(confirmation.confirmer(id)).isEqualTo(Resultat.INCOHERENT);
        assertThat(verse(numero)).isZero();
        assertThat(statut(numero)).isEqualTo("EN_ATTENTE_PAIEMENT");
    }

    @Test
    void unPremierVersementTardifReactiveLaCommandeExpireeEtLaConfirme() throws Exception {
        VarianteProduit variante = variante(300_000, 5);
        JsonNode creee = commander(variante, "ACOMPTE_SOLDE", null);
        String numero = creee.path("numero").asString();
        long id = paiementId(numero);
        assertThat(stock(variante)).isEqualTo(4);

        horloge.avancer(Duration.ofHours(25));
        expiration.expirer();
        assertThat(statut(numero)).isEqualTo("ANNULEE");
        assertThat(stock(variante)).isEqualTo(5);

        assertThat(payer(id)).isEqualTo(Resultat.PAYE);
        assertThat(statut(numero)).isEqualTo("CONFIRMEE");
        assertThat(stock(variante)).as("le stock est de nouveau réservé").isEqualTo(4);
        assertThat(verse(numero)).isPositive();
    }

    @Test
    void unVersementSurUneCommandeAnnuleeParUnePersonneEstARembourser() throws Exception {
        JsonNode creee = commander(variante(300_000, 5), "ACOMPTE_SOLDE", null);
        String numero = creee.path("numero").asString();
        long id = paiementId(numero);
        jdbc.sql("update commande set statut = 'ANNULEE', expire_le = null where numero = :n").param("n", numero).update();
        jdbc.sql("insert into historique_statut_commande (commande_id, ancien_statut, nouveau_statut, auteur, date_creation) "
                + "select id, 'EN_ATTENTE_PAIEMENT', 'ANNULEE', 'admin@exemple.sn', now() from commande where numero = :n")
                .param("n", numero).update();

        assertThat(payer(id)).isEqualTo(Resultat.PAYE);
        assertThat(verse(numero)).isZero();
        assertThat(jdbc.sql("select statut from paiement where id = :p").param("p", id).query(String.class).single())
                .isEqualTo("A_REMBOURSER");
    }
}
