package sn.boutique.commande.facture;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.commande.depot.CommandeDepot;
import sn.boutique.commande.facture.AvoirDepot.AvoirArchive;
import sn.boutique.commande.facture.AvoirService.AvoirRequete;
import sn.boutique.commande.facture.EncaissementService.MoyenEncaissement;
import sn.boutique.commande.modele.Commande;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/**
 * Écarts d'encaissement (commande livrée, payée à la livraison, moins encaissée que facturée) : liste des commandes à
 * régulariser et régularisation par un encaissement complémentaire ou par un avoir.
 * <p>
 * « Ouvert » : {@code ecart_encaissement > 0} et pas de date de régularisation. L'écart diminue à chaque
 * régularisation partielle ; à zéro, la date de régularisation est posée et la commande sort de la liste.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EcartEncaissementService {

    /** Une commande à régulariser. {@code motif} : celui saisi à la livraison. */
    public record EcartAFaire(String numero, String nomClient, long total, long montantRecu, long ecart,
                              String motif, String motifPrecision, String encaissePar, Instant dateEncaissement) {
    }

    public record ComplementRequete(
            @NotNull(message = "Le montant est obligatoire") @Min(value = 1, message = "Le montant doit être positif") Long montant,
            @NotNull(message = "Le moyen d'encaissement est obligatoire") MoyenEncaissement moyen,
            @Size(max = 200) String moyenPrecision,
            @Size(max = 120) String encaissePar) {
    }

    /** Écart clôturé en perte : consultable, et repris dans l'export comptable de la période. */
    public record EcartCloture(String numero, String nomClient, long total, long montantRecu, long perte, String motif,
                               String cloturePar, Instant clotureLe) {
    }

    public record CloturePerteRequete(
            @jakarta.validation.constraints.NotBlank(message = "Le motif est obligatoire")
            @Size(max = 500, message = "Le motif ne doit pas dépasser 500 caractères") String motif) {
    }

    /** {@code surplusARendre} : part de l'avoir qui dépasse l'écart (le client doit récupérer cet argent). */
    public record Regularisation(String numero, long ecartRestant, boolean regularise, AvoirArchive avoir,
                                 long surplusARendre) {
    }

    private final CommandeDepot commandeDepot;
    private final RemiseClientService remises;
    private final AvoirService avoirService;
    private final FactureDepot factureDepot;
    private final JdbcClient jdbc;
    private final Clock horloge;

    @Transactional(readOnly = true)
    public List<EcartAFaire> lister() {
        // type-ligne: tous — le total encaissable à la livraison ne compte pas les suppléments facturés à part
        return jdbc.sql("""
                        select c.numero, c.nom_client, c.total - coalesce((select sum(s.total_ligne) from ligne_commande s where s.commande_id = c.id and s.type = 'SUPPLEMENT'), 0) as total, c.ecart_encaissement,
                               (select coalesce(sum(e.montant), 0) from encaissement e where e.commande_id = c.id) as recu,
                               m.motif_ecart, m.motif_ecart_precision, m.encaisse_par_nom, m.date_encaissement
                          from commande c
                          left join lateral (select e.motif_ecart, e.motif_ecart_precision, e.encaisse_par_nom,
                                                    e.date_encaissement
                                               from encaissement e
                                              where e.commande_id = c.id and e.motif_ecart is not null
                                              order by e.id limit 1) m on true
                         where c.ecart_encaissement > 0 and c.ecart_regularise_le is null
                         order by c.id
                        """)
                .query((rs, i) -> new EcartAFaire(rs.getString("numero"), rs.getString("nom_client"), rs.getLong("total"),
                        rs.getLong("recu"), rs.getLong("ecart_encaissement"), rs.getString("motif_ecart"),
                        rs.getString("motif_ecart_precision"), rs.getString("encaisse_par_nom"),
                        rs.getTimestamp("date_encaissement") == null ? null
                                : rs.getTimestamp("date_encaissement").toInstant()))
                .list();
    }

    /**
     * Un avoir (ou un retour) sur une commande qui a un écart ouvert absorbe d'abord l'écart : le client n'avait pas
     * tout payé, on ne lui rend que le surplus.
     *
     * @return la part de l'avoir absorbée par l'écart
     */
    long absorber(Commande commande, long montantAvoir, Instant maintenant) {
        long ouvert = ecartOuvert(commande);
        if (ouvert <= 0) {
            return 0;
        }
        long absorbe = Math.min(ouvert, montantAvoir);
        diminuer(commande, absorbe, maintenant);
        return absorbe;
    }

    @Transactional
    public Regularisation regulariserParAvoir(String numero, String auteur, AvoirRequete requete) {
        Commande commande = commandeAvecEcart(numero);
        var facture = factureDepot.trouverParCommande(commande.getId()).orElseThrow(
                () -> new ConflitException("FACTURE_ABSENTE", "Cette commande n'a pas de facture."));
        AvoirArchive avoir = avoirService.emettre(facture.numero(), auteur, requete);
        long absorbe = absorber(commande, avoir.totalTtc(), horloge.instant());
        long surplus = avoir.totalTtc() - absorbe;
        if (surplus > 0) {
            remises.creer(commande.getId(), avoir.numero(), surplus);
        }
        log.info("Écart de {} régularisé par l'avoir {} ({} FCFA absorbés)", numero, avoir.numero(), absorbe);
        return resultat(commande, avoir, surplus);
    }

    @Transactional
    public Regularisation encaisserComplement(String numero, String auteur, Long auteurId, ComplementRequete requete) {
        Commande commande = commandeAvecEcart(numero);
        long ouvert = ecartOuvert(commande);
        if (requete.montant() > ouvert) {
            throw new RegleMetierException("MONTANT_SUPERIEUR_A_L_ECART",
                    "Le montant (%d FCFA) dépasse l'écart restant à régulariser (%d FCFA)."
                            .formatted(requete.montant(), ouvert));
        }
        String precision = requete.moyenPrecision() == null || requete.moyenPrecision().isBlank() ? null
                : requete.moyenPrecision().strip();
        if (requete.moyen() == MoyenEncaissement.AUTRE && precision == null) {
            throw new RegleMetierException("MOYEN_A_PRECISER", "Précisez le moyen de paiement « autre ».");
        }
        String par = requete.encaissePar() == null || requete.encaissePar().isBlank() ? auteur
                : requete.encaissePar().strip();
        Instant maintenant = horloge.instant();
        jdbc.sql("""
                        insert into encaissement (commande_id, montant, moyen, moyen_precision, encaisse_par_id,
                            encaisse_par_nom, date_encaissement)
                        values (:commande, :montant, :moyen, :precision, :auteurId, :nom, :date)
                        """)
                .param("commande", commande.getId()).param("montant", requete.montant())
                .param("moyen", requete.moyen().name()).param("precision", precision).param("auteurId", auteurId)
                .param("nom", par).param("date", java.sql.Timestamp.from(maintenant)).update();
        diminuer(commande, requete.montant(), maintenant);
        log.info("Écart de {} : encaissement complémentaire de {} FCFA par {}", numero, requete.montant(), auteur);
        return resultat(commande, null, 0);
    }

    /**
     * Clôture l'écart en perte, sans avoir : pour un petit écart de monnaie qu'on ne récupérera pas. Le montant perdu, le
     * motif, l'auteur et la date sont conservés ; l'écart actif retombe à zéro.
     */
    @Transactional
    public Regularisation cloturerEnPerte(String numero, String auteur, CloturePerteRequete requete) {
        Commande commande = commandeAvecEcart(numero);
        Instant maintenant = horloge.instant();
        long perte = ecartOuvert(commande);
        commande.setEcartPerteMontant(perte);
        commande.setEcartPerteMotif(requete.motif().strip());
        commande.setEcartPertePar(auteur);
        commande.setEcartPerteLe(maintenant);
        diminuer(commande, perte, maintenant);
        log.info("Écart de {} clôturé en perte ({} FCFA) par {}", numero, perte, auteur);
        return resultat(commande, null, 0);
    }

    @Transactional(readOnly = true)
    public List<EcartCloture> listerClotures() {
        // type-ligne: tous — le total encaissable à la livraison ne compte pas les suppléments facturés à part
        return jdbc.sql("""
                        select c.numero, c.nom_client, c.total - coalesce((select sum(s.total_ligne) from ligne_commande s where s.commande_id = c.id and s.type = 'SUPPLEMENT'), 0) as total, c.ecart_perte_montant, c.ecart_perte_motif,
                               c.ecart_perte_par, c.ecart_perte_le,
                               (select coalesce(sum(e.montant), 0) from encaissement e where e.commande_id = c.id) as recu
                          from commande c
                         where c.ecart_perte_montant is not null
                         order by c.ecart_perte_le desc limit 200
                        """)
                .query((rs, i) -> new EcartCloture(rs.getString("numero"), rs.getString("nom_client"), rs.getLong("total"),
                        rs.getLong("recu"), rs.getLong("ecart_perte_montant"), rs.getString("ecart_perte_motif"),
                        rs.getString("ecart_perte_par"), rs.getTimestamp("ecart_perte_le").toInstant()))
                .list();
    }

    private Commande commandeAvecEcart(String numero) {
        Commande commande = commandeDepot.findByNumeroPourMiseAJour(numero)
                .orElseThrow(() -> new RessourceIntrouvableException("Commande", numero));
        if (ecartOuvert(commande) <= 0) {
            throw new ConflitException("AUCUN_ECART", "Cette commande n'a aucun écart d'encaissement à régulariser.");
        }
        return commande;
    }

    private static long ecartOuvert(Commande c) {
        return c.getEcartRegulariseLe() == null ? c.getEcartEncaissement() : 0;
    }

    private static void diminuer(Commande commande, long montant, Instant maintenant) {
        long reste = commande.getEcartEncaissement() - montant;
        commande.setEcartEncaissement(reste);
        if (reste == 0) {
            commande.setEcartRegulariseLe(maintenant);
        }
    }

    private static Regularisation resultat(Commande c, AvoirArchive avoir, long surplus) {
        return new Regularisation(c.getNumero(), ecartOuvert(c), c.getEcartRegulariseLe() != null, avoir, surplus);
    }
}
