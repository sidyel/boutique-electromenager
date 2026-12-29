package sn.boutique.authentification;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import sn.boutique.administration.securite.ReauthentificationRequise;
import sn.boutique.compte.modele.Role;

/**
 * Matrice des rôles (ADR 0009 §6) vérifiée <strong>route par route</strong> : toute route {@code /api/admin/**} est parcourue
 * avec chaque rôle. Une route ajoutée sans règle explicite tombe dans la règle générale « équipe » : si ce n'est pas voulu, ce
 * test échoue parce que la matrice ci-dessous ne la prévoit pas.
 */
class MatriceAdministrationTest extends AuthentificationTestBase {

    private static final Set<Role> EQUIPE = Set.of(Role.SERVICE_CLIENT, Role.GESTIONNAIRE_STOCK, Role.ADMIN, Role.SUPER_ADMIN);
    private static final Set<Role> RELATION_CLIENT = Set.of(Role.SERVICE_CLIENT, Role.ADMIN, Role.SUPER_ADMIN);
    private static final Set<Role> ADMINISTRATION = Set.of(Role.ADMIN, Role.SUPER_ADMIN);
    private static final Set<Role> MEDIAS = Set.of(Role.GESTIONNAIRE_STOCK, Role.ADMIN, Role.SUPER_ADMIN);
    private static final Set<Role> SUPER = Set.of(Role.SUPER_ADMIN);

    @Autowired
    @org.springframework.beans.factory.annotation.Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;

    /** Qui a le droit d'appeler la route ? Écrit à la main : c'est la matrice de l'ADR, pas un reflet du code. */
    static Set<Role> autorises(HttpMethod methode, String chemin) {
        if (chemin.startsWith("/api/admin/utilisateurs") || chemin.startsWith("/api/admin/journal")) {
            return SUPER;
        }
        // Vente sur commande : la relation client suit ; l'administration décide de l'argent
        if (chemin.matches("/api/admin/commandes/[^/]+/sur-commande/(reouverture|annulation-remboursement)")
                || chemin.matches("/api/admin/sur-commande/lignes/[^/]+/achat")) {
            return ADMINISTRATION;
        }
        if (chemin.matches("/api/admin/commandes/[^/]+/sur-commande(/.*)?")) {
            return RELATION_CLIENT;
        }
        // Paiement en plusieurs fois : la relation client lit, l'administration écrit (versements, retards, remboursements)
        if (chemin.startsWith("/api/admin/echeancier") || chemin.equals("/api/admin/reglages-echeancier")
                || chemin.matches("/api/admin/commandes/[^/]+/echeancier(/.*)?")) {
            return methode == HttpMethod.GET ? RELATION_CLIENT : ADMINISTRATION;
        }
        if (chemin.startsWith("/api/admin/variantes") || chemin.startsWith("/api/admin/parametres")
                || chemin.startsWith("/api/admin/bannieres") || chemin.startsWith("/api/admin/codes-promo")
                || chemin.startsWith("/api/admin/pages") || chemin.startsWith("/api/admin/articles") || chemin.startsWith("/api/admin/contenu") || chemin.startsWith("/api/admin/zones-livraison") || chemin.startsWith("/api/admin/prestations") || chemin.startsWith("/api/admin/supplements") || chemin.startsWith("/api/admin/packs") || chemin.startsWith("/api/admin/disponibilites")
                || chemin.equals("/api/admin/clients/export.csv") || chemin.startsWith("/api/admin/conversions")
                || chemin.equals("/api/admin/tableau-de-bord/chiffres") || chemin.startsWith("/api/admin/caisse")
                || (methode == HttpMethod.POST && chemin.matches("/api/admin/(commandes/[^/]+/reglements|visites/[^/]+/reglement)"))
                || (methode == HttpMethod.PUT && chemin.equals("/api/admin/reglages-devis"))
                || (methode != HttpMethod.GET && chemin.startsWith("/api/admin/techniciens"))
                || (methode == HttpMethod.POST && chemin.matches("/api/admin/factures/[^/]+/avoirs"))
                || (methode == HttpMethod.GET && (chemin.equals("/api/admin/factures")
                        || chemin.equals("/api/admin/factures/export.csv")
                        || chemin.equals("/api/admin/ecarts-encaissement")
                        || chemin.equals("/api/admin/ecarts-encaissement/clotures")
                        || chemin.equals("/api/admin/remises-client")))
                || (methode == HttpMethod.POST && chemin.matches("/api/admin/commandes/[^/]+/(retour-client|ecart/[^/]+)"))
                || (methode == HttpMethod.POST && chemin.matches("/api/admin/remises-client/[^/]+/marquer-remis"))
                || (methode == HttpMethod.POST && chemin.matches("/api/admin/produits/[^/]+/(retirer|variantes)"))
                || (methode == HttpMethod.POST && chemin.matches("/api/admin/produits/publication-groupee(/apercu)?"))
                || (methode == HttpMethod.GET && chemin.matches("/api/admin/produits/[^/]+/(remplacants|retrait/apercu)"))
                || (methode == HttpMethod.DELETE && chemin.matches("/api/admin/produits/[^/]+"))) {
            return ADMINISTRATION;
        }
        if (chemin.startsWith("/api/admin/clients") || chemin.startsWith("/api/admin/avis") || chemin.startsWith("/api/admin/sav") || chemin.startsWith("/api/admin/messages-a-appeler")
                || chemin.startsWith("/api/admin/blocages-telephone") || chemin.startsWith("/api/admin/rendez-vous")
                || chemin.startsWith("/api/admin/techniciens") || chemin.startsWith("/api/admin/devis")
                || chemin.startsWith("/api/admin/demandes-devis") || chemin.startsWith("/api/admin/visites")
                || chemin.equals("/api/admin/reglages-devis")
                || chemin.matches("/api/admin/commandes/[^/]+/(reglements|reservation-stock)")) {
            return RELATION_CLIENT;
        }
        if (chemin.startsWith("/api/admin/categories") || chemin.startsWith("/api/admin/marques")
                || chemin.startsWith("/api/admin/definitions-caracteristiques") || chemin.startsWith("/api/admin/collections")) {
            return ADMINISTRATION;
        }
        if (chemin.startsWith("/api/admin/produits") || chemin.startsWith("/api/admin/medias")
                || chemin.startsWith("/api/admin/stock")) {
            return MEDIAS;
        }
        return EQUIPE;
    }

