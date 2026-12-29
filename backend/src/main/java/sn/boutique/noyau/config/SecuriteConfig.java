package sn.boutique.noyau.config;

import java.util.ArrayList;
import java.util.List;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import sn.boutique.authentification.securite.ReponsesSecurite;
import sn.boutique.authentification.securite.VerificationOrigineFiltre;
import sn.boutique.authentification.service.JetonAccesService;
import sn.boutique.compte.modele.Role;

/**
 * Sécurité de l'API (ADR 0003) : sans état, authentification par jeton d'accès JWT
 * ({@code Authorization: Bearer}). Seules {@code /api/auth/rafraichir} et {@code /api/auth/deconnexion}
 * reposent sur un cookie, protégées contre le CSRF par SameSite=Strict et la vérification de l'Origin.
 * Le CSRF de Spring est donc désactivé : aucune autre route n'utilise de cookie.
 */
@Configuration
@EnableWebSecurity
public class SecuriteConfig {

    /** Routes qui reposent sur un cookie : Origin obligatoire sur toute requête qui modifie un état (CSRF). */
    public static final List<String> ROUTES_AVEC_COOKIE = List.of("/api/auth/rafraichir", "/api/auth/deconnexion",
            "/api/auth/second-facteur/**", "/api/panier", "/api/panier/**", "/api/commandes", "/api/commandes/**", "/api/rendez-vous/**");

    private static final String[] ROUTES_DOCUMENTATION = {
            "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html"
    };

    private static final String[] ROLES_ADMINISTRATION = {Role.ADMIN.name(), Role.SUPER_ADMIN.name()};
    /** Photos et vidéos des produits : aussi la gestion du stock (elle reçoit la marchandise et la photographie). */
    /** Relation client : données personnelles des clients, avis, SAV (pas la gestion du stock). */
    private static final String[] ROLES_RELATION_CLIENT = {
            Role.SERVICE_CLIENT.name(), Role.ADMIN.name(), Role.SUPER_ADMIN.name()
    };
    private static final String[] ROLES_MEDIAS = {
            Role.GESTIONNAIRE_STOCK.name(), Role.ADMIN.name(), Role.SUPER_ADMIN.name()
    };
    private static final String[] ROLES_INTERNES = {
            Role.SERVICE_CLIENT.name(), Role.GESTIONNAIRE_STOCK.name(), Role.ADMIN.name(), Role.SUPER_ADMIN.name()
    };

