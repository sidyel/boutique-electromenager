package sn.boutique.commande.service;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;
import sn.boutique.installation.service.LienRendezVous;
import sn.boutique.installation.service.NotificationsRendezVous;
import sn.boutique.installation.service.RendezVousService;
import sn.boutique.commande.depot.CommandeDepot;
import sn.boutique.commande.modele.Commande;
import sn.boutique.commande.modele.ModeLivraison;
import sn.boutique.commande.modele.ModePaiement;
import sn.boutique.commande.paiement.ReceptionPaiementService;
import sn.boutique.commande.service.CommandeService.CommandeCreee;
import sn.boutique.commande.service.CommandeService.LienSuiviRenouvele;
import sn.boutique.contenu.depot.ParametresSiteDepot;
import sn.boutique.contenu.modele.ParametresSite;
import sn.boutique.contenu.web.AdminParametresCommandesControleur;
import sn.boutique.noyau.config.ProprietesBoutique;
import sn.boutique.noyau.email.EmailService;
import sn.boutique.noyau.email.ProprietesEmail;
import sn.boutique.noyau.format.FormatFcfa;
import sn.boutique.noyau.notification.NotificationClient;

/**
 * Après la création d'une commande (une fois la transaction validée, hors de la requête du client) :
 * <ul>
 *   <li>e-mail « Commande reçue » avec le lien de suivi, <strong>si le client a donné une adresse</strong> ;</li>
 *   <li>message court (WhatsApp/SMS) via {@link NotificationClient}, toujours, pour que le client retrouve sa
 *   commande même s'il perd l'onglet. Aucun prestataire n'est branché : la notification est seulement journalisée.</li>
 * </ul>
 * Un échec d'envoi ne touche jamais la commande.
 */
@Slf4j
@Component
public class NotificationsCommande {

    private final CommandeDepot commandeDepot;
    private final ParametresSiteDepot parametresDepot;
    private final EmailService emailService;
    private final NotificationClient notificationClient;
    private final ProprietesBoutique proprietesBoutique;
    private final ProprietesEmail proprietesEmail;
    private final TransactionTemplate transaction;
    private final RendezVousService rendezVous;
    private final LienRendezVous liensRendezVous;
    private final sn.boutique.installation.service.LivraisonPrevueService livraisonPrevue;
    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;
    private final sn.boutique.surcommande.RegleSurCommande regleSurCommande;

    public NotificationsCommande(CommandeDepot commandeDepot, ParametresSiteDepot parametresDepot, EmailService emailService,
                                 NotificationClient notificationClient, ProprietesBoutique proprietesBoutique,
                                 ProprietesEmail proprietesEmail, PlatformTransactionManager gestionnaireTransactions,
                                 RendezVousService rendezVous, LienRendezVous liensRendezVous,
                                 sn.boutique.installation.service.LivraisonPrevueService livraisonPrevue,
                                 org.springframework.jdbc.core.simple.JdbcClient jdbc,
                                 sn.boutique.surcommande.RegleSurCommande regleSurCommande) {
        this.livraisonPrevue = livraisonPrevue;
        this.jdbc = jdbc;
        this.regleSurCommande = regleSurCommande;
        this.rendezVous = rendezVous;
        this.liensRendezVous = liensRendezVous;
        this.commandeDepot = commandeDepot;
        this.parametresDepot = parametresDepot;
        this.emailService = emailService;
        this.notificationClient = notificationClient;
        this.proprietesBoutique = proprietesBoutique;
        this.proprietesEmail = proprietesEmail;
        this.transaction = new TransactionTemplate(gestionnaireTransactions);
    }

    @Async
    @TransactionalEventListener
    void surCommandeCreee(CommandeCreee evenement) {
        envoyerCommandeRecue(evenement.commandeId(), evenement.jetonSuivi());
        prevenirLEquipe(evenement.commandeId());
    }

