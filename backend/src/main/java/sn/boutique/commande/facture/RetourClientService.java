package sn.boutique.commande.facture;

import java.time.Clock;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.commande.depot.CommandeDepot;
import sn.boutique.commande.facture.AvoirDepot.AvoirArchive;
import sn.boutique.commande.facture.AvoirDepot.LigneAvoir;
import sn.boutique.commande.facture.AvoirService.AvoirRequete;
import sn.boutique.commande.facture.AvoirService.LigneCreditee;
import sn.boutique.commande.facture.FactureDepot.FactureArchivee;
import sn.boutique.commande.facture.FactureDepot.LigneArchivee;
import sn.boutique.commande.modele.Commande;
import sn.boutique.commande.modele.ModePaiement;
import sn.boutique.commande.modele.Paiement;
import sn.boutique.commande.modele.StatutCommande;
import sn.boutique.commande.modele.StatutPaiement;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;
import sn.boutique.stock.service.StockService;

/**
 * Retour client : une seule transaction pour l'avoir, la remise en stock et le remboursement à prévoir.
 * <p>
 * Seule une commande {@code LIVREE} et facturée peut être retournée. L'avoir est émis par {@link AvoirService}
 * (mêmes règles : plafond par ligne, arrondis au franc, commande {@code REMBOURSEE} quand tout est crédité). Si
 * « remettre en stock » est coché (par défaut), chaque article crédité est remis en vente (mouvement {@code RETOUR}) ;
 * la ligne de livraison n'a pas de stock. Si le client doit récupérer de l'argent :
 * <ul>
 *   <li>paiement en ligne : le paiement concerné passe à {@code A_REMBOURSER} avec le montant à rendre (cumulé si un
 *       retour précédent n'est pas encore remboursé) ;</li>
 *   <li>paiement à la livraison : l'argent a été encaissé en main propre, le remboursement se fait à la main ; le
 *       montant à rendre figure dans la réponse et le journal. Un écart d'encaissement encore ouvert absorbe d'abord
 *       l'avoir (le client n'avait pas tout payé).</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RetourClientService {

    private static final Set<StatutPaiement> PAIEMENTS_CONCERNES = EnumSet.of(StatutPaiement.REUSSI,
            StatutPaiement.A_REMBOURSER, StatutPaiement.REMBOURSE);

    /** Comment l'argent revient au client. */
    public enum ModeRemboursement { AUCUN, PAIEMENT_A_REMBOURSER, A_REMETTRE_AU_CLIENT }

    public record RetourRequete(
            @NotBlank(message = "Le motif est obligatoire")
            @Size(max = 500, message = "Le motif ne doit pas dépasser 500 caractères") String motif,
            Boolean total,
            List<@Valid LigneCreditee> lignes,
            Boolean remettreEnStock,
            // facture complémentaire à créditer ; absente : la facture principale
            @Size(max = 40) String facture) {

        boolean remettre() {
            return remettreEnStock == null || remettreEnStock;
        }
    }

    public record RetourResultat(AvoirArchive avoir, boolean remisEnStock, long argentARendre,
                                 ModeRemboursement remboursement, Long paiementId, long ecartRestant) {
    }

    private final AvoirService avoirService;
    private final AvoirDepot avoirDepot;
    private final FactureDepot factureDepot;
    private final CommandeDepot commandeDepot;
    private final StockService stock;
    private final sn.boutique.devis.ReglementService reglements;
    private final EcartEncaissementService ecarts;
    private final RemiseClientService remises;
    private final JdbcClient jdbc;
    private final Clock horloge;

    @Transactional
    public RetourResultat retourner(String numeroCommande, String auteur, RetourRequete requete) {
        Commande commande = commandeDepot.findByNumeroPourMiseAJour(numeroCommande)
                .orElseThrow(() -> new RessourceIntrouvableException("Commande", numeroCommande));
        if (commande.getStatut() != StatutCommande.LIVREE) {
            throw new ConflitException("STATUT_INVALIDE",
                    "Un retour ne se fait que sur une commande livrée (statut : %s).".formatted(commande.getStatut()));
        }
        boolean complementaire = requete.facture() != null && !requete.facture().isBlank();
        FactureArchivee facture = (complementaire
                ? factureDepot.complementaires(commande.getId()).stream()
                        .filter(f -> f.numero().equals(requete.facture())).findFirst()
                : factureDepot.trouverParCommande(commande.getId())).orElseThrow(
                () -> new ConflitException("FACTURE_ABSENTE", "Cette commande n'a pas cette facture : retour impossible."));
        // ce qui n'avait pas été encaissé sur la facture complémentaire, après les avoirs déjà émis
        long nonEncaisse = complementaire ? Math.max(0, facture.totalTtc() - encaisseSupplements(commande.getId())
                - avoirDepot.parFacture(facture.id()).stream().mapToLong(AvoirArchive::totalTtc).sum()) : 0;
        List<LigneArchivee> lignesFacture = factureDepot.lignes(facture.id());

        AvoirArchive avoir = avoirService.emettre(facture.numero(), auteur,
                new AvoirRequete(requete.motif(), requete.total(), requete.lignes()));

        boolean remis = false;
        if (requete.remettre()) {
            Map<Long, Integer> aRemettre = quantitesParLigneCommande(avoirDepot.lignes(avoir.id()), lignesFacture);
            if (!aRemettre.isEmpty()) {
                stock.remettreEnVente(commande, aRemettre, auteur, "Retour client, avoir " + avoir.numero());
                remis = true;
            }
        }

        long absorbe = complementaire ? Math.min(nonEncaisse, avoir.totalTtc())
                // Devis : l'avoir réduit d'abord le solde non encore versé ; seul le trop-perçu est à rendre
                : commande.getModePaiement() == ModePaiement.SUR_DEVIS
                        ? avoir.totalTtc() - Math.min(avoir.totalTtc(), Math.max(0, -reglements.solde(commande.getId())))
                : commande.getModePaiement() == ModePaiement.A_LA_LIVRAISON
                        ? ecarts.absorber(commande, avoir.totalTtc(), horloge.instant()) : 0;
        long aRendre = avoir.totalTtc() - absorbe;
        ModeRemboursement mode = ModeRemboursement.AUCUN;
        Long paiementId = null;
        if (aRendre > 0) {
            // les suppléments sont toujours réglés au technicien : jamais sur le paiement en ligne de la commande
            if (complementaire || commande.getModePaiement() == ModePaiement.A_LA_LIVRAISON
                    || commande.getModePaiement() == ModePaiement.SUR_DEVIS) {
                mode = ModeRemboursement.A_REMETTRE_AU_CLIENT;
                remises.creer(commande.getId(), avoir.numero(), aRendre);
            } else {
                Paiement paiement = paiementConcerne(commande);
                if (paiement != null) {
                    marquerARembourser(paiement, aRendre);
                    paiementId = paiement.getId();
                    mode = ModeRemboursement.PAIEMENT_A_REMBOURSER;
                } else {
                    mode = ModeRemboursement.A_REMETTRE_AU_CLIENT;
                    remises.creer(commande.getId(), avoir.numero(), aRendre);
                }
            }
        }
        log.info("Retour client sur {} : avoir {} ({} FCFA), stock remis : {}, à rendre : {} FCFA", numeroCommande,
                avoir.numero(), avoir.totalTtc(), remis, aRendre);
        return new RetourResultat(avoir, remis, aRendre, mode, paiementId, commande.getEcartEncaissement());
    }

    private long encaisseSupplements(long commandeId) {
        return jdbc.sql("select coalesce(sum(montant), 0) from encaissement_technicien where commande_id = :c and nature = 'SUPPLEMENTS'")
                .param("c", commandeId).query(Long.class).single();
    }

    /** Quantité créditée par ligne de commande (la ligne de livraison n'en a pas : ignorée). */
    private static Map<Long, Integer> quantitesParLigneCommande(List<LigneAvoir> lignesAvoir,
                                                                List<LigneArchivee> lignesFacture) {
        Map<Long, Integer> resultat = new HashMap<>();
        for (LigneAvoir la : lignesAvoir) {
            lignesFacture.stream().filter(l -> l.id() == la.ligneFactureId() && l.ligneCommandeId() != null)
                    .findFirst().ifPresent(l -> resultat.merge(l.ligneCommandeId(), la.quantite(), Integer::sum));
        }
        return resultat;
    }

    /** Le paiement en ligne le plus récent qui a réellement encaissé de l'argent. */
    private static Paiement paiementConcerne(Commande commande) {
        return commande.getPaiements().stream().filter(p -> PAIEMENTS_CONCERNES.contains(p.getStatut()))
                .max(java.util.Comparator.comparing(Paiement::getId)).orElse(null);
    }

    /** Passe le paiement à « à rembourser » ; un retour précédent pas encore remboursé s'additionne. */
    private static void marquerARembourser(Paiement paiement, long montant) {
        long deja = paiement.getStatut() == StatutPaiement.A_REMBOURSER
                ? (paiement.getMontantARembourser() != null ? paiement.getMontantARembourser() : paiement.getMontant())
                : 0;
        paiement.setMontantARembourser(Math.min(paiement.getMontant(), deja + montant));
        paiement.setStatut(StatutPaiement.A_REMBOURSER);
    }
}
