package sn.boutique.authentification.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Interrupteur des contrôles de connexion de l'équipe ({@code boutique.second-facteur.actif}, vrai par défaut).
 * <p>
 * Faux, pour des essais <strong>sur son propre poste seulement</strong> (ADR 0009 § 9) : les comptes internes se
 * connectent avec l'e-mail et le mot de passe, sans code ni enrôlement, et les actions marquées
 * {@code @ReauthentificationRequise} ne demandent plus de code. Le mot de passe, les rôles et le journal restent
 * exigés. Les sessions ouvertes ainsi sont marquées et refusées dès que les contrôles sont remis. Le démarrage est
 * refusé hors d'un poste local ({@link VerificationControlesConnexion}).
 */
@Component
public class ControlesConnexion {

    private final boolean actifs;

    public ControlesConnexion(@Value("${boutique.second-facteur.actif:true}") boolean actifs) {
        this.actifs = actifs;
    }

    /** Vrai (cas normal) : code TOTP à la connexion de l'équipe et pour les actions sensibles. */
    public boolean actifs() {
        return actifs;
    }
}
