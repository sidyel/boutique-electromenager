package sn.boutique.surcommande;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;
import sn.boutique.commande.depot.CommandeDepot;
import sn.boutique.commande.modele.Commande;
import sn.boutique.commande.modele.MotifAnnulation;
import sn.boutique.commande.service.GestionCommandeService;
import sn.boutique.commande.service.NotificationsCommande;
import sn.boutique.echeancier.LienEcheancier;
import sn.boutique.installation.service.LienRendezVous;
import sn.boutique.installation.service.RendezVousService;
import sn.boutique.noyau.alerte.AlerteAdminService;
import sn.boutique.noyau.email.EmailService;
import sn.boutique.noyau.format.FormatFcfa;
import sn.boutique.noyau.notification.NotificationClient;

/**
 * Messages de la vente sur commande, par les canaux déjà configurés (e-mail si le client en a donné un, message au
 * téléphone dans tous les cas) : demande d'acompte, date limite dépassée, annulation, arrivée des appareils.
 */
@Slf4j
@Component
public class NotificationsSurCommande {

    private static final DateTimeFormatter LIMITE = DateTimeFormatter.ofPattern("EEEE d MMMM 'à' H 'h' mm", Locale.FRENCH);

    private final CommandeDepot commandeDepot;
    private final SurCommandeService service;
    private final EmailService emails;
    private final NotificationClient sms;
    private final AlerteAdminService alertes;
    private final NotificationsCommande notifications;
    private final LienEcheancier liensVersements;
    private final LienRendezVous liensRendezVous;
    private final RendezVousService rendezVous;
    private final TransactionTemplate transaction;
    private final sn.boutique.noyau.email.ProprietesEmail proprietesEmail;

    public NotificationsSurCommande(CommandeDepot commandeDepot, SurCommandeService service,
                                    EmailService emails, NotificationClient sms, AlerteAdminService alertes,
                                    NotificationsCommande notifications, LienEcheancier liensVersements,
                                    LienRendezVous liensRendezVous, RendezVousService rendezVous,
                                    PlatformTransactionManager gestionnaire,
                                    sn.boutique.noyau.email.ProprietesEmail proprietesEmail) {
        this.proprietesEmail = proprietesEmail;
        this.commandeDepot = commandeDepot;
        this.service = service;
        this.emails = emails;
        this.sms = sms;
        this.alertes = alertes;
        this.notifications = notifications;
        this.liensVersements = liensVersements;
        this.liensRendezVous = liensRendezVous;
        this.rendezVous = rendezVous;
        this.transaction = new TransactionTemplate(gestionnaire);
    }

    static String limite(Instant instant) {
        return LIMITE.format(instant.atZone(SurCommandeService.DAKAR));
    }

    /** Texte de la demande d'acompte, repris tel quel par le bouton WhatsApp de l'administration. */
    static String texteDemande(String numero, long montant, boolean complet, Instant limite, int delaiJours,
                               String wave, String orangeMoney, boolean enLigne) {
        StringBuilder t = new StringBuilder("Bonne nouvelle : notre fournisseur confirme votre commande %s. ".formatted(numero))
                .append(complet ? "Pour la lancer, réglez " : "Pour la lancer, versez l'acompte de ")
                .append(FormatFcfa.formater(montant)).append(" avant le ").append(limite(limite)).append(".");
        if (wave != null || orangeMoney != null) {
            t.append(" Paiement par ");
            if (wave != null) {
                t.append("Wave au ").append(wave);
            }
            if (wave != null && orangeMoney != null) {
                t.append(" ou ");
            }
            if (orangeMoney != null) {
                t.append("Orange Money au ").append(orangeMoney);
            }
            t.append(", avec le numéro ").append(numero).append(" en référence");
            t.append(enLigne ? ", ou en ligne." : ".");
        } else if (enLigne) {
            t.append(" Paiement en ligne (Wave, Orange Money, carte).");
        }
        t.append(" Livraison environ ").append(delaiJours).append(" jours après votre versement.");
        return t.toString();
    }

    // ------------------------------------------------------------------ demande d'acompte

    @Async
    @TransactionalEventListener
    void surAcompteDemande(SurCommandeService.AcompteDemande evenement) {
        Optional<Message> message = transaction.execute(s -> commandeDepot.findById(evenement.commandeId()).map(c -> {
            var e = service.etat(c);
            String texte = texteDemande(c.getNumero(), e.premierVersement(), e.paiementComplet(), e.acompteLimiteLe(),
                    e.delaiJours(), e.numeroWave(), e.numeroOrangeMoney(), e.paiementEnLigne());
            return new Message(c.getNumero(), c.getNomClient(), c.getEmailClient(), c.getTelephoneClient(), texte,
                    e.paiementEnLigne() ? liensVersements.url(c.getId()) : null,
                    e.paiementComplet() ? "Payer en ligne" : "Payer l'acompte en ligne");
        }));
        message.ifPresent(m -> envoyer(m, (m.email() == null ? "" : "Acompte à verser : ") + "commande " + m.numero()));
    }