    /** Les routes qui exigent une réauthentification : un choix visible, à modifier ici en le sachant. */
    static final Set<String> REAUTHENTIFICATION = Set.of(
            "AdminUtilisateurControleur#inviter", "AdminUtilisateurControleur#renvoyerInvitation",
            "AdminUtilisateurControleur#changerRole", "AdminUtilisateurControleur#desactiver",
            "AdminUtilisateurControleur#activer", "AdminUtilisateurControleur#reinitialiserSecondFacteur",
            "AdminAvoirControleur#emettre",
            "AdminRetourClientControleur#retourner", "AdminRetourClientControleur#regulariserParAvoir",
            "AdminRetourClientControleur#encaisserComplement", "AdminRetourClientControleur#cloturerEnPerte",
            "AdminRemisesControleur#marquerRemis", "AdminProduitControleur#supprimer", "AdminVarianteControleur#supprimer", "AdminFacturesControleur#exporterCsv", "AdminClientControleur#exporter", "AdminConversionControleur#exporterGoogleAds", "AdminMentionsFactureControleur#modifier", "AdminParametresSiteControleur#paiementLivraison", "AdminParametresSiteControleur#surCommande", "AdminPaiementControleur#marquerRembourse",
            "AdminCaisseControleur#remettre", "AdminCaisseControleur#rapprocher",
            "AdminReglagesInterventionsControleur#modifier",
            "AdminEcheancierControleur#verser", "AdminEcheancierControleur#prolonger", "AdminEcheancierControleur#annuler",
            "AdminEcheancierControleur#rembourse", "AdminSurCommandeControleur#rouvrir",
            "AdminSurCommandeControleur#annulerEtRembourser", "AdminDevisControleur#encaisser", "AdminReglementControleur#enregistrer", "ControleurJournalDeTest#sensible");

    record Route(HttpMethod methode, String chemin, HandlerMethod handler) {
        String nom() {
            return handler.getBeanType().getSimpleName() + "#" + handler.getMethod().getName();
        }
    }