    /**
     * L'équipe est prévenue de chaque nouvelle commande (destinataires réglés dans les paramètres). Les commandes à
     * la livraison, qu'il faut appeler pour les confirmer, passent en tête dans l'objet. Aucune donnée de contact du
     * client dans le message : l'équipe ouvre la commande dans l'administration.
     */
    public void prevenirLEquipe(long commandeId) {
        record Avis(String numero, String objet, Map<String, Object> variables, List<String> destinataires) {
        }
        Optional<Avis> avis = transaction.execute(statut -> commandeDepot.findById(commandeId).map(c -> {
            List<String> destinataires = AdminParametresCommandesControleur.lister(
                    parametresDepot.findById(ParametresSite.ID_UNIQUE).map(ParametresSite::getEmailsNouvellesCommandes).orElse(""));
            boolean aConfirmer = c.getModePaiement() == ModePaiement.A_LA_LIVRAISON;
            String total = FormatFcfa.formater(c.getTotal());
            String prefixe = c.getModePaiement() == ModePaiement.SUR_DEVIS ? "[Devis accepté, acompte attendu] "
                    : aConfirmer ? "[À confirmer] " : "[Nouvelle commande] ";
            String objet = prefixe + c.getNumero() + " : " + total;
            Map<String, Object> variables = new java.util.HashMap<>();
            variables.put("numero", c.getNumero());
            variables.put("total", total);
            variables.put("aConfirmer", aConfirmer);
            variables.put("lien", proprietesBoutique.urlSiteSansBarre() + "/admin/commandes/" + c.getNumero());
            return new Avis(c.getNumero(), objet, variables, destinataires);
        }));
        avis.ifPresent(a -> a.destinataires().forEach(destinataire -> {
            try {
                emailService.envoyer(destinataire, a.objet(), "nouvelle-commande-equipe", a.variables());
            } catch (RuntimeException e) {
                log.error("E-mail d'équipe de la commande {} non envoyé", a.numero(), e);
            }
        }));
    }

    @Async
    @TransactionalEventListener
    void surPaiementARembourser(ReceptionPaiementService.PaiementARembourser evenement) {
        informerRemboursement(evenement.commandeId(), evenement.montant());
    }

    /**
     * Un paiement reçu ne peut pas être honoré (articles épuisés après l'expiration, paiement en double) : le client
     * l'apprend tout de suite et sait qu'il sera remboursé. E-mail s'il en a donné un, message au téléphone dans
     * tous les cas. Aucun lien : la page de suivi affiche aussi « remboursement en cours ».
     */
    public void informerRemboursement(long commandeId, long montant) {
        Optional<Message> message = transaction.execute(statut -> commandeDepot.findById(commandeId)
                .map(c -> composer(c, null)));
        message.ifPresent(m -> {
            Map<String, Object> variables = new java.util.HashMap<>(m.variables());
            variables.put("montant", FormatFcfa.formater(montant));
            variables.put("motif", "les articles ne sont plus disponibles ou la commande est déjà réglée");
            try {
                if (m.email() != null) {
                    emailService.envoyer(m.email(), "Remboursement de votre paiement : commande " + m.numero(),
                            "paiement-a-rembourser", variables);
                }
            } catch (RuntimeException e) {
                log.error("E-mail de remboursement de la commande {} non envoyé", m.numero(), e);
            }
            try {
                notificationClient.envoyer(m.telephone(), "%s : votre paiement de %s pour la commande %s ne peut pas être honoré, il sera remboursé. Nous vous contactons."
                        .formatted(m.nomSite(), FormatFcfa.formater(montant), m.numero()));
            } catch (RuntimeException e) {
                log.error("Notification de remboursement de la commande {} non envoyée", m.numero(), e);
            }
        });
    }

    @Async
    @TransactionalEventListener
    void surCommandeConfirmee(GestionCommandeService.CommandeConfirmee evenement) {
        // Paiement à la livraison : la date de livraison prévue est annoncée dans ce même message (les autres modes la
        // reçoivent par NotificationsLivraison)
        boolean aLaLivraison = Boolean.TRUE.equals(transaction.execute(s -> commandeDepot.findById(evenement.commandeId())
                .map(c -> c.getModePaiement() == ModePaiement.A_LA_LIVRAISON).orElse(false)));
        String detail = "Nous vous avons joint et votre commande est confirmée. Nous préparons sa livraison.";
        if (aLaLivraison) {
            var annonce = livraisonPrevue.annoncer(evenement.commandeId());
            if (annonce.isPresent()) {
                detail += " Livraison prévue le " + NotificationsLivraison.jour(annonce.get().date()) + ".";
            }
        }
        informerStatut(evenement.commandeId(), "confirmée", detail, true);
    }

    @Async
    @TransactionalEventListener
    void surCommandeExpediee(GestionCommandeService.CommandeExpediee evenement) {
        informerStatut(evenement.commandeId(), "expédiée",
                "Votre commande est en route. Gardez le montant à régler prêt pour le livreur.", true);
    }

