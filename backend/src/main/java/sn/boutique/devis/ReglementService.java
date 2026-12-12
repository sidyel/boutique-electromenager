package sn.boutique.devis;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.commande.depot.CommandeDepot;
import sn.boutique.commande.modele.Commande;
import sn.boutique.commande.modele.LigneCommande;
import sn.boutique.commande.modele.ModePaiement;
import sn.boutique.commande.modele.StatutCommande;
import sn.boutique.commande.service.GestionCommandeService;
import sn.boutique.echeancier.EcheancierService;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;
import sn.boutique.stock.service.StockService;

/**
 * Argent et stock d'une commande issue d'un devis : acompte et solde saisis à la main en attendant le paiement en ligne,
 * réservation des produits qui manquaient. L'acompte confirme la commande (c'est là que part l'achat publicitaire).
 */
@Service
@RequiredArgsConstructor
public class ReglementService {

    public enum Nature {
        ACOMPTE, SOLDE, VISITE
    }

    public enum Moyen {
        ESPECES, VIREMENT, WAVE, ORANGE_MONEY
    }

    public record Saisie(@NotNull Nature nature, @Min(1) long montant, @NotNull Moyen moyen, @Size(max = 100) String reference) {
    }

    public record Reglement(long id, Nature nature, long montant, Moyen moyen, String reference, String auteur, Instant date) {
    }

    public record Produit(long ligneId, String designation, int quantite, int stock) {
    }

    public record Etat(long total, long regle, long resteDu, List<Reglement> reglements, List<Produit> stockAReserver) {
    }

    private final JdbcClient jdbc;
    private final CommandeDepot commandeDepot;
    private final StockService stock;
    private final JournalAdministration journal;
    private final ApplicationEventPublisher evenements;
    private final EcheancierService echeancier;
    private final Clock horloge;

    @Transactional(readOnly = true)
    public Etat etat(String numero) {
        return etat(commandeDepot.findByNumero(numero)
                .orElseThrow(() -> new RessourceIntrouvableException("Commande", numero)));
    }

    /**
     * Ce que le client doit encore sur le devis : le total de la commande moins les factures complémentaires (suppléments
     * constatés sur place, encaissés à part), les règlements saisis et ce que le technicien a déjà encaissé.
     */
    @Transactional(readOnly = true)
    public long resteDu(long commandeId) {
        return Math.max(0, solde(commandeId));
    }

    /** Négatif : le client a versé plus que ce qu'il doit (après un avoir), la différence est à lui rendre. */
    @Transactional(readOnly = true)
    public long solde(long commandeId) {
        return jdbc.sql("""
                        select c.total
                             - coalesce((select sum(f.total_ttc) from facture f where f.commande_id = c.id and f.complementaire), 0)
                             - coalesce((select sum(e.montant) from echeance_commande e
                                          where e.commande_id = c.id and e.statut = 'PAYEE'), 0)
                             - coalesce((select sum(r.montant) from reglement_commande r
                                          where r.commande_id = c.id and r.nature = 'VISITE'), 0)
                             - coalesce((select sum(e.montant) from encaissement_technicien e
                                          where e.commande_id = c.id and e.nature = 'COMMANDE'), 0)
                             - coalesce((select sum(a.total_ttc) from avoir a join facture f on f.id = a.facture_id
                                          where f.commande_id = c.id and not f.complementaire), 0)
                          from commande c where c.id = :c
                        """).param("c", commandeId).query(Long.class).single();
    }

