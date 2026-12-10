package sn.boutique.authentification.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import sn.boutique.noyau.config.ProprietesBoutique;
import sn.boutique.noyau.limitation.VerificationLimitationDebit;

/**
 * Un secret TOTP fixe de démonstration ({@code DEMO_ADMIN_TOTP_SECRET}, {@code DEMO_TECHNICIEN_TOTP_SECRET}) rend le second facteur prévisible : il ne sert
 * qu'à la CI de performance et aux captures. <strong>Le démarrage échoue</strong> s'il est défini sur un environnement de
 * production (indexation autorisée, ou profil {@code prod} sans le profil {@code demo}) : même règle que la limitation du
 * débit (ADR 0009 §10).
 */
@Slf4j
@Component
public class VerificationSecretTotpDemo {

    public VerificationSecretTotpDemo(ProprietesSecondFacteur proprietes, ProprietesBoutique boutique, Environment environnement) {
        if (!proprietes.secretFixeDemoDefini() && !proprietes.secretFixeDemoTechnicienDefini()) {
            return;
        }
        String variable = proprietes.secretFixeDemoDefini() ? "DEMO_ADMIN_TOTP_SECRET" : "DEMO_TECHNICIEN_TOTP_SECRET";
        if (VerificationLimitationDebit.miseEnProduction(boutique, environnement)) {
            throw new IllegalStateException(variable + " est défini sur un environnement de production (indexation "
                    + "autorisée, ou profil prod sans demo). Ce secret fixe rend la double authentification prévisible : "
                    + "retirez-le.");
        }
        log.warn("""

                ==========================================================================================
                AVERTISSEMENT : {} est défini. Le second facteur d'un compte de démonstration est PRÉVISIBLE.
                Acceptable pour la CI de performance et le développement uniquement ; le démarrage est refusé en
                production.
                ==========================================================================================""", variable);
    }
}
