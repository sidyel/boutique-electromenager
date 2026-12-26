package sn.boutique.authentification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.boutique.authentification.config.ControlesConnexion;
import sn.boutique.compte.modele.Role;
import sn.boutique.compte.modele.Utilisateur;

/**
 * Interrupteur des contrôles de connexion de l'équipe (boutique.second-facteur.actif, ADR 0009 § 9). L'interrupteur
 * est un espion remis à son état réel (contrôles actifs) après chaque test : aucun test ne dépend d'un autre.
 */
class ControlesConnexionTest extends AuthentificationTestBase {

    @MockitoSpyBean
    ControlesConnexion controles;

    private void couper() {
        doReturn(false).when(controles).actifs();
    }

    private void remettre() {
        doReturn(true).when(controles).actifs();
    }

    private Utilisateur creer(Role role, boolean enrole) {
        Utilisateur utilisateur = new Utilisateur(emailUnique(), encodeur.encode(MOT_DE_PASSE), "Moussa", "Ndiaye");
        utilisateur.setRole(role);
        utilisateurDepot.save(utilisateur);
        if (enrole) {
            enroler(utilisateur);
        }
        return utilisateur;
    }

    /** Contrôles coupés : le mot de passe seul ouvre la session. */
    private MvcResult connecterSansCode(Utilisateur utilisateur) throws Exception {
        MvcResult resultat = connecter(utilisateur.getEmail(), MOT_DE_PASSE).andReturn();
        assertThat(resultat.getResponse().getStatus()).as(resultat.getResponse().getContentAsString()).isEqualTo(200);
        assertThat(corps(resultat).has("jetonAcces")).isTrue();
        assertThat(corps(resultat).has("etape")).isFalse();
        return resultat;
    }

    private ResultActions appel(MockHttpServletRequestBuilder requete, String acces, Object corps) throws Exception {
        requete.with(depuisIpClient()).header(HttpHeaders.AUTHORIZATION, "Bearer " + acces);
        if (corps != null) {
            requete.contentType(MediaType.APPLICATION_JSON).content(json(corps));
        }
        return mockMvc.perform(requete);
    }

    private ResultActions sensible(String acces) throws Exception {
        return appel(post(ControleurJournalDeTest.PREFIXE + "/sensible"), acces, null);
    }

    private List<String> actionsDuJournal(long utilisateurId) {
        return jdbc.queryForList("select action from journal_administration where utilisateur_id = ? order by id",
                String.class, utilisateurId);
    }

    private Boolean marque(long utilisateurId) {
        return jdbc.queryForObject("select bool_and(sans_second_facteur) from jeton_rafraichissement where utilisateur_id = ?",
                Boolean.class, utilisateurId);
    }

