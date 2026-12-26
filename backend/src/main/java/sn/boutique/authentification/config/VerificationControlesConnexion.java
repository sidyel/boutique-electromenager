package sn.boutique.authentification.config;

import java.net.URI;
import java.util.Set;

import lombok.extern.slf4j.Slf4j;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import sn.boutique.noyau.config.ProprietesBoutique;
import sn.boutique.noyau.limitation.VerificationLimitationDebit;

/**
 * <strong>Le démarrage échoue</strong> quand les contrôles de connexion sont coupés
 * ({@code boutique.second-facteur.actif=false}) ailleurs que sur un poste local : indexation autorisée, profil
 * {@code prod} sans {@code demo}, ou URL du site dont l'hôte n'est pas exactement {@code localhost},
 * {@code 127.0.0.1} ou {@code ::1}. La dernière condition est indispensable : la préproduction tourne avec
 * {@code prod,demo} et serait joignable depuis Internet. Voir ADR 0009 § 9.
 */
@Slf4j
@Component
public class VerificationControlesConnexion {

    static final Set<String> HOTES_LOCAUX = Set.of("localhost", "127.0.0.1", "::1", "[::1]");

    public VerificationControlesConnexion(ControlesConnexion controles, ProprietesBoutique boutique,
                                          Environment environnement) {
        verifier(controles.actifs(), boutique, environnement);
        if (!controles.actifs()) {
            log.warn("""

                    ==========================================================================================
                    AVERTISSEMENT : les CONTRÔLES DE CONNEXION de l'équipe sont DÉSACTIVÉS
                    (boutique.second-facteur.actif=false) : ni code à la connexion, ni code pour les actions
                    sensibles. Essais en local seulement ({}). Pour les remettre : relancer sans
                    infra/docker-compose.essais-local.yml ; les sessions ouvertes sans code seront refusées.
                    ==========================================================================================""",
                    boutique.urlSite());
        }
    }

    static void verifier(boolean actifs, ProprietesBoutique boutique, Environment environnement) {
        if (actifs) {
            return;
        }
        if (VerificationLimitationDebit.miseEnProduction(boutique, environnement)) {
            throw new IllegalStateException("Contrôles de connexion désactivés (boutique.second-facteur.actif=false) sur "
                    + "un environnement de production (indexation autorisée, ou profil prod sans demo). Remettez-les.");
        }
        if (!hoteLocal(boutique.urlSite())) {
            throw new IllegalStateException("Contrôles de connexion désactivés (boutique.second-facteur.actif=false) "
                    + "alors que l'URL du site (" + boutique.urlSite() + ") n'est pas localhost, 127.0.0.1 ou ::1 : "
                    + "essais sur son propre poste seulement. Remettez-les.");
        }
    }

    /** Hôte exact de l'URL ; une adresse absente ou illisible n'est pas locale. */
    static boolean hoteLocal(String url) {
        if (url == null || url.isBlank()) {
            return false;
        }
        try {
            URI uri = new URI(url.strip());
            String hote = uri.getHost();
            String schema = uri.getScheme();
            return hote != null && ("http".equalsIgnoreCase(schema) || "https".equalsIgnoreCase(schema))
                    && HOTES_LOCAUX.contains(hote.toLowerCase(java.util.Locale.ROOT));
        } catch (java.net.URISyntaxException e) {
            return false;
        }
    }
}