    // ------------------------------------------------------------------ date limite dépassée

    @Async
    @TransactionalEventListener
    void surLimiteDepassee(SurCommandeService.LimiteDepassee evenement) {
        Optional<Message> message = transaction.execute(s -> commandeDepot.findById(evenement.commandeId()).map(c -> {
            String annulation = c.getExpireLe() == null ? "" : " Sans nouvelles de vous, elle sera annulée le %s."
                    .formatted(limite(c.getExpireLe()));
            String texte = ("Le délai pour verser l'acompte de votre commande %s est dépassé. Si vous avez déjà payé, "
                    + "indiquez-le depuis votre page de suivi (« J'ai payé ») ou répondez à ce message.%s")
                    .formatted(c.getNumero(), annulation);
            alertes.signaler("Acompte non reçu : commande " + c.getNumero(),
                    ("La date limite de l'acompte de la commande %s est passée. Appelez le client (%s). "
                            + "Annulation automatique le %s, sauf si vous marquez « Paiement à vérifier ».")
                            .formatted(c.getNumero(), c.getTelephoneClient(),
                                    c.getExpireLe() == null ? "(suspendue)" : limite(c.getExpireLe())));
            return new Message(c.getNumero(), c.getNomClient(), c.getEmailClient(), c.getTelephoneClient(), texte,
                    null, null);
        }));
        message.ifPresent(m -> envoyer(m, "Acompte en attente : commande " + m.numero()));
    }

    // ------------------------------------------------------------------ annulation

    /**
     * Annulation d'une commande sur commande : le client est toujours prévenu (le message d'annulation habituel ne part
     * que pour le paiement à la livraison), sauf s'il l'a demandée lui-même.
     */
    @Async
    @TransactionalEventListener
    void surCommandeAnnulee(GestionCommandeService.CommandeAnnulee evenement) {
        if (evenement.motif() == MotifAnnulation.CLIENT_A_ANNULE) {
            return;
        }
        Boolean surCommande = transaction.execute(s -> commandeDepot.findById(evenement.commandeId())
                .map(Commande::estSurCommande).orElse(false));
        if (!Boolean.TRUE.equals(surCommande)) {
            return;
        }
        String motif = evenement.precision() == null ? evenement.motif().libelle() : evenement.precision();
        String detail = "Votre commande est annulée. Motif : " + motif + ".";
        if (evenement.motif() == MotifAnnulation.RUPTURE) {
            detail += " Nous pouvons vous proposer un modèle équivalent : demandez-nous un devis sur le site ou répondez à ce message.";
        }
        notifications.informerStatut(evenement.commandeId(), "annulée", detail, false);
    }

    // ------------------------------------------------------------------ arrivée

    @Async
    @TransactionalEventListener
    void surAppareilsArrives(SurCommandeService.AppareilsArrives evenement) {
        Optional<Message> message = transaction.execute(s -> commandeDepot.findById(evenement.commandeId()).map(c -> {
            boolean installation = rendezVous.trouver(c.getId())
                    .filter(r -> r.statut() != sn.boutique.installation.modele.StatutRendezVous.ANNULE).isPresent();
            String texte = installation
                    ? "Votre appareil est arrivé (commande %s). Choisissez dès maintenant la date d'installation.".formatted(c.getNumero())
                    : "Votre appareil est arrivé (commande %s). Nous vous appelons pour convenir de la livraison.".formatted(c.getNumero());
            return new Message(c.getNumero(), c.getNomClient(), c.getEmailClient(), c.getTelephoneClient(), texte,
                    installation ? liensRendezVous.url(c.getId()) : null, "Choisir ma date");
        }));
        message.ifPresent(m -> envoyer(m, "Votre appareil est arrivé : commande " + m.numero()));
    }

    // ------------------------------------------------------------------ envoi

    private record Message(String numero, String nom, String email, String telephone, String texte, String lien,
                           String libelleBouton) {
    }

    private void envoyer(Message m, String objet) {
        if (m.email() != null) {
            Map<String, Object> variables = new HashMap<>();
            variables.put("prenom", m.nom() == null || m.nom().isBlank() ? "" : m.nom().strip().split("\\s+")[0]);
            variables.put("message", m.texte());
            variables.put("numero", m.numero());
            variables.put("lien", m.lien());
            variables.put("libelleBouton", m.libelleBouton());
            try {
                emails.envoyer(m.email(), objet, "echeancier-message", variables);
            } catch (RuntimeException e) {
                log.error("E-mail de la commande sur commande {} non envoyé", m.numero(), e);
            }
        }
        try {
            String nomSite = proprietesEmail.nomSite();
            sms.envoyer(m.telephone(), (nomSite == null ? "" : nomSite + " : ") + m.texte()
                    + (m.lien() == null ? "" : " " + m.lien()));
        } catch (RuntimeException e) {
            log.error("Message de la commande sur commande {} non envoyé", m.numero(), e);
        }
    }
}
