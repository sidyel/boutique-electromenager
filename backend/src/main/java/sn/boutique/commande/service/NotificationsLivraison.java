package sn.boutique.commande.service;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import sn.boutique.commande.depot.CommandeDepot;
import sn.boutique.commande.modele.ModePaiement;
import sn.boutique.installation.service.LivraisonPrevueService;
import sn.boutique.installation.service.RendezVousService;

/**
 * Prévient le client de la date de livraison prévue quand elle est connue (confirmation de la commande) et quand elle
 * change (l'équipe la fixe ou la déplace). Un seul message par date : {@link LivraisonPrevueService#annoncer}.
 * Le paiement à la livraison la reçoit dans son message de confirmation ({@link NotificationsCommande}).
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class NotificationsLivraison {

    private static final DateTimeFormatter JOUR = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.FRENCH);

    private final LivraisonPrevueService livraisonPrevue;
    private final NotificationsCommande notifications;
    private final CommandeDepot commandeDepot;
    private final org.springframework.transaction.support.TransactionTemplate transaction;

    static String jour(LocalDate date) {
        return date.format(JOUR);
    }

    @Async
    @TransactionalEventListener
    void surCommandeConfirmee(GestionCommandeService.CommandeConfirmee evenement) {
        if (!aLaLivraison(evenement.commandeId())) {
            annoncer(evenement.commandeId());
        }
    }

    @Async
    @TransactionalEventListener
    void surCommandePayee(GestionCommandeService.CommandePayee evenement) {
        annoncer(evenement.commandeId());
    }

    @Async
    @TransactionalEventListener
    void surLivraisonModifiee(RendezVousService.LivraisonModifiee evenement) {
        annoncer(evenement.commandeId());
    }

    private boolean aLaLivraison(long commandeId) {
        return Boolean.TRUE.equals(transaction.execute(s -> commandeDepot.findById(commandeId)
                .map(c -> c.getModePaiement() == ModePaiement.A_LA_LIVRAISON).orElse(false)));
    }

    private void annoncer(long commandeId) {
        try {
            livraisonPrevue.annoncer(commandeId).ifPresent(a -> {
                String statut = a.changement() ? "désormais prévue pour le " + jour(a.date())
                        : "prévue pour le " + jour(a.date());
                boolean surCommande = Boolean.TRUE.equals(transaction.execute(t -> commandeDepot.findById(commandeId)
                        .map(c -> c.estSurCommande() && c.stockAReserver()).orElse(false)));
                String detail = a.changement() && surCommande
                        ? "Notre fournisseur a pris du retard : la date de livraison de votre commande a changé. Si ce report ne "
                                + "vous convient pas, vous pouvez demander l'annulation et le remboursement de vos versements depuis "
                                + "votre page de suivi."
                        : a.changement()
                        ? "La date de livraison de votre commande a changé. Si elle ne vous convient pas, appelez-nous."
                        : "Voici la date de livraison prévue. Nous vous appelons avant de passer.";
                notifications.informerStatut(commandeId, statut, detail, false);
            });
        } catch (RuntimeException e) {
            log.error("Date de livraison de la commande {} non annoncée", commandeId, e);
        }
    }
}
