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

    public NotificationsSav(DemandeSavDepot depot, EmailService emailService, NotificationClient notificationClient,
                            ProprietesEmail proprietesEmail, PlatformTransactionManager gestionnaire) {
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