    private List<Route> routes() {
        List<Route> routes = new ArrayList<>();
        for (Map.Entry<RequestMappingInfo, HandlerMethod> entree : mappings.getHandlerMethods().entrySet()) {
            var patterns = entree.getKey().getPathPatternsCondition();
            if (patterns == null) {
                continue;
            }
            for (var pattern : patterns.getPatterns()) {
                String chemin = pattern.getPatternString();
                if (!chemin.startsWith("/api/admin") || chemin.startsWith(ControleurJournalDeTest.PREFIXE)) {
                    continue;
                }
                for (var methode : entree.getKey().getMethodsCondition().getMethods()) {
                    routes.add(new Route(HttpMethod.valueOf(methode.name()), chemin, entree.getValue()));
                }
            }
        }
        return routes;
    }

    private MockHttpServletRequestBuilder requete(Route route, String acces) {
        String chemin = route.chemin().replaceAll("\\{[^}]+}", "0");
        return MockMvcRequestBuilders.request(route.methode(), chemin).with(depuisIpClient())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + acces);
    }

    @Test
    void chaqueRouteDAdministrationRepondAvecLaMatriceDesRoles() throws Exception {
        List<Route> routes = routes();
        assertThat(routes).as("routes d'administration trouvées").hasSizeGreaterThan(20);

        Map<Role, String> acces = new java.util.EnumMap<>(Role.class);
        for (Role role : Role.values()) {
            acces.put(role, jetonAcces(creerEtConnecter(role)));
        }
        List<String> ecarts = new ArrayList<>();
        for (Route route : routes) {
            Set<Role> permis = autorises(route.methode(), route.chemin());
            for (Role role : Role.values()) {
                MvcResult resultat = mockMvc.perform(requete(route, acces.get(role))).andReturn();
                int statut = resultat.getResponse().getStatus();
                boolean refuse = statut == 403 && !resultat.getResponse().getContentAsString().contains("REAUTHENTIFICATION_REQUISE");
                if (permis.contains(role) == refuse) {
                    ecarts.add("%s %s avec %s : statut %d, attendu %s".formatted(route.methode(), route.chemin(), role, statut,
                            permis.contains(role) ? "autorisé" : "403"));
                }
            }
        }
        assertThat(ecarts).as("écarts avec la matrice").isEmpty();
    }

    @Test
    void sansJetonToutesLesRoutesDAdministrationRepondent401() throws Exception {
        List<String> ecarts = new ArrayList<>();
        for (Route route : routes()) {
            int statut = mockMvc.perform(MockMvcRequestBuilders.request(route.methode(),
                    route.chemin().replaceAll("\\{[^}]+}", "0")).with(depuisIpClient())).andReturn().getResponse().getStatus();
            if (statut != 401) {
                ecarts.add(route.methode() + " " + route.chemin() + " : " + statut);
            }
        }
        assertThat(ecarts).isEmpty();
    }

    @Test
    void lesRoutesQuiExigentUneReauthentificationSontCellesDeLaListe() {
        Set<String> marquees = new TreeSet<>();
        for (var entree : mappings.getHandlerMethods().entrySet()) {
            HandlerMethod handler = entree.getValue();
            boolean marque = AnnotatedElementUtils.hasAnnotation(handler.getMethod(), ReauthentificationRequise.class)
                    || AnnotatedElementUtils.hasAnnotation(handler.getBeanType(), ReauthentificationRequise.class);
            if (marque) {
                marquees.add(handler.getBeanType().getSimpleName() + "#" + handler.getMethod().getName());
            }
        }
        assertThat(marquees).containsExactlyInAnyOrderElementsOf(REAUTHENTIFICATION);
    }

    @Test
    void touteRouteDEcritureDAdministrationDeLaMatriceEstConnue() {
        // Les routes qui écrivent sont les seules à produire des lignes de journal : on les recense pour que l'ajout
        // d'une route d'écriture soit visible (elle sera tracée par la ligne générique, puis détaillée dans son service).
        Set<String> ecritures = new TreeSet<>();
        for (Route route : routes()) {
            if (route.methode() != HttpMethod.GET) {
                ecritures.add(route.methode() + " " + route.chemin());
            }
        }
        assertThat(ecritures).contains(
                "POST /api/admin/commandes/{numero}/confirmer", "POST /api/admin/commandes/{numero}/annuler",
                "POST /api/admin/commandes/{numero}/livrer", "POST /api/admin/factures/{numero}/avoirs",
                "PUT /api/admin/parametres/facturation", "PATCH /api/admin/variantes/{id}",
                "POST /api/admin/utilisateurs", "POST /api/admin/reauthentification");
    }
}
