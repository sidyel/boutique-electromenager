package sn.boutique.commande;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.compte.modele.Role;
import sn.boutique.installation.service.DisponibiliteService;
import sn.boutique.support.ClientMailpit;
import tools.jackson.databind.JsonNode;

/** Date de livraison prévue pour toutes les commandes : estimée à la confirmation, fixée par l'équipe, annoncée par e-mail (E7). */
class LivraisonPrevueTest extends CommandeTestBase {

    private static final AtomicLong COMPTEUR = new AtomicLong(System.nanoTime() % 1_000_000 + 4_000_000);

    @Value("${test.mailpit.url}")
    private String urlMailpit;
    @Autowired
    private DisponibiliteService disponibilites;
    @Autowired
    private sn.boutique.installation.service.LivraisonPrevueService livraisons;

    private record Commandee(String numero, String jeton, String email) {
    }

    private Commandee commander(VarianteProduit variante) throws Exception {
        String email = "livraison" + COMPTEUR.incrementAndGet() + "@exemple.sn";
        String jetonPanier = panierAvec(variante, 1);
        long total = totalDuPanier(jetonPanier) + 2_000;
        JsonNode r = corps(commander(jetonPanier, null, cle(),
                requete("77%07d".formatted(COMPTEUR.incrementAndGet() % 10_000_000), "A_LA_LIVRAISON", total, "Awa Diop", email))
                .andExpect(status().isCreated()));
        return new Commandee(r.path("numero").asString(), r.path("jetonSuivi").asString(), email);
    }

    private JsonNode suivi(Commandee c) throws Exception {
        return corps(envoyer(get("/api/commandes/suivi/{j}", c.jeton()), null, null, null).andExpect(status().isOk()));
    }

    private void confirmer(Commandee c) throws Exception {
        envoyer(post("/api/admin/commandes/{n}/confirmer", c.numero()), null, acces(utilisateur(Role.ADMIN)), null)
                .andExpect(status().isOk());
    }

    @Test
    void aucuneDateTantQueLaCommandeNEstPasConfirmeePuisUneEstimationDepuisLaConfirmation() throws Exception {
        Commandee c = commander(variante(100_000, 5));
        assertThat(suivi(c).path("dateLivraisonPrevue").isNull()).as("pas encore confirmée").isTrue();

        confirmer(c);
        // zone de test : 1 jour de délai, compté en jours ouvrés depuis le jour de la confirmation (heure de Dakar)
        LocalDate attendue = disponibilites.livraisonEstimee(LocalDate.now(horloge.withZone(ZoneId.of("Africa/Dakar"))), 1);
        JsonNode apres = suivi(c);
        assertThat(apres.path("dateLivraisonPrevue").asString()).isEqualTo(attendue.toString());
        assertThat(apres.path("livraisonFixee").asBoolean()).isFalse();
        // l'e-mail de confirmation du paiement à la livraison porte la date
        assertThat(new ClientMailpit(urlMailpit).attendreContenant(c.email(), "Livraison prévue le").html()).contains("Livraison prévue le");
    }

    @Test
    void l_equipeFixeLaDateSansRendezVousLeClientEstPreveneEtLaDateSeRetire() throws Exception {
        Commandee c = commander(variante(100_000, 5));
        confirmer(c);
        String admin = acces(utilisateur(Role.ADMIN));
        // Une date différente de celle déjà annoncée : sans changement, aucun e-mail ne part. « Aujourd'hui + 6 » tombait
        // certains jours (29 décembre : jours fériés et week-end) sur la date estimée elle-même.
        LocalDate jour = LocalDate.parse(suivi(c).path("dateLivraisonPrevue").asString()).plusDays(3);

        envoyer(put("/api/admin/rendez-vous/{n}/livraison", c.numero()), null, admin, "{\"date\":\"" + jour + "\"}")
                .andExpect(status().isNoContent());
        JsonNode fixee = suivi(c);
        assertThat(fixee.path("dateLivraisonPrevue").asString()).isEqualTo(jour.toString());
        assertThat(fixee.path("livraisonFixee").asBoolean()).isTrue();
        assertThat(new ClientMailpit(urlMailpit).attendreContenant(c.email(), "a changé").sujet()).contains("désormais prévue");

        // la fiche d'administration indique qu'il n'y a pas de rendez-vous d'installation
        JsonNode fiche = corps(envoyer(get("/api/admin/rendez-vous/{n}/livraison", c.numero()), null, admin, null).andExpect(status().isOk()));
        assertThat(fiche.path("fixee").asBoolean()).isTrue();
        assertThat(fiche.path("avecRendezVous").asBoolean()).isFalse();

        envoyer(put("/api/admin/rendez-vous/{n}/livraison", c.numero()), null, admin, "{\"date\":null}").andExpect(status().isNoContent());
        assertThat(suivi(c).path("livraisonFixee").asBoolean()).as("retour à l'estimation").isFalse();
    }

    @Test
    void uneCommandeAnnuleeOuNonConfirmeeNAPasDeDateEtLaMemeDateNEstAnnonceeQuUneFois() throws Exception {
        Commandee c = commander(variante(100_000, 5));
        var service = new Object() {
            int annonces(long id) {
                return jdbc.sql("select count(*) from commande where id = :i and date_livraison_annoncee is not null")
                        .param("i", id).query(Integer.class).single();
            }
        };
        long id = jdbc.sql("select id from commande where numero = :n").param("n", c.numero()).query(Long.class).single();
        assertThat(livraisons.annoncer(id)).isEmpty();
        confirmer(c);
        // l'annonce part d'un écouteur asynchrone : on attend qu'elle soit enregistrée
        for (int i = 0; i < 50 && service.annonces(id) == 0; i++) {
            Thread.sleep(100);
        }
        assertThat(service.annonces(id)).as("annoncée à la confirmation").isEqualTo(1);
        assertThat(livraisons.annoncer(id)).as("déjà annoncée : rien de plus").isEmpty();
    }
}
