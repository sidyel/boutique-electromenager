package sn.boutique.administration.utilisateur;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.HexFormat;
import java.util.Map;
import java.util.regex.Pattern;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.authentification.config.ProprietesSecondFacteur;
import sn.boutique.authentification.depot.JetonReinitialisationMotDePasseDepot;
import sn.boutique.authentification.modele.JetonReinitialisationMotDePasse;
import sn.boutique.authentification.securite.GenerateurJetons;
import sn.boutique.authentification.service.EmailsCompteService;
import sn.boutique.compte.depot.UtilisateurDepot;
import sn.boutique.compte.modele.Role;
import sn.boutique.compte.modele.Utilisateur;
import sn.boutique.noyau.config.ProprietesBoutique;
import sn.boutique.noyau.email.EmailService;
import sn.boutique.noyau.erreur.RegleMetierException;

/**
 * Premier {@code SUPER_ADMIN} d'une installation, créé par la commande serveur {@code premier-admin} seulement : aucune
 * route HTTP n'appelle ce service.
 * <ul>
 *   <li>refusé dès qu'un SUPER_ADMIN existe, actif ou non ;</li>
 *   <li>aucun mot de passe : un lien d'invitation part par e-mail ; il n'est ni renvoyé ni journalisé ;</li>
 *   <li>à la première connexion, second facteur et codes de secours sont exigés comme pour tout compte de l'équipe ;</li>
 *   <li>si l'e-mail ne part pas, rien n'est créé et la commande peut être relancée.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class PremierSuperAdminService {

    public static final String ACTION = "PREMIER_SUPER_ADMIN_CREE";
    private static final Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");
    private static final SecureRandom ALEATOIRE = new SecureRandom();

    private final UtilisateurDepot utilisateurs;
    private final JetonReinitialisationMotDePasseDepot jetons;
    private final JournalAdministration journal;
    private final EmailService emails;
    private final ProprietesBoutique boutique;
    private final ProprietesSecondFacteur secondFacteur;
    private final JdbcClient jdbc;
    private final Clock horloge;

    /** @param emailMasque adresse partiellement masquée, seule affichée */
    public record Resultat(Long utilisateurId, String emailMasque, String validite) {
    }

    @Transactional
    public Resultat creer(String email, String prenom, String nom) {
        String adresse = Utilisateur.normaliserEmail(email);
        if (adresse == null || adresse.length() > 254 || !EMAIL.matcher(adresse).matches()) {
            throw new RegleMetierException("EMAIL_INVALIDE", "Adresse e-mail invalide.");
        }
        exigerTexte(prenom, "Prénom");
        exigerTexte(nom, "Nom");
        // Deux commandes lancées en même temps : la seconde attend la fin de la première, puis est refusée
        jdbc.sql("select pg_advisory_xact_lock(hashtext('premier-super-admin'))").query((ligne, numero) -> 0).list();
        if (utilisateurs.existsByRole(Role.SUPER_ADMIN)) {
            throw new RegleMetierException("SUPER_ADMIN_EXISTANT",
                    "Un super-administrateur existe déjà : les autres comptes s'invitent depuis l'administration.");
        }
        if (utilisateurs.emailExiste(adresse)) {
            throw new RegleMetierException("EMAIL_DEJA_UTILISE", "Un compte existe déjà avec cette adresse e-mail.");
        }
        byte[] octets = new byte[24];
        ALEATOIRE.nextBytes(octets);
        Utilisateur compte = new Utilisateur(adresse, Utilisateur.PREFIXE_INVITATION + HexFormat.of().formatHex(octets),
                prenom.strip(), nom.strip());
        compte.setRole(Role.SUPER_ADMIN);
        compte.setEmailVerifie(true);
        utilisateurs.saveAndFlush(compte);
        String jeton = GenerateurJetons.generer();
        jetons.save(new JetonReinitialisationMotDePasse(compte, GenerateurJetons.empreinte(jeton),
                horloge.instant().plus(secondFacteur.dureeInvitation())));
        journal.enregistrer(ACTION, "Utilisateur", compte.getId(), null, Map.of("role", Role.SUPER_ADMIN.name()),
                "commande exécutée sur le serveur");

        String validite = EmailsCompteService.enClair(secondFacteur.dureeInvitation());
        boolean envoye = emails.envoyer(adresse, "Votre accès à l'administration de la boutique", "invitation-equipe",
                Map.of("prenom", compte.getPrenom(), "role", "Super-administrateur",
                        "lien", boutique.urlSiteSansBarre() + EnvoiEmailsAdministration.CHEMIN_INVITATION + jeton,
                        "validite", validite));
        if (!envoye) {
            // Annule tout : sans le lien, ce compte bloquerait la commande sans que personne puisse s'y connecter
            throw new RegleMetierException("EMAIL_NON_ENVOYE",
                    "L'e-mail d'invitation n'a pas pu être envoyé : aucun compte n'a été créé. Vérifiez les réglages SMTP.");
        }
        return new Resultat(compte.getId(), masquer(adresse), validite);
    }

    static String masquer(String adresse) {
        int arobase = adresse.indexOf('@');
        return adresse.charAt(0) + "***" + adresse.substring(arobase);
    }

    private static void exigerTexte(String valeur, String champ) {
        if (valeur == null || valeur.isBlank() || valeur.strip().length() > 80) {
            throw new RegleMetierException("CHAMP_INVALIDE", champ + " obligatoire (80 caractères au plus).");
        }
    }
}