    @Bean
    SecurityFilterChain chaineFiltresSecurite(HttpSecurity http, ReponsesSecurite reponses,
                                              ProprietesBoutique proprietes) throws Exception {
        return http
                .csrf(csrf -> csrf.disable())
                .cors(Customizer.withDefaults())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(basic -> basic.disable())
                .formLogin(formulaire -> formulaire.disable())
                .logout(deconnexion -> deconnexion.disable())
                .requestCache(cache -> cache.disable())
                .oauth2ResourceServer(serveur -> serveur
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(convertisseurJwt()))
                        .authenticationEntryPoint(reponses)
                        .accessDeniedHandler(reponses))
                .exceptionHandling(erreurs -> erreurs
                        .authenticationEntryPoint(reponses)
                        .accessDeniedHandler(reponses))
                .addFilterBefore(new VerificationOrigineFiltre(originesDuSite(proprietes), ROUTES_AVEC_COOKIE, reponses),
                        BearerTokenAuthenticationFilter.class)
                .authorizeHttpRequests(autorisations -> autorisations
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        // Prix et publication des variantes, identité du site, bannières :
                        // ni le service client ni la gestion du stock
                        .requestMatchers("/api/admin/variantes/**", "/api/admin/parametres/**",
                                "/api/admin/bannieres/**", "/api/admin/codes-promo/**", "/api/admin/zones-livraison/**",
                                "/api/admin/prestations/**", "/api/admin/supplements/**",
                                "/api/admin/packs", "/api/admin/packs/**",
                                "/api/admin/disponibilites", "/api/admin/disponibilites/**",
                                "/api/admin/pages/**", "/api/admin/articles/**", "/api/admin/contenu/**",
                                "/api/admin/clients/export.csv", "/api/admin/conversions/**", "/api/admin/tableau-de-bord/chiffres",
                                "/api/admin/caisse", "/api/admin/caisse/**")
                        .hasAnyRole(ROLES_ADMINISTRATION)
                        .requestMatchers("/api/admin/clients/**", "/api/admin/clients", "/api/admin/avis/**", "/api/admin/avis",
                                "/api/admin/sav/**", "/api/admin/sav", "/api/admin/messages-a-appeler", "/api/admin/messages-a-appeler/**",
                                "/api/admin/blocages-telephone/**",
                                "/api/admin/blocages-telephone", "/api/admin/rendez-vous", "/api/admin/rendez-vous/**")
                        .hasAnyRole(ROLES_RELATION_CLIENT)
                        // Comptes de l'équipe et journal des actions : super-administrateur seulement (ADR 0009 §6)
                        .requestMatchers("/api/admin/utilisateurs/**", "/api/admin/utilisateurs", "/api/admin/journal/**",
                                "/api/admin/journal").hasRole(Role.SUPER_ADMIN.name())
                        // Retour client, écarts d'encaissement, liste et export des pièces comptables : administration
                        .requestMatchers(HttpMethod.GET, "/api/admin/factures", "/api/admin/factures/export.csv",
                                "/api/admin/ecarts-encaissement", "/api/admin/ecarts-encaissement/clotures",
                                "/api/admin/remises-client").hasAnyRole(ROLES_ADMINISTRATION)
                        .requestMatchers(HttpMethod.POST, "/api/admin/commandes/*/retour-client",
                                "/api/admin/commandes/*/ecart/*", "/api/admin/remises-client/*/marquer-remis")
                        .hasAnyRole(ROLES_ADMINISTRATION)
                        // Compétences, zones et absences des techniciens : lecture par la relation client, écriture par
                        // l'administration
                        .requestMatchers(HttpMethod.GET, "/api/admin/techniciens").hasAnyRole(ROLES_RELATION_CLIENT)
                        .requestMatchers(HttpMethod.PUT, "/api/admin/techniciens/**").hasAnyRole(ROLES_ADMINISTRATION)
                        .requestMatchers(HttpMethod.POST, "/api/admin/techniciens/**").hasAnyRole(ROLES_ADMINISTRATION)
                        .requestMatchers(HttpMethod.DELETE, "/api/admin/techniciens/**").hasAnyRole(ROLES_ADMINISTRATION)
                        // Un avoir est une pièce comptable : réservé à l'administration
                        .requestMatchers(HttpMethod.POST, "/api/admin/factures/*/avoirs")
                        .hasAnyRole(ROLES_ADMINISTRATION)
                        // Retrait, suppression, création de variante (prix obligatoire), publication groupée : administration seulement
                        .requestMatchers(HttpMethod.DELETE, "/api/admin/produits/*").hasAnyRole(ROLES_ADMINISTRATION)
                        .requestMatchers(HttpMethod.POST, "/api/admin/produits/*/retirer", "/api/admin/produits/*/variantes",
                                "/api/admin/produits/publication-groupee", "/api/admin/produits/publication-groupee/apercu")
                        .hasAnyRole(ROLES_ADMINISTRATION)
                        .requestMatchers(HttpMethod.GET, "/api/admin/produits/*/remplacants", "/api/admin/produits/*/retrait/apercu")
                        .hasAnyRole(ROLES_ADMINISTRATION)
                        // Structure du catalogue (catégories, marques, caractéristiques) et collections : administration seulement
                        .requestMatchers("/api/admin/categories", "/api/admin/categories/**", "/api/admin/marques",
                                "/api/admin/marques/**", "/api/admin/definitions-caracteristiques",
                                "/api/admin/definitions-caracteristiques/**", "/api/admin/collections", "/api/admin/collections/**")
                        .hasAnyRole(ROLES_ADMINISTRATION)
                        // Stock : la gestion du stock reçoit, ajuste et inventorie (mobile, en entrepôt)
                        .requestMatchers("/api/admin/stock", "/api/admin/stock/**").hasAnyRole(ROLES_MEDIAS)
                        // Fiches produits et médias : la gestion du stock peut les corriger, pas le service client
                        .requestMatchers("/api/admin/produits", "/api/admin/produits/**", "/api/admin/medias/**")
                        .hasAnyRole(ROLES_MEDIAS)
                        // Devis : l'équipe commerciale ; l'argent et les réglages, l'administration
                        .requestMatchers(HttpMethod.POST, "/api/admin/commandes/*/reglements", "/api/admin/visites/*/reglement")
                        .hasAnyRole(ROLES_ADMINISTRATION)
                        .requestMatchers(HttpMethod.PUT, "/api/admin/reglages-devis").hasAnyRole(ROLES_ADMINISTRATION)
                        // Paiement en plusieurs fois : réglages, éligibilité, versements et décisions de retard à l'administration
                        .requestMatchers(HttpMethod.PUT, "/api/admin/reglages-echeancier", "/api/admin/echeancier/**")
                        .hasAnyRole(ROLES_ADMINISTRATION)
                        .requestMatchers(HttpMethod.POST, "/api/admin/commandes/*/echeancier/**", "/api/admin/echeancier/**")
                        .hasAnyRole(ROLES_ADMINISTRATION)
                        .requestMatchers("/api/admin/reglages-echeancier", "/api/admin/echeancier/**",
                                "/api/admin/commandes/*/echeancier", "/api/admin/commandes/*/echeancier/**")
                        .hasAnyRole(ROLES_RELATION_CLIENT)
                        // Vente sur commande : la relation client suit la commande ; l'argent (réouverture après un
                        // paiement tardif, annulation avec remboursement) revient à l'administration
                        .requestMatchers(HttpMethod.POST, "/api/admin/commandes/*/sur-commande/reouverture",
                                "/api/admin/commandes/*/sur-commande/annulation-remboursement")
                        .hasAnyRole(ROLES_ADMINISTRATION)
                        // Prix d'achat et fournisseur : administration seulement (la liste, toute l'équipe)
                        .requestMatchers(HttpMethod.PUT, "/api/admin/sur-commande/lignes/*/achat").hasAnyRole(ROLES_ADMINISTRATION)
                        .requestMatchers("/api/admin/commandes/*/sur-commande", "/api/admin/commandes/*/sur-commande/**")
                        .hasAnyRole(ROLES_RELATION_CLIENT)
                        .requestMatchers("/api/admin/devis", "/api/admin/devis/**", "/api/admin/demandes-devis",
                                "/api/admin/demandes-devis/**", "/api/admin/visites/**", "/api/admin/reglages-devis",
                                "/api/admin/commandes/*/reglements", "/api/admin/commandes/*/reservation-stock")
                        .hasAnyRole(ROLES_RELATION_CLIENT)
                        .requestMatchers("/api/admin/**").hasAnyRole(ROLES_INTERNES)
                        .requestMatchers("/api/technicien/**").hasRole(Role.TECHNICIEN.name())
                        .requestMatchers("/api/compte/**").authenticated()
                        .requestMatchers("/api/**", "/error").permitAll()
                        // Référencement (ADR 0007) : lus par les moteurs de recherche
                        .requestMatchers("/robots.txt", "/sitemap.xml", "/sitemap-*.xml").permitAll()
                        // Flux produits lus par Merchant Center et Meta (ADR 0011) : 404 tant que FLUX_ACTIFS est faux
                        .requestMatchers("/flux/google-merchant.xml", "/flux/meta-catalogue.xml").permitAll()
                        .requestMatchers("/actuator/health/**").permitAll()
                        .requestMatchers(ROUTES_DOCUMENTATION).permitAll()
                        .anyRequest().denyAll())
                .build();
    }

    /** Revendication « roles » du JWT → autorités ROLE_CLIENT, ROLE_ADMIN… ; principal = sub (identifiant). */
    static JwtAuthenticationConverter convertisseurJwt() {
        JwtGrantedAuthoritiesConverter roles = new JwtGrantedAuthoritiesConverter();
        roles.setAuthoritiesClaimName(JetonAccesService.REVENDICATION_ROLES);
        roles.setAuthorityPrefix("ROLE_");
        JwtAuthenticationConverter convertisseur = new JwtAuthenticationConverter();
        convertisseur.setJwtGrantedAuthoritiesConverter(roles);
        return convertisseur;
    }

    /** Origines acceptées par la vérification CSRF : l'URL du site et les origines CORS. */
    static List<String> originesDuSite(ProprietesBoutique proprietes) {
        List<String> origines = new ArrayList<>(proprietes.corsOrigines());
        origines.add(proprietes.urlSite());
        return origines;
    }

    @Bean
    CorsConfigurationSource sourceConfigurationCors(ProprietesBoutique proprietes) {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(proprietes.corsOrigines());
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("Authorization", "Content-Type", "Accept", "X-Requested-With"));
        configuration.setAllowCredentials(true);
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", configuration);
        return source;
    }
}