    @Async
    @TransactionalEventListener
    void surCommandeAnnulee(GestionCommandeService.CommandeAnnulee evenement) {
        // Le client qui a lui-même demandé l'annulation la connaît déjà
        if (evenement.motif() == sn.boutique.commande.modele.MotifAnnulation.CLIENT_A_ANNULE) {
            return;
        }
        String motif = evenement.precision() == null ? evenement.motif().libelle()
                : evenement.motif().libelle() + " : " + evenement.precision();
        informerStatut(evenement.commandeId(), "annulée", "Votre commande est annulée. Motif : " + motif + ".", true);
    }

    /**
     * Informe le client d'une commande <strong>à la livraison</strong> (e-mail s'il en a donné un, message au
     * téléphone dans tous les cas). Les commandes payées en ligne ont leur propre suivi.
     */
    public void informerStatut(long commandeId, String statut, String detail, boolean seulementALaLivraison) {
        Optional<Message> message = transaction.execute(statut1 -> commandeDepot.findById(commandeId)
                .filter(c -> !seulementALaLivraison || c.getModePaiement() == ModePaiement.A_LA_LIVRAISON)
                .map(c -> composer(c, null)));
        message.ifPresent(m -> {
            Map<String, Object> variables = new java.util.HashMap<>(m.variables());
            variables.put("statut", statut);
            variables.put("detail", detail);
            try {
                if (m.email() != null) {
                    emailService.envoyer(m.email(), "Commande " + m.numero() + " " + statut, "commande-statut", variables);
                }
            } catch (RuntimeException e) {
                log.error("E-mail de la commande {} ({}) non envoyé", m.numero(), statut, e);
            }
            try {
                notificationClient.envoyer(m.telephone(), "%s : commande %s %s. %s".formatted(m.nomSite(), m.numero(),
                        statut, detail));
            } catch (RuntimeException e) {
                log.error("Notification de la commande {} ({}) non envoyée", m.numero(), statut, e);
            }
        });
    }

    @Async
    @TransactionalEventListener
    void surLienSuiviRenouvele(LienSuiviRenouvele evenement) {
        envoyerNouveauLien(evenement.commandeId(), evenement.jetonSuivi());
    }

    /**
     * Nouveau lien de suivi : l'ancien ne fonctionne plus. E-mail si le client en a donné un, message au téléphone
     * dans tous les cas.
     */
    public void envoyerNouveauLien(long commandeId, String jetonSuivi) {
        Optional<Message> message = transaction.execute(statut -> commandeDepot.findById(commandeId)
                .map(c -> composer(c, jetonSuivi)));
        message.ifPresent(m -> {
            try {
                if (m.email() != null) {
                    emailService.envoyer(m.email(), "Nouveau lien de suivi : commande " + m.numero(), "lien-suivi",
                            m.variables());
                }
            } catch (RuntimeException e) {
                log.error("E-mail du nouveau lien de la commande {} non envoyé", m.numero(), e);
            }
            try {
                notificationClient.envoyer(m.telephone(), ("%s : nouveau lien de suivi de la commande %s : %s "
                        + "(l'ancien lien ne fonctionne plus)").formatted(m.nomSite(), m.numero(), m.lienSuivi()));
            } catch (RuntimeException e) {
                log.error("Notification du nouveau lien de la commande {} non envoyée", m.numero(), e);
            }
        });
    }

    /** Public pour les tests : l'écouteur asynchrone ne se prête pas à l'attente. */
    public void envoyerCommandeRecue(long commandeId, String jetonSuivi) {
        Optional<Message> message = transaction.execute(statut -> commandeDepot.findById(commandeId)
                .map(c -> composer(c, jetonSuivi)));
        message.ifPresent(m -> {
            try {
                if (m.email() != null) {
                    emailService.envoyer(m.email(), "Commande " + m.numero() + " reçue", "commande-recue",
                            m.variables());
                }
            } catch (RuntimeException e) {
                log.error("E-mail de la commande {} non envoyé", m.numero(), e);
            }
            try {
                notificationClient.envoyer(m.telephone(), Boolean.TRUE.equals(m.variables().get("surCommande"))
                        ? "%s : commande %s reçue (%s), sur commande : rien à payer maintenant. Nous vérifions chez le fournisseur et vous envoyons la demande d'acompte. Suivi : %s"
                                .formatted(m.nomSite(), m.numero(), m.totalTexte(), m.lienSuivi())
                        : "%s : commande %s reçue (%s). Suivi : %s".formatted(
                        m.nomSite(), m.numero(), m.totalTexte(), m.lienSuivi()));
            } catch (RuntimeException e) {
                log.error("Notification de la commande {} non envoyée", m.numero(), e);
            }
        });
    }