    private String revendications(String jwt) {
        return new String(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]));
    }

    // ------------------------------------------------------------------ contrôles actifs : rien ne change

    @Test
    void controlesActifs_leMotDePasseSeulNOuvreAucuneSessionEtLActionSensibleDemandeUnCode() throws Exception {
        Utilisateur admin = creer(Role.ADMIN, true);
        connecter(admin.getEmail(), MOT_DE_PASSE).andExpect(status().isOk())
                .andExpect(jsonPath("$.etape").value("CODE_REQUIS")).andExpect(jsonPath("$.jetonAcces").doesNotExist());
        MvcResult session = connecterCompteInterne(admin.getEmail());
        assertThat(revendications(jetonAcces(session))).doesNotContain("sans2f");
        assertThat(marque(admin.getId())).isFalse();
        sensible(jetonAcces(session)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("REAUTHENTIFICATION_REQUISE"));
        appel(get("/api/admin/moi"), jetonAcces(session), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.controlesConnexionActifs").value(true));
    }

    // ------------------------------------------------------------------ contrôles coupés

    @Test
    void controlesCoupes_lEquipeEtLesTechniciensSeConnectentSansCodeNiEnrolement() throws Exception {
        couper();
        for (Role role : List.of(Role.SUPER_ADMIN, Role.ADMIN, Role.GESTIONNAIRE_STOCK, Role.SERVICE_CLIENT, Role.TECHNICIEN)) {
            Utilisateur compte = creer(role, false);
            MvcResult session = connecterSansCode(compte);
            assertThat(revendications(jetonAcces(session))).contains("\"sans2f\":true");
            assertThat(marque(compte.getId())).as(role.name()).isTrue();
            assertThat(actionsDuJournal(compte.getId())).as(role.name()).contains("CONNEXION_SANS_SECOND_FACTEUR");
            assertThat(utilisateurDepot.findById(compte.getId()).orElseThrow().secondFacteurActif()).isFalse();
        }
        Utilisateur technicien = creer(Role.TECHNICIEN, false);
        int statut = appel(get("/api/technicien/interventions"), jetonAcces(connecterSansCode(technicien)), null)
                .andReturn().getResponse().getStatus();
        assertThat(statut).as("espace technicien").isNotIn(401, 403);
    }

    @Test
    void controlesCoupes_leMotDePasseEtLesRolesRestentExiges() throws Exception {
        couper();
        Utilisateur admin = creer(Role.ADMIN, true);
        connecter(admin.getEmail(), "mauvais-mot-de-passe").andExpect(status().isUnauthorized());
        String acces = jetonAcces(connecterSansCode(creer(Role.SERVICE_CLIENT, false)));
        appel(get("/api/admin/utilisateurs"), acces, null).andExpect(status().isForbidden());
    }

    @Test
    void controlesCoupes_lActionSensibleNeDemandePasDeCodeEtLeJournalGardeLActionSansReauthentificationManquante()
            throws Exception {
        couper();
        Utilisateur admin = creer(Role.ADMIN, true);
        String acces = jetonAcces(connecterSansCode(admin));
        sensible(acces).andExpect(status().isNoContent());
        appel(get("/api/admin/moi"), acces, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.controlesConnexionActifs").value(false));

        List<String> actions = actionsDuJournal(admin.getId());
        assertThat(actions).contains("CONNEXION_SANS_SECOND_FACTEUR").doesNotContain("REAUTHENTIFICATION_MANQUANTE");
        assertThat(jdbc.queryForObject("select count(*) from journal_administration where utilisateur_id = ? and chemin = ?",
                Integer.class, admin.getId(), ControleurJournalDeTest.PREFIXE + "/sensible")).isEqualTo(1);
    }

    @Test
    void controlesCoupes_laReinitialisationDuSecondFacteurEstRefuseeEtNeToucheARien() throws Exception {
        couper();
        String acces = jetonAcces(connecterSansCode(creer(Role.SUPER_ADMIN, false)));
        Utilisateur cible = creer(Role.ADMIN, true);
        String secret = utilisateurDepot.findById(cible.getId()).orElseThrow().getTotpSecretChiffre();
        jdbc.update("insert into code_secours (utilisateur_id, empreinte) values (?, ?)", cible.getId(), "b".repeat(64));

        appel(post("/api/admin/utilisateurs/" + cible.getId() + "/reinitialiser-second-facteur"), acces, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONTROLES_CONNEXION_DESACTIVES"))
                .andExpect(jsonPath("$.detail").value("Remettez les contrôles de connexion pour faire cette action."));

        Utilisateur apres = utilisateurDepot.findById(cible.getId()).orElseThrow();
        assertThat(apres.secondFacteurActif()).isTrue();
        assertThat(apres.getTotpSecretChiffre()).isEqualTo(secret);
        assertThat(jdbc.queryForObject("select count(*) from code_secours where utilisateur_id = ?", Integer.class,
                cible.getId())).isEqualTo(1);
    }

    @Test
    void controlesCoupes_laRegenerationDesCodesDeSecoursExigeToujoursLeMotDePasseEtLeCode() throws Exception {
        couper();
        Utilisateur admin = creer(Role.ADMIN, true);
        String acces = jetonAcces(connecterSansCode(admin));
        appel(post("/api/admin/moi/codes-secours"), acces, Map.of("motDePasse", "mauvais", "code", codeTotp()))
                .andExpect(status().isUnprocessableContent());
        appel(post("/api/admin/moi/codes-secours"), acces, Map.of("motDePasse", MOT_DE_PASSE, "code", "000000"))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("CODE_INVALIDE"));
        assertThat(jdbc.queryForObject("select count(*) from code_secours where utilisateur_id = ?", Integer.class,
                admin.getId())).isZero();
        appel(post("/api/admin/moi/codes-secours"), acces, Map.of("motDePasse", MOT_DE_PASSE, "code", codeTotp()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.codesSecours.length()").value(10));
    }

    // ------------------------------------------------------------------ remise des contrôles

    @Test
    void remise_laSessionSansCodeRenouveleeEstRefuseeEtLAncienneCleTotpRemarche() throws Exception {
        couper();
        Utilisateur admin = creer(Role.ADMIN, true);
        String secret = utilisateurDepot.findById(admin.getId()).orElseThrow().getTotpSecretChiffre();
        MvcResult session = connecterSansCode(admin);

        // Un renouvellement : la marque est recopiée sur le nouveau jeton et dans le nouveau jeton d'accès
        MvcResult renouvelee = rafraichir(jetonRafraichissement(session)).andExpect(status().isOk()).andReturn();
        String acces = jetonAcces(renouvelee);
        assertThat(revendications(acces)).contains("\"sans2f\":true");
        assertThat(marque(admin.getId())).isTrue();
        appel(get("/api/admin/moi"), acces, null).andExpect(status().isOk());

        remettre();
        appel(get("/api/admin/moi"), acces, null).andExpect(status().isUnauthorized());
        sensible(acces).andExpect(status().isUnauthorized());
        rafraichir(jetonRafraichissement(renouvelee)).andExpect(status().isUnauthorized());
        assertThat(jetonsActifs(admin.getId())).as("famille révoquée").isZero();

        // La clé TOTP n'a pas bougé : la connexion normale remarche aussitôt
        assertThat(utilisateurDepot.findById(admin.getId()).orElseThrow().getTotpSecretChiffre()).isEqualTo(secret);
        MvcResult normale = connecterCompteInterne(admin.getEmail());
        appel(get("/api/admin/moi"), jetonAcces(normale), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.controlesConnexionActifs").value(true));
        sensible(jetonAcces(normale)).andExpect(status().isForbidden());
    }

    @Test
    void remise_unCodeDeSecoursEnregistreAvantRemarche() throws Exception {
        Utilisateur admin = creer(Role.ADMIN, true);
        String codeSecours = sn.boutique.authentification.securite.GenerateurCodesSecours.generer().get(0);
        jdbc.update("insert into code_secours (utilisateur_id, empreinte) values (?, ?)", admin.getId(),
                sn.boutique.authentification.securite.GenerateurCodesSecours.empreinte(codeSecours));
        couper();
        connecterSansCode(admin);
        remettre();
        MvcResult etape = connecter(admin.getEmail(), MOT_DE_PASSE).andExpect(status().isOk()).andReturn();
        mockMvc.perform(post("/api/auth/second-facteur/verifier").with(depuisIpClient())
                        .header(HttpHeaders.ORIGIN, ORIGINE_SITE).contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("jetonEtape", corps(etape).get("jetonEtape").asString(), "codeSecours", codeSecours))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.jetonAcces").isNotEmpty());
    }

    @Test
    void lesClientsNeSontPasConcernes_leurSessionNEstJamaisMarqueeNiRefusee() throws Exception {
        couper();
        Utilisateur client = creer(Role.CLIENT, false);
        MvcResult session = connecter(client.getEmail(), MOT_DE_PASSE).andExpect(status().isOk()).andReturn();
        assertThat(revendications(jetonAcces(session))).doesNotContain("sans2f");
        assertThat(marque(client.getId())).isFalse();
        assertThat(actionsDuJournal(client.getId())).doesNotContain("CONNEXION_SANS_SECOND_FACTEUR");

        remettre();
        profil(jetonAcces(session)).andExpect(status().isOk());
        MvcResult renouvelee = rafraichir(jetonRafraichissement(session)).andExpect(status().isOk()).andReturn();
        profil(jetonAcces(renouvelee)).andExpect(status().isOk());
    }
}
