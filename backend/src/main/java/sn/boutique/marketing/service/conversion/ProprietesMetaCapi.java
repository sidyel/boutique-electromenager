package sn.boutique.marketing.service.conversion;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * API Conversions de Meta ({@code boutique.meta-capi}). L'identifiant du pixel n'est pas ici : c'est celui des
 * paramètres du site, le même que le navigateur (condition du dédoublonnage).
 *
 * @param jetonAcces      jeton généré dans le Gestionnaire d'événements (variable META_CAPI_JETON_ACCES) ; vide :
 *                        rien n'est envoyé
 * @param codeTest        code de l'outil « Événements de test » (META_CAPI_CODE_TEST) ; à laisser vide en production
 * @param versionGraph    version de l'API Graph (META_GRAPH_VERSION)
 * @param urlBase         adresse de l'API Graph
 * @param delaiConnexion  attente maximale à la connexion
 * @param delaiLecture    attente maximale de la réponse
 */
@ConfigurationProperties(prefix = "boutique.meta-capi")
public record ProprietesMetaCapi(
        @DefaultValue("") String jetonAcces,
        @DefaultValue("") String codeTest,
        @DefaultValue("v27.0") String versionGraph,
        @DefaultValue("https://graph.facebook.com") String urlBase,
        @DefaultValue("3s") Duration delaiConnexion,
        @DefaultValue("5s") Duration delaiLecture) {

    public boolean jetonPresent() {
        return !jetonAcces.isBlank();
    }

    /** Ne montre jamais le jeton, même dans un journal de démarrage. */
    @Override
    public String toString() {
        return "ProprietesMetaCapi[jetonAcces=" + (jetonPresent() ? "défini" : "absent") + ", codeTest="
                + (codeTest.isBlank() ? "absent" : "défini") + ", versionGraph=" + versionGraph + "]";
    }
}