    @Transactional
    public Etat enregistrer(String numero, Saisie saisie, Long auteurId, String auteur) {
        Commande commande = verrouiller(numero);
        if (commande.getStatut() == StatutCommande.ANNULEE || commande.getStatut() == StatutCommande.REMBOURSEE) {
            throw new ConflitException("STATUT_INVALIDE", "Cette commande est annulée.");
        }
        if (saisie.nature() == Nature.VISITE) {
            throw new RegleMetierException("NATURE_INVALIDE", "La visite se règle sur la demande de devis.");
        }
        String reference = saisie.reference() == null || saisie.reference().isBlank() ? null : saisie.reference().strip();
        if (saisie.moyen() != Moyen.ESPECES && reference == null) {
            throw new RegleMetierException("REFERENCE_REQUISE", "Indiquez la référence de la transaction ou du virement.");
        }
        long reste = resteDu(commande.getId());
        if (saisie.montant() > reste) {
            throw new RegleMetierException("MONTANT_SUPERIEUR_AU_TOTAL",
                    "Le montant dépasse le reste à payer (%d FCFA).".formatted(reste));
        }
        if (reference != null && jdbc.sql("select count(*) from echeance_commande where commande_id = :c and reference = :r")
                .param("c", commande.getId()).param("r", reference).query(Long.class).single() > 0) {
            throw new ConflitException("REFERENCE_DEJA_SAISIE", "Cette référence est déjà enregistrée sur la commande.");
        }
        echeancier.ajouterVersementLibre(commande, saisie.nature().name(), saisie.montant(),
                EcheancierService.Moyen.valueOf(saisie.moyen().name()), reference, auteurId, auteur);
        if (saisie.nature() == Nature.ACOMPTE && commande.getStatut() == StatutCommande.EN_ATTENTE_CONFIRMATION) {
            commande.changerStatut(StatutCommande.CONFIRMEE, auteur, "Acompte reçu : %d FCFA".formatted(saisie.montant()));
            evenements.publishEvent(new GestionCommandeService.CommandeConfirmee(commande.getId()));
        }
        journal.enregistrer("REGLEMENT_COMMANDE", "Commande", numero, null,
                Map.of("nature", saisie.nature().name(), "montant", saisie.montant(), "moyen", saisie.moyen().name()));
        commandeDepot.flush();
        return etat(commande);
    }

    /** Après réapprovisionnement : réserve les produits qui manquaient à l'acceptation. */
    @Transactional
    public Etat reserverStock(String numero) {
        Commande commande = verrouiller(numero);
        if (commande.getStatut() == StatutCommande.ANNULEE || commande.getStatut() == StatutCommande.REMBOURSEE) {
            throw new ConflitException("STATUT_INVALIDE", "Cette commande est annulée.");
        }
        stock.reserverLesManquants(commande);
        journal.enregistrer("STOCK_RESERVE", "Commande", numero, null, null);
        return etat(commande);
    }

    private Commande verrouiller(String numero) {
        Commande commande = commandeDepot.findByNumeroPourMiseAJour(numero)
                .orElseThrow(() -> new RessourceIntrouvableException("Commande", numero));
        if (commande.getModePaiement() != ModePaiement.SUR_DEVIS) {
            throw new ConflitException("COMMANDE_SANS_DEVIS", "Cette commande n'est pas issue d'un devis.");
        }
        return commande;
    }

    private Etat etat(Commande commande) {
        List<Reglement> reglements = jdbc.sql("""
                        select id, nature, montant, moyen, reference, auteur_nom, date_reglement from (
                            select id, nature, montant, moyen, reference, auteur_nom, date_paiement as date_reglement
                              from echeance_commande where commande_id = :c and statut = 'PAYEE'
                            union all
                            select id, nature, montant, moyen, reference, auteur_nom, date_reglement from reglement_commande
                             where commande_id = :c and nature = 'VISITE') versements
                         order by date_reglement, id
                        """)
                .param("c", commande.getId())
                .query((rs, i) -> new Reglement(rs.getLong(1), Nature.valueOf(rs.getString(2)), rs.getLong(3),
                        Moyen.valueOf(rs.getString(4)), rs.getString(5), rs.getString(6),
                        rs.getObject(7, OffsetDateTime.class).toInstant()))
                .list();
        // type-ligne: produit — seul le stock des produits peut manquer
        List<Produit> manquants = commande.lignesProduit().stream().filter(LigneCommande::isStockAReserver)
                .map(l -> new Produit(l.getId(), l.getNomProduit() + " " + l.getLibelleVariante(), l.getQuantite(),
                        l.getVariante().getStock()))
                .toList();
        long reste = resteDu(commande.getId());
        return new Etat(commande.getTotal(), commande.getTotal() - reste, reste, reglements, manquants);
    }
}
