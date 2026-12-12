package sn.boutique.relationclient.service;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import sn.boutique.apresvente.depot.DemandeSavDepot;
import sn.boutique.commande.modele.Commande;
import sn.boutique.noyau.email.EmailService;
import sn.boutique.noyau.email.ProprietesEmail;
import sn.boutique.noyau.notification.NotificationClient;

/**
 * Prévient le client quand la boutique répond à sa demande d'après-vente : e-mail s'il en a donné un, sinon message court
 * (WhatsApp/SMS) via {@link NotificationClient}. Seule la réponse visible est envoyée : <strong>jamais une note interne</strong>
 * (le service n'est appelé que pour les réponses visibles). Un échec d'envoi est journalisé et ne remet rien en cause.
 */
@Slf4j
@Component
public class NotificationsSav {

    /** Longueur maximale de la réponse recopiée dans un message court. */
    static final int LONGUEUR_MESSAGE_COURT = 280;

    /** Réponse visible enregistrée : publiée après la validation de la transaction. */
    public record ReponseSavPubliee(long demandeId, String contenu) {
    }

    private final DemandeSavDepot depot;
    private final EmailService emailService;
    private final NotificationClient notificationClient;
    private final ProprietesEmail proprietesEmail;
    private final TransactionTemplate transaction;
    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;

    public NotificationsSav(DemandeSavDepot depot, EmailService emailService, NotificationClient notificationClient,
                            ProprietesEmail proprietesEmail, PlatformTransactionManager gestionnaire,
                            org.springframework.jdbc.core.simple.JdbcClient jdbc) {
        this.jdbc = jdbc;
        this.depot = depot;
        this.emailService = emailService;
        this.notificationClient = notificationClient;
        this.proprietesEmail = proprietesEmail;
        this.transaction = new TransactionTemplate(gestionnaire);
        this.transaction.setReadOnly(true);
    }

    @Async
    @TransactionalEventListener
    void surReponse(ReponseSavPubliee evenement) {
        informer(evenement.demandeId(), evenement.contenu());
    }

    @Async
    @TransactionalEventListener
    void surStatut(sn.boutique.apresvente.service.StatutSavChange evenement) {
        informerDuStatut(evenement.demandeId(), evenement.statut());
    }

    @Async
    @TransactionalEventListener
    void surReception(sn.boutique.apresvente.service.SavClientService.DemandeRecue evenement) {
        informerDuStatut(evenement.demandeId(), sn.boutique.apresvente.modele.StatutSav.OUVERTE);
    }

    private record Etat(String numero, String nomClient, String email, String telephone, String objet, boolean payante, long montant,
                        String motifRefus, java.time.LocalDate date, String creneau, String technicien) {
    }

    /** Public pour les tests : prévient le client du nouveau statut de sa demande (e-mail, sinon message court). */
    public void informerDuStatut(long demandeId, sn.boutique.apresvente.modele.StatutSav statut) {
        Optional<Etat> etat = transaction.execute(t -> depot.findById(demandeId).map(d -> {
            Commande c = d.getCommande();
            var passage = jdbc.sql("""
                            select r.date_rdv, r.creneau, trim(u.prenom) from rendez_vous r left join utilisateur u on u.id = r.technicien_id
                             where r.demande_sav_id = :d and r.statut = 'PREVU'
                            """).param("d", demandeId)
                    .query((rs, i) -> new Object[]{rs.getDate(1).toLocalDate(), rs.getString(2), rs.getString(3)}).optional();
            return new Etat(c.getNumero(), c.getNomClient(), c.getEmailClient(), c.getTelephoneClient(), d.getObjet().name(),
                    d.isPayante(), d.getMontantEstime(), d.getMotifRefus(), passage.map(p -> (java.time.LocalDate) p[0]).orElse(null),
                    passage.map(p -> (String) p[1]).orElse(null), passage.map(p -> (String) p[2]).orElse(null));
        }));
        etat.ifPresent(e -> {
            String[] texte = texte(statut, e);
            try {
                if (e.email() != null && !e.email().isBlank()) {
                    Map<String, Object> variables = new HashMap<>();
                    variables.put("prenom", prenom(e.nomClient()));
                    variables.put("numero", e.numero());
                    variables.put("titre", texte[0]);
                    variables.put("message", texte[1]);
                    emailService.envoyer(e.email(), texte[0] + " : commande " + e.numero(), "sav-statut", variables);
                } else {
                    notificationClient.envoyer(e.telephone(), "%s : %s (commande %s). %s".formatted(proprietesEmail.nomSite(), texte[0],
                            e.numero(), abreger(texte[1])));
                }
            } catch (RuntimeException ex) {
                log.error("Statut SAV de la commande {} non envoyé au client", e.numero(), ex);
            }
        });
    }

