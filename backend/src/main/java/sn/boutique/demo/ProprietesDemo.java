package sn.boutique.demo;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration du profil « demo » (voir application-demo.yml).
 *
 * @param adminEmail       e-mail du compte SUPER_ADMIN de démonstration
 * @param adminMotDePasse  son mot de passe (variable DEMO_ADMIN_MOT_DE_PASSE) ; vide = pas de compte admin
 * @param technicienEmail  e-mail du compte technicien de démonstration (parcours d'installation et planning)
 * @param technicienMotDePasse son mot de passe (variable DEMO_TECHNICIEN_MOT_DE_PASSE) ; vide = pas de technicien
 * @param clientEmail      e-mail du compte client de démonstration (mesures Lighthouse connectées, captures)
 * @param clientMotDePasse son mot de passe (variable DEMO_CLIENT_MOT_DE_PASSE) ; vide = pas de compte client
 * @param idGoogleTagManager identifiant GTM FACTICE (DEMO_ID_GTM) : mesure du coût réel des scripts de suivi en CI ; vide = aucun
 * @param idPixelMeta        identifiant FACTICE du pixel Meta (DEMO_ID_PIXEL_META) ; vide = aucun
 */
@ConfigurationProperties(prefix = "boutique.demo")
public record ProprietesDemo(String adminEmail, String adminMotDePasse, String clientEmail, String clientMotDePasse,
                             String idGoogleTagManager, String idPixelMeta, String technicienEmail,
                             String technicienMotDePasse) {
}
