package sn.boutique.echeancier;

import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import sn.boutique.noyau.alerte.AlerteAdminService;
import sn.boutique.noyau.email.EmailService;
import sn.boutique.noyau.format.FormatFcfa;

/** E-mails du paiement en plusieurs fois : reçu d'un versement, rappels avant l'échéance, jour de l'échéance. */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationsEcheancier {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.FRENCH);

    private final JdbcClient jdbc;
    private final EmailService emails;
    private final AlerteAdminService alertes;
    private final LienEcheancier liens;

    /** Un versement vient d'être reçu : le client a son reçu et le détail de ce qui reste. */
    @Async
    @TransactionalEventListener
    void surVersement(EcheancierService.VersementRecu evenement) {
        jdbc.sql("""
                        select c.id, c.numero, c.nom_client, c.email_client, c.total,
                               (select coalesce(sum(e.montant), 0) from echeance_commande e where e.commande_id = c.id and e.statut = 'PAYEE')
                          from commande c where c.id = :i and c.mode_paiement in ('ACOMPTE_SOLDE', 'ECHELONNE')
                        """)
                .param("i", evenement.commandeId())
                .query((rs, i) -> {
                    if (rs.getString(4) == null) {
                        return 0;
                    }
                    long reste = Math.max(0, rs.getLong(5) - rs.getLong(6));
                    String message = "Nous avons bien reçu votre versement de %s. %s".formatted(
                            FormatFcfa.formater(evenement.montant()), reste == 0
                                    ? "Votre commande est entièrement réglée : merci."
                                    : "Il vous reste %s à régler.".formatted(FormatFcfa.formater(reste)));
                    envoyer(rs.getString(4), "Versement reçu : commande " + rs.getString(2), variables(rs.getString(3), message,
                            rs.getString(2), liens.url(rs.getLong(1)), "Voir mes versements et mon reçu"));
                    return 0;
                }).list();
    }

    /**
     * Rappel d'un versement à venir ou dû aujourd'hui.
     *
     * @return faux si le client n'a pas d'adresse e-mail : l'équipe doit alors l'appeler
     */
    boolean rappeler(long commandeId, String numero, String nom, String email, int rang, long montant,
                     java.time.LocalDate date, boolean jourJ) {
        if (email == null) {
            alertes.signaler("Versement à rappeler par téléphone : commande " + numero,
                    "Le versement n°%d de %s est attendu %s ; le client n'a pas d'adresse e-mail.".formatted(rang,
                            FormatFcfa.formater(montant), jourJ ? "aujourd'hui" : "le " + DATE.format(date)));
            return false;
        }
        String message = jourJ
                ? "Votre versement n°%d de %s est attendu aujourd'hui.".formatted(rang, FormatFcfa.formater(montant))
                : "Votre versement n°%d de %s est attendu le %s.".formatted(rang, FormatFcfa.formater(montant), DATE.format(date));
        return envoyer(email, (jourJ ? "Versement attendu aujourd'hui" : "Versement à venir") + " : commande " + numero,
                variables(nom, message, numero, liens.url(commandeId), "Payer ce versement"));
    }

    private static Map<String, Object> variables(String nom, String message, String numero, String lien, String bouton) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("prenom", nom == null || nom.isBlank() ? "" : nom.strip().split("\\s+")[0]);
        variables.put("message", message);
        variables.put("numero", numero);
        variables.put("lien", lien);
        variables.put("libelleBouton", bouton);
        return variables;
    }

    private boolean envoyer(String destinataire, String objet, Map<String, Object> variables) {
        try {
            return emails.envoyer(destinataire, objet, "echeancier-message", variables);
        } catch (RuntimeException e) {
            log.error("E-mail d'échéancier non envoyé", e);
            return false;
        }
    }
}
