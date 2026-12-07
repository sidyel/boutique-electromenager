package sn.boutique.authentification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import sn.boutique.administration.utilisateur.PremierSuperAdminService;
import sn.boutique.compte.modele.Role;
import sn.boutique.compte.modele.Utilisateur;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.support.ClientMailpit;

/** Premier super-administrateur d'une installation (commande serveur {@code premier-admin}). */
class PremierSuperAdminTest extends AuthentificationTestBase {

    @Autowired
    PremierSuperAdminService service;
    @Value("${test.mailpit.url}")
    private String urlMailpit;

    private List<Long> superAdminsExistants;
    private final List<String> crees = new ArrayList<>();

    /** Une installation neuve : les autres super-administrateurs sont mis de côté puis rétablis (le journal, immuable, reste). */
    @BeforeEach
    void commeUneInstallationNeuve() {
        superAdminsExistants = jdbc.queryForList("select id from utilisateur where role = 'SUPER_ADMIN'", Long.class);
        superAdminsExistants.forEach(id -> jdbc.update("update utilisateur set role = 'ADMIN' where id = ?", id));
    }

    @AfterEach
    void remettreEnEtat() {
        crees.forEach(email -> utilisateurDepot.trouverParEmail(email).ifPresent(u -> {
            jdbc.update("delete from jeton_reinitialisation_mot_de_passe where utilisateur_id = ?", u.getId());
            jdbc.update("delete from jeton_rafraichissement where utilisateur_id = ?", u.getId());
            // Le compte reste (des tables le citent) mais n'est plus super-administrateur
            jdbc.update("update utilisateur set role = 'CLIENT', actif = false where id = ?", u.getId());
        }));
        superAdminsExistants.forEach(id -> jdbc.update("update utilisateur set role = 'SUPER_ADMIN' where id = ?", id));
    }

    private String nouvelEmail() {
        String email = emailUnique();
        crees.add(email);
        return email;
    }

    @Test
    void leCompteCreeChoisitSonMotDePasseParEmailPuisDoitEnrolerUnSecondFacteur() throws Exception {
        String email = nouvelEmail();

        var resultat = service.creer("  " + email.toUpperCase() + " ", "Awa", "Diop");

        Utilisateur compte = utilisateurDepot.trouverParEmail(email).orElseThrow();
        assertThat(compte.getRole()).isEqualTo(Role.SUPER_ADMIN);
        assertThat(compte.invitationEnAttente()).isTrue();
        assertThat(compte.secondFacteurActif()).isFalse();
        // Seule une adresse masquée est renvoyée à la commande, jamais le lien
        assertThat(resultat.emailMasque()).startsWith("a***@").doesNotContain("diop");
        assertThat(resultat.toString()).doesNotContain("jeton");

        var journal = jdbc.queryForMap("select action, utilisateur_email, details, coalesce(apres::text, '') as apres "
                + "from journal_administration where entite_type = 'Utilisateur' and entite_id = ?",
                String.valueOf(compte.getId()));
        assertThat(journal).containsEntry("action", "PREMIER_SUPER_ADMIN_CREE").containsEntry("utilisateur_email", "systeme")
                .containsEntry("details", "commande exécutée sur le serveur");
        assertThat((String) journal.get("apres")).contains("SUPER_ADMIN").doesNotContain(email);

        var recu = new ClientMailpit(urlMailpit).dernier(email);
        assertThat(recu.html()).contains("Super-administrateur", "/admin/invitation?jeton=");
        mockMvc.perform(post("/api/auth/reinitialiser").with(depuisIpClient()).contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("jeton", recu.jeton(), "motDePasse", MOT_DE_PASSE)))).andExpect(status().isOk());
        // Mot de passe accepté, mais aucune session sans second facteur
        connecter(email, MOT_DE_PASSE).andExpect(status().isOk())
                .andExpect(jsonPath("$.etape").value("ENROLEMENT_REQUIS"))
                .andExpect(jsonPath("$.jetonAcces").doesNotExist());
    }

    @Test
    void laCommandeEstRefuseeDesQuUnSuperAdministrateurExisteMemeDesactive() {
        String premier = nouvelEmail();
        service.creer(premier, "Awa", "Diop");
        jdbc.update("update utilisateur set actif = false where email = ?", premier);
        String second = nouvelEmail();

        assertThatThrownBy(() -> service.creer(second, "Moussa", "Fall")).isInstanceOf(RegleMetierException.class)
                .hasMessageContaining("existe déjà");
        assertThat(utilisateurDepot.trouverParEmail(second)).isEmpty();
    }

    @Test
    void uneAdresseDejaUtiliseeOuInvalideNeCreeRien() {
        Utilisateur client = new Utilisateur(emailUnique(), encodeur.encode(MOT_DE_PASSE), "Awa", "Diop");
        utilisateurDepot.save(client);

        assertThatThrownBy(() -> service.creer(client.getEmail(), "Awa", "Diop")).hasMessageContaining("existe déjà");
        assertThatThrownBy(() -> service.creer("pas-une-adresse", "Awa", "Diop")).hasMessageContaining("invalide");
        assertThatThrownBy(() -> service.creer(emailUnique(), " ", "Diop")).hasMessageContaining("Prénom");
        assertThat(utilisateurDepot.trouverParEmail(client.getEmail()).orElseThrow().getRole()).isEqualTo(Role.CLIENT);
    }
}