    /** @return {titre, message} selon le statut */
    static String[] texte(sn.boutique.apresvente.modele.StatutSav statut, Etat e) {
        String prix = e.payante() ? (e.montant() > 0 ? "Cette intervention est payante : déplacement " + sn.boutique.noyau.format.FormatFcfa.formater(e.montant())
                + ", réglé au technicien sur place." : "Cette intervention est payante : le prix vous est confirmé par téléphone.")
                : "Cette intervention est couverte par la garantie : elle est gratuite.";
        return switch (statut) {
            case OUVERTE -> new String[]{"Nous avons bien reçu votre demande d'après-vente",
                    "Nous la traitons et revenons vers vous rapidement pour fixer une intervention si nécessaire.\n" + prix};
            case PLANIFIEE -> new String[]{"Votre intervention d'après-vente est planifiée",
                    "Un technicien passera le " + (e.date() == null ? "" : e.date().format(java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", java.util.Locale.FRENCH)))
                            + ("MATIN".equals(e.creneau()) ? " le matin" : " l'après-midi") + (e.technicien() == null ? "" : " (" + e.technicien() + ")")
                            + ".\nMerci d'être joignable et de prévoir l'accès à l'appareil.\n" + prix};
            case EN_COURS -> new String[]{"Votre demande d'après-vente est en cours",
                    "Notre technicien est en route ou sur place pour traiter votre demande."};
            case EN_ATTENTE_CLIENT -> new String[]{"Nous attendons votre retour", "Merci de répondre à notre dernier message pour que nous puissions avancer."};
            case RESOLUE -> new String[]{"Votre demande d'après-vente est résolue",
                    "Merci de votre confiance. Si le problème revient, ouvrez une nouvelle demande depuis votre compte."};
            case REFUSEE -> new String[]{"Votre demande d'après-vente ne peut pas être acceptée",
                    "Motif : " + (e.motifRefus() == null ? "voir avec notre service client" : e.motifRefus())
                            + "\nSi vous pensez qu'il y a une erreur, appelez-nous en rappelant le numéro de commande."};
        };
    }

    /** Public pour les tests : envoie la réponse au client, par e-mail ou à défaut par message court. */
    public void informer(long demandeId, String contenu) {
        Optional<Destinataire> cible = transaction.execute(statut -> depot.findById(demandeId).map(d -> {
            Commande c = d.getCommande();
            return new Destinataire(c.getNumero(), c.getNomClient(), c.getEmailClient(), c.getTelephoneClient(), d.getMotif().name());
        }));
        cible.ifPresent(m -> {
            try {
                if (m.email() != null && !m.email().isBlank()) {
                    Map<String, Object> variables = new HashMap<>();
                    variables.put("prenom", prenom(m.nomClient()));
                    variables.put("numero", m.numero());
                    variables.put("reponse", contenu);
                    emailService.envoyer(m.email(), "Votre demande d'après-vente : commande " + m.numero(), "sav-reponse", variables);
                } else {
                    notificationClient.envoyer(m.telephone(), "%s : réponse à votre demande d'après-vente (commande %s) : %s"
                            .formatted(proprietesEmail.nomSite(), m.numero(), abreger(contenu)));
                }
            } catch (RuntimeException e) {
                log.error("Réponse SAV de la commande {} non envoyée au client", m.numero(), e);
            }
        });
    }

    static String abreger(String texte) {
        return texte.length() <= LONGUEUR_MESSAGE_COURT ? texte : texte.substring(0, LONGUEUR_MESSAGE_COURT - 1).stripTrailing() + "…";
    }

    private static String prenom(String nomComplet) {
        if (nomComplet == null || nomComplet.isBlank()) {
            return "";
        }
        return nomComplet.strip().split("\s+")[0];
    }

    private record Destinataire(String numero, String nomClient, String email, String telephone, String motif) {
    }
}
