package sn.boutique.commande.service;

import sn.boutique.commande.modele.ModePaiement;
import org.springframework.jdbc.core.simple.JdbcClient;
import java.util.EnumSet;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.installation.service.RendezVousService;
import sn.boutique.commande.depot.CommandeDepot;
import sn.boutique.commande.modele.Commande;
import sn.boutique.commande.modele.MotifAnnulation;
import sn.boutique.commande.modele.Paiement;
import sn.boutique.commande.modele.StatutCommande;
import sn.boutique.commande.modele.StatutPaiement;
import sn.boutique.marketing.service.ReservationCodePromo;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;
import sn.boutique.stock.service.StockService;

/**
 * Confirmation et annulation d'une commande (service client, tâche d'expiration).
 * <p>
 * Chaque opération verrouille la commande ({@code SELECT ... FOR UPDATE}) puis revérifie son statut : une
 * confirmation et une expiration simultanées, ou deux instances du backend, ne s'appliquent jamais deux fois ;
 * le stock et le code promo ne sont rendus qu'une fois.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GestionCommandeService {

    public static final String AUTEUR_SYSTEME = "SYSTEME";

    /** Statuts depuis lesquels on peut encore annuler (avant la préparation de la commande). */
    private static final Set<StatutCommande> ANNULABLES = EnumSet.of(StatutCommande.EN_ATTENTE_PAIEMENT,
            StatutCommande.EN_ATTENTE_CONFIRMATION, StatutCommande.CONFIRMEE);

    private final CommandeDepot commandeDepot;
    private final StockService stockService;
    private final RendezVousService rendezVous;
    private final ReservationCodePromo reservationCodePromo;
    private final ApplicationEventPublisher evenements;
    private final JdbcClient jdbc;

    private boolean acompteDemande(long commandeId) {
        return jdbc.sql("select exists (select 1 from devis where commande_id = :c and acompte_pourcent > 0)")
                .param("c", commandeId).query(Boolean.class).single();
    }

    /**
     * Le service client a joint le client et validé la commande à la livraison. Le stock reste réservé : il est
     * déjà sorti du stock vendable.
     */
    @Transactional
    public Commande confirmer(String numero, String auteur) {
        Commande commande = verrouiller(numero);
        if (commande.getStatut() != StatutCommande.EN_ATTENTE_CONFIRMATION) {
            throw new ConflitException("STATUT_INVALIDE", commande.getStatut() == StatutCommande.ANNULEE
                    ? "Cette commande a été annulée (délai de confirmation dépassé ou annulation manuelle)."
                    : "Cette commande n'attend pas de confirmation (statut : %s).".formatted(commande.getStatut()));
        }
        // Sur devis avec acompte : c'est le versement qui confirme (il déclenche aussi la conversion publicitaire)
        if (commande.getModePaiement() == ModePaiement.SUR_DEVIS && acompteDemande(commande.getId())) {
            throw new RegleMetierException("ACOMPTE_ATTENDU", "Ce devis demande un acompte : enregistrez-le dans "
                    + "« Versements du devis », la commande sera alors confirmée.");
        }
        commande.changerStatut(StatutCommande.CONFIRMEE, auteur, "Confirmée par téléphone");
        commande.setExpireLe(null);
        evenements.publishEvent(new CommandeConfirmee(commande.getId()));
        log.info("Commande {} confirmée par {}", numero, auteur);
        return commande;
    }

    /**
     * Annulation par le service client : stock remis en vente, utilisation du code promo rendue, paiements en attente
     * abandonnés. Une commande déjà payée ne s'annule pas ici : elle se rembourse (avoir).
     *
     * @param motif     motif choisi dans la liste (jamais {@link MotifAnnulation#DELAI_DEPASSE}, réservé au système)
     * @param precision texte libre, obligatoire pour « Autre »
     */
    @Transactional
    public Commande annuler(String numero, String auteur, MotifAnnulation motif, String precision) {
        if (!motif.manuel()) {
            throw new RegleMetierException("MOTIF_INVALIDE", "Ce motif est réservé à l'annulation automatique.");
        }
        String precisionNettoyee = precision == null || precision.isBlank() ? null : precision.strip();
        if (motif == MotifAnnulation.AUTRE && precisionNettoyee == null) {
            throw new RegleMetierException("PRECISION_REQUISE", "Précisez le motif de l'annulation.");
        }
        Commande commande = verrouiller(numero);
        if (!ANNULABLES.contains(commande.getStatut())) {
            throw new ConflitException("STATUT_INVALIDE", commande.getStatut() == StatutCommande.ANNULEE
                    ? "Cette commande est déjà annulée."
                    : "Cette commande ne peut plus être annulée (statut : %s).".formatted(commande.getStatut()));
        }
        annulerVerrouillee(commande, auteur, motif, precisionNettoyee);
        return commande;
    }

    /** Annulation d'une commande déjà verrouillée et vérifiée (tâche d'expiration : motif {@code DELAI_DEPASSE}). */
    @Transactional
    public void annulerVerrouillee(Commande commande, String auteur, MotifAnnulation motif, String precision) {
        // Annulation automatique : la précision est la phrase exacte (« Paiement non reçu… », « Commande non confirmée… »)
        String texte = precision == null ? motif.libelle()
                : motif == MotifAnnulation.DELAI_DEPASSE ? precision : motif.libelle() + " : " + precision;
        commande.changerStatut(StatutCommande.ANNULEE, auteur, texte);
        commande.setMotifAnnulation(motif);
        commande.setPrecisionAnnulation(precision);
        commande.setExpireLe(null);
        stockService.liberer(commande, auteur, "Commande " + commande.getNumero() + " annulée : " + texte);
        rendezVous.liberer(commande.getId());
        if (commande.getCodePromo() != null) {
            reservationCodePromo.liberer(commande.getCodePromo());
        }
        for (Paiement paiement : commande.getPaiements()) {
            if (paiement.getStatut() == StatutPaiement.EN_ATTENTE) {
                paiement.setStatut(StatutPaiement.ANNULE);
            }
        }
        evenements.publishEvent(new CommandeAnnulee(commande.getId(), motif, precision, AUTEUR_SYSTEME.equals(auteur)));
        log.info("Commande {} annulée par {} : {}", commande.getNumero(), auteur, texte);
    }

    /** Étapes de préparation et d'expédition, dans cet ordre ; on ne revient pas en arrière. */
    private static final Set<StatutCommande> AVANT_PREPARATION = EnumSet.of(StatutCommande.PAYEE, StatutCommande.CONFIRMEE);
    private static final Set<StatutCommande> AVANT_EXPEDITION = EnumSet.of(StatutCommande.PAYEE, StatutCommande.CONFIRMEE,
            StatutCommande.EN_PREPARATION);

    /** La commande (payée, ou confirmée à la livraison) passe en préparation. */
    @Transactional
    public Commande preparer(String numero, String auteur) {
        Commande commande = verrouiller(numero);
        exiger(commande, AVANT_PREPARATION, "mise en préparation");
        exigerStock(commande);
        commande.changerStatut(StatutCommande.EN_PREPARATION, auteur, "Mise en préparation");
        return commande;
    }

    /** La commande part : le client à la livraison en est informé. */
    @Transactional
    public Commande expedier(String numero, String auteur) {
        Commande commande = verrouiller(numero);
        exiger(commande, AVANT_EXPEDITION, "expédition");
        exigerStock(commande);
        commande.changerStatut(StatutCommande.EXPEDIEE, auteur, "Expédiée");
        evenements.publishEvent(new CommandeExpediee(commande.getId()));
        return commande;
    }

    private static void exiger(Commande commande, Set<StatutCommande> autorises, String action) {
        if (!autorises.contains(commande.getStatut())) {
            throw new ConflitException("STATUT_INVALIDE", "Cette commande ne peut pas passer en %s (statut : %s)."
                    .formatted(action, commande.getStatut()));
        }
    }

    /** La commande part : le client en est informé. */
    public record CommandeExpediee(long commandeId) {
    }

    /** Une commande vient d'être annulée : le client en est informé (sauf annulation à sa demande, il le sait). */
    public record CommandeAnnulee(long commandeId, MotifAnnulation motif, String precision, boolean automatique) {
    }

    private static void exigerStock(Commande commande) {
        if (commande.stockAReserver()) {
            throw new ConflitException("STOCK_A_RESERVER",
                    "Un produit de cette commande attend son stock : réservez-le avant de préparer ou d'expédier.");
        }
    }

    /** Le service client a confirmé une commande à la livraison : le client en est informé. */
    /** Paiement en ligne reçu : la commande est payée (sert à annoncer la date de livraison prévue). */
    public record CommandePayee(long commandeId) {
    }

    public record CommandeConfirmee(long commandeId) {
    }

    /**
     * Le client a perdu son lien de suivi (le jeton n'est pas conservé, seul son hash l'est) : un nouveau jeton
     * remplace l'ancien, dont le lien cesse de fonctionner, et le nouveau lien est envoyé au client (e-mail s'il
     * en a donné un, message au téléphone). Le lien n'est jamais montré au service client.
     */
    @Transactional
    public void renvoyerLienSuivi(String numero, String auteur) {
        Commande commande = verrouiller(numero);
        String jeton = commande.renouvelerJetonSuivi();
        evenements.publishEvent(new CommandeService.LienSuiviRenouvele(commande.getId(), jeton));
        log.info("Lien de suivi de la commande {} renouvelé par {}", numero, auteur);
    }

    private Commande verrouiller(String numero) {
        return commandeDepot.findByNumeroPourMiseAJour(numero)
                .orElseThrow(() -> new RessourceIntrouvableException("Commande", numero));
    }
}
