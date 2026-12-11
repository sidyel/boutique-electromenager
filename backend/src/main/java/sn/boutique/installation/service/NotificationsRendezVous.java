package sn.boutique.installation.service;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;
import sn.boutique.commande.depot.CommandeDepot;
import sn.boutique.commande.modele.Commande;
import sn.boutique.contenu.depot.ParametresSiteDepot;
import sn.boutique.contenu.modele.ParametresSite;
import sn.boutique.installation.modele.Creneau;
import sn.boutique.noyau.email.EmailService;

/**
 * E-mails des rendez-vous : prise, déplacement, annulation, rappel de la veille et relance sans rendez-vous. Pas de SMS
 * ni de WhatsApp automatique : sans e-mail (ou si l'envoi échoue), l'équipe appelle (liste « à appeler »).
 */
@Slf4j
@Component
public class NotificationsRendezVous {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.FRENCH);

    private final CommandeDepot commandeDepot;
    private final ParametresSiteDepot parametresDepot;
    private final RendezVousService rendezVous;
    private final LienRendezVous liens;
    private final EmailService emails;
    private final TransactionTemplate transaction;

    public NotificationsRendezVous(CommandeDepot commandeDepot, ParametresSiteDepot parametresDepot, RendezVousService rendezVous,
                                   LienRendezVous liens, EmailService emails, PlatformTransactionManager gestionnaire) {
        this.commandeDepot = commandeDepot;
        this.parametresDepot = parametresDepot;
        this.rendezVous = rendezVous;
        this.liens = liens;
        this.emails = emails;
        this.transaction = new TransactionTemplate(gestionnaire);
    }

    public static String texte(LocalDate date, Creneau creneau, int duree) {
        if (duree > 2) {
            return "à partir du " + DATE.format(date) + ", " + (duree + 1) / 2 + " jours (de 8 h à 18 h)";
        }
        return DATE.format(date) + (duree > 1 ? ", toute la journée (de 8 h à 18 h)" : ", " + creneau.libelle());
    }

    @Async
    @TransactionalEventListener
    void surModification(RendezVousService.RendezVousModifie evenement) {
        switch (evenement.nature()) {
            case FIXE -> envoyer(evenement.commandeId(), "rendez-vous", "Votre rendez-vous d'installation",
                    "Votre rendez-vous d'installation est prévu.");
            case DEPLACE -> envoyer(evenement.commandeId(), "rendez-vous", "Rendez-vous d'installation déplacé",
                    "Votre rendez-vous d'installation a été déplacé. Voici la nouvelle date.");
            case ANNULE -> envoyer(evenement.commandeId(), "rendez-vous", "Rendez-vous d'installation annulé",
                    "Votre rendez-vous d'installation est annulé. Vous pouvez en choisir un autre.");
        }
    }

    /** @return vrai si l'e-mail est parti ; faux sans adresse ou après un échec d'envoi */
    public boolean rappeler(long commandeId) {
        return envoyer(commandeId, "rendez-vous-rappel", "Rappel : installation demain", "Nos techniciens viennent demain.");
    }

    public boolean relancer(long commandeId) {
        return envoyer(commandeId, "rendez-vous-relance", "Choisissez la date de votre installation",
                "Votre appareil est livré : il reste à choisir la date de son installation.");
    }

    private boolean envoyer(long commandeId, String modele, String objet, String message) {
        record Envoi(String email, String objet, Map<String, Object> variables) {
        }
        Envoi envoi = transaction.execute(statut -> {
            Commande c = commandeDepot.findById(commandeId).orElse(null);
            if (c == null || c.getEmailClient() == null) {
                return null;
            }
            Map<String, Object> variables = new HashMap<>();
            String nom = c.getNomClient() == null ? "" : c.getNomClient().strip();
            variables.put("prenom", nom.isEmpty() ? "" : nom.split("\\s+")[0]);
            variables.put("numero", c.getNumero());
            variables.put("message", message);
            variables.put("rendezVous", rendezVous.trouver(commandeId).filter(e -> e.date() != null)
                    .map(e -> texte(e.date(), e.creneau(), e.duree())).orElse(null));
            var adresse = c.getAdresseLivraison();
            variables.put("adresse", adresse == null ? null : String.join(", ", java.util.stream.Stream
                    .of(adresse.getAdresseLigne(), adresse.getQuartier(), adresse.getVille(), adresse.getPointDeRepere())
                    .filter(v -> v != null && !v.isBlank()).toList()));
            variables.put("lien", liens.url(commandeId));
            String telephone = parametresDepot.findById(ParametresSite.ID_UNIQUE).map(ParametresSite::getTelephone).orElse(null);
            variables.put("telephone", telephone);
            variables.put("telephoneAffiche", telephone == null ? null
                    : telephone.replaceFirst("^\\+221(\\d{2})(\\d{3})(\\d{2})(\\d{2})$", "$1 $2 $3 $4"));
            return new Envoi(c.getEmailClient(), objet + " : commande " + c.getNumero(), variables);
        });
        if (envoi == null) {
            return false;
        }
        try {
            return emails.envoyer(envoi.email(), envoi.objet(), modele, envoi.variables());
        } catch (RuntimeException e) {
            log.error("E-mail de rendez-vous ({}) non envoyé pour la commande {}", modele, commandeId, e);
            return false;
        }
    }
}