    private Message composer(Commande commande, String jetonSuivi) {
        String lien = jetonSuivi == null ? null : proprietesBoutique.urlSiteSansBarre() + "/suivi/" + jetonSuivi;
        boolean aLaLivraison = commande.getModePaiement() == ModePaiement.A_LA_LIVRAISON;
        boolean surDevis = commande.getModePaiement() == ModePaiement.SUR_DEVIS;
        // type-ligne: tous — l'e-mail détaille produits et prestations, comme le total
        List<Map<String, Object>> lignes = new java.util.ArrayList<>();
        String groupe = null;
        for (var l : commande.getLignes()) {
            String pack = l.getPackCommande() == null ? null : l.getPackCommande().intitule();
            // L'en-tête du pack s'écrit devant son premier composant
            String entete = pack != null && !pack.equals(groupe) ? pack : "";
            groupe = pack;
            lignes.add(Map.of("nom", l.getNomProduit(), "variante", l.getLibelleVariante(), "quantite", l.getQuantite(),
                    "total", FormatFcfa.formater(l.getTotalLigne()), "pack", entete,
                    "surCommande", l.isSurCommande() ? "Sur commande : livré %d jours après l'acompte"
                            .formatted(l.getDelaiSurCommandeJours()) : ""));
        }
        Map<String, Object> variables = new java.util.HashMap<>();
        variables.put("prenom", SuiviCommandeService.prenom(commande.getNomClient()) == null ? ""
                : SuiviCommandeService.prenom(commande.getNomClient()));
        variables.put("numero", commande.getNumero());
        variables.put("lignes", lignes);
        variables.put("total", FormatFcfa.formater(commande.getTotal()));
        variables.put("retrait", commande.getModeLivraison() == ModeLivraison.RETRAIT_MAGASIN);
        variables.put("aLaLivraison", aLaLivraison);
        variables.put("surDevis", surDevis);
        variables.put("lienSuivi", lien);
        variables.put("surCommande", commande.estSurCommande());
        if (commande.estSurCommande()) {
            SurCommandeTextes textes = surCommandeTextes(commande);
            variables.put("premierVersement", textes.premierVersement());
            variables.put("delaiSurCommande", textes.delaiJours());
            variables.put("delaiVerification", textes.delaiVerificationHeures());
            variables.put("melange", textes.melange());
        }
        // Installation : le créneau choisi, sinon le lien pour le choisir
        rendezVous.trouver(commande.getId()).filter(r -> r.statut() != sn.boutique.installation.modele.StatutRendezVous.ANNULE).ifPresent(r -> {
            variables.put("lienRendezVous", liensRendezVous.url(commande.getId()));
            variables.put("rendezVous", r.date() == null ? null : NotificationsRendezVous.texte(r.date(), r.creneau(), r.duree()));
            variables.put("dateApresAcompte", rendezVous.attendLAcompte(commande.getId()));
            variables.put("dateApresArrivee", rendezVous.attendLAppareil(commande.getId()));
        });
        return new Message(commande.getNumero(), commande.getEmailClient(), commande.getTelephoneClient(), lien,
                FormatFcfa.formater(commande.getTotal()), proprietesEmail.nomSite(), variables);
    }

    /** Ce que l'e-mail annonce d'une commande sur commande : premier versement, délai, livraison en une fois. */
    private record SurCommandeTextes(String premierVersement, int delaiJours, int delaiVerificationHeures, boolean melange) {
    }

    private SurCommandeTextes surCommandeTextes(Commande commande) {
        Long premier = jdbc.sql("select montant from echeance_commande where commande_id = :c and rang = 1")
                .param("c", commande.getId()).query(Long.class).optional().orElse(commande.getTotal());
        int delai = commande.lignesProduit().stream().filter(sn.boutique.commande.modele.LigneCommande::isSurCommande)
                .mapToInt(sn.boutique.commande.modele.LigneCommande::getDelaiSurCommandeJours).max().orElse(0);
        boolean melange = commande.lignesProduit().stream().anyMatch(l -> !l.isSurCommande());
        return new SurCommandeTextes(FormatFcfa.formater(premier), delai, regleSurCommande.lire().delaiVerificationHeures(),
                melange);
    }

    private record Message(String numero, String email, String telephone, String lienSuivi, String totalTexte,
                           String nomSite, Map<String, Object> variables) {
    }
}
