package sn.boutique.installation.service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;
import sn.boutique.commande.depot.CommandeDepot;
import sn.boutique.commande.modele.Commande;
import sn.boutique.commande.modele.TypeLigneCommande;
import sn.boutique.noyau.email.EmailService;
import sn.boutique.noyau.format.FormatFcfa;

/** E-mails d'une intervention : « le technicien est en route », puis le récapitulatif validé par le client. */
@Slf4j
@Component
public class NotificationsIntervention {

    private final CommandeDepot commandeDepot;
    private final JdbcClient jdbc;
    private final EmailService emails;
    private final TransactionTemplate transaction;

    public NotificationsIntervention(CommandeDepot commandeDepot, JdbcClient jdbc, EmailService emails,
                                     PlatformTransactionManager gestionnaire) {
        this.commandeDepot = commandeDepot;
        this.jdbc = jdbc;
        this.emails = emails;
        this.transaction = new TransactionTemplate(gestionnaire);
    }

    private record Envoi(String email, String objet, Map<String, Object> variables) {
    }

    @Async
    @TransactionalEventListener
    void surDepart(InterventionService.TechnicienEnRoute evenement) {
        envoyer("intervention-en-route", () -> transaction.execute(statut -> preparer(evenement.commandeId(),
                evenement.technicienId(), "Votre technicien est en route")));
    }

    @Async
    @TransactionalEventListener
    void surFin(InterventionService.InterventionTerminee evenement) {
        envoyer("intervention-terminee", () -> transaction.execute(statut -> {
            Envoi envoi = preparer(evenement.commandeId(), evenement.technicienId(), "Récapitulatif de votre installation");
            if (envoi == null) {
                return null;
            }
            Commande c = commandeDepot.findById(evenement.commandeId()).orElseThrow();
            // type-ligne: tous — ce qui a été installé et les suppléments constatés sur place
            List<String> prestations = c.getLignes().stream().filter(l -> l.getType() == TypeLigneCommande.PRESTATION)
                    .map(l -> l.getQuantite() + " × " + l.getNomProduit()).toList();
            // type-ligne: tous
            List<String> supplements = c.getLignes().stream().filter(l -> l.getType() == TypeLigneCommande.SUPPLEMENT)
                    .map(l -> l.getQuantite() + " × " + l.getNomProduit() + " : " + FormatFcfa.formater(l.getTotalLigne()))
                    .toList();
            long encaisse = jdbc.sql("select coalesce(sum(montant), 0) from encaissement_technicien where rendez_vous_id = :r")
                    .param("r", evenement.rendezVousId()).query(Long.class).single();
            envoi.variables().put("prestations", prestations);
            envoi.variables().put("supplements", supplements);
            envoi.variables().put("encaisse", encaisse == 0 ? null : FormatFcfa.formater(encaisse));
            envoi.variables().put("signataire", jdbc.sql("select signataire from intervention where rendez_vous_id = :r")
                    .param("r", evenement.rendezVousId()).query(String.class).single());
            return envoi;
        }));
    }

    private Envoi preparer(long commandeId, long technicienId, String objet) {
        Commande c = commandeDepot.findById(commandeId).orElse(null);
        if (c == null || c.getEmailClient() == null) {
            return null;
        }
        Map<String, Object> variables = new HashMap<>();
        String nom = c.getNomClient() == null ? "" : c.getNomClient().strip();
        variables.put("prenom", nom.isEmpty() ? "" : nom.split("\\s+")[0]);
        variables.put("numero", c.getNumero());
        // le prénom seulement : jamais le nom ni le téléphone du technicien
        variables.put("technicien", jdbc.sql("select prenom from utilisateur where id = :i").param("i", technicienId)
                .query(String.class).single());
        return new Envoi(c.getEmailClient(), objet + " : commande " + c.getNumero(), variables);
    }

    private void envoyer(String modele, java.util.function.Supplier<Envoi> preparation) {
        try {
            Envoi envoi = preparation.get();
            if (envoi != null) {
                emails.envoyer(envoi.email(), envoi.objet(), modele, envoi.variables());
            }
        } catch (RuntimeException e) {
            log.error("E-mail d'intervention ({}) non envoyé", modele, e);
        }
    }
}
