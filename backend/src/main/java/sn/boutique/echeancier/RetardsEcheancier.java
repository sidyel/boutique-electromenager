package sn.boutique.echeancier;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.commande.depot.CommandeDepot;
import sn.boutique.commande.modele.Commande;
import sn.boutique.commande.modele.MotifAnnulation;
import sn.boutique.commande.modele.StatutCommande;
import sn.boutique.commande.service.GestionCommandeService;
import sn.boutique.noyau.alerte.AlerteAdminService;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;
import sn.boutique.noyau.format.FormatFcfa;

/**
 * Échéances impayées. Après le délai de grâce :
 * <ul>
 *   <li>aucune somme n'a été versée : la commande est annulée automatiquement, le stock remis en vente ;</li>
 *   <li>le client a déjà payé quelque chose : <strong>aucune annulation automatique</strong>. La commande passe en
 *   « retard à traiter » (appel téléphonique) et l'administration décide, avec double authentification et journal :
 *   prolonger l'échéance, ou annuler et rembourser les sommes versées moins les frais de dossier annoncés.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RetardsEcheancier {

    public static final String MESSAGE_ANNULATION_AUTOMATIQUE = "Échéance non payée après le délai de grâce : commande annulée";
    private static final int PROLONGATION_MAX_JOURS = 60;

    public record Retard(String numero, String client, String telephone, String mode, long total, long verse,
                         long resteDu, int rang, long montant, LocalDate dateEcheance, int joursDeRetard,
                         Instant retardDepuis) {
    }

    public record Remboursement(long id, String numero, String client, String telephone, long verse, long fraisRetenus,
                                long aRembourser, String statut, String motif, String decidePar, Instant dateDecision,
                                String reference) {
    }

    public record Prolongation(long echeanceId, LocalDate nouvelleDate, String motif) {
    }

    public record Annulation(String motif) {
    }

    private final JdbcClient jdbc;
    private final CommandeDepot commandeDepot;
    private final EcheancierService echeancier;
    private final ReglageEcheancierService reglages;
    private final GestionCommandeService gestion;
    private final AlerteAdminService alertes;
    private final JournalAdministration journal;
    private final Clock horloge;

    // ------------------------------------------------------------------ constat (tâche planifiée)

    /** Constate les retards : annule ce qui n'a rien reçu, signale le reste. @return commandes passées en retard */
    @Transactional
    public int constater() {
        int grace = reglages.lire().joursDeGrace();
        LocalDate aujourdhui = echeancier.aujourdhui();
        List<String> numeros = jdbc.sql("""
                        select c.numero from commande c
                         where c.mode_paiement in ('ACOMPTE_SOLDE', 'ECHELONNE') and c.retard_depuis is null
                           and c.statut not in ('ANNULEE', 'REMBOURSEE', 'LIVREE')
                           and exists (select 1 from echeance_commande e where e.commande_id = c.id and e.statut = 'A_PAYER'
                                          and e.date_echeance is not null and e.date_echeance + :grace < :j)
                        """)
                .param("grace", grace).param("j", java.sql.Date.valueOf(aujourdhui)).query(String.class).list();
        int enRetard = 0;
        for (String numero : numeros) {
            Commande commande = commandeDepot.findByNumeroPourMiseAJour(numero).orElse(null);
            if (commande == null || commande.getRetardDepuis() != null
                    || commande.getStatut() == StatutCommande.ANNULEE || commande.getStatut() == StatutCommande.REMBOURSEE) {
                continue;
            }
            if (echeancier.verse(commande.getId()) == 0) {
                if (commande.getStatut() == StatutCommande.EN_ATTENTE_PAIEMENT) {
                    gestion.annulerVerrouillee(commande, GestionCommandeService.AUTEUR_SYSTEME, MotifAnnulation.DELAI_DEPASSE,
                            MESSAGE_ANNULATION_AUTOMATIQUE);
                }
                continue;
            }
            commande.setRetardDepuis(horloge.instant());
            enRetard++;
            alertes.signaler("Retard à traiter : commande " + numero,
                    "Une échéance de la commande %s est impayée après le délai de grâce alors que le client a déjà versé %s. "
                            .formatted(numero, FormatFcfa.formater(echeancier.verse(commande.getId())))
                            + "Appelez-le, puis décidez dans « Retards à traiter » : prolonger, ou annuler et rembourser.");
        }
        return enRetard;
    }

    // ------------------------------------------------------------------ liste

    @Transactional(readOnly = true)
    public List<Retard> aTraiter() {
        LocalDate aujourdhui = echeancier.aujourdhui();
        return jdbc.sql("""
                        select c.numero, c.nom_client, c.telephone_client, c.mode_paiement, c.total, c.retard_depuis,
                               coalesce((select sum(p.montant) from echeance_commande p where p.commande_id = c.id
                                          and p.statut = 'PAYEE'), 0),
                               e.rang, e.montant, e.date_echeance
                          from commande c
                          join lateral (select * from echeance_commande x where x.commande_id = c.id and x.statut = 'A_PAYER'
                                           and x.date_echeance is not null order by x.rang limit 1) e on true
                         where c.retard_depuis is not null and c.statut not in ('ANNULEE', 'REMBOURSEE', 'LIVREE')
                         order by c.retard_depuis
                        """)
                .query((rs, i) -> {
                    LocalDate echeance = rs.getDate(10).toLocalDate();
                    long verse = rs.getLong(7);
                    return new Retard(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getLong(5),
                            verse, Math.max(0, rs.getLong(5) - verse), rs.getInt(8), rs.getLong(9), echeance,
                            (int) java.time.temporal.ChronoUnit.DAYS.between(echeance, aujourdhui),
                            rs.getObject(6, OffsetDateTime.class).toInstant());
                }).list();
    }

    // ------------------------------------------------------------------ décisions de l'administration

    /** Repousse l'échéance impayée : le retard est levé, les rappels repartent. */
    @Transactional
    public void prolonger(String numero, Prolongation p, String auteur) {
        Commande commande = verrouiller(numero);
        LocalDate aujourdhui = echeancier.aujourdhui();
        if (p.nouvelleDate() == null || !p.nouvelleDate().isAfter(aujourdhui)
                || p.nouvelleDate().isAfter(aujourdhui.plusDays(PROLONGATION_MAX_JOURS))) {
            throw new RegleMetierException("DATE_INVALIDE", "Choisissez une date dans les %d prochains jours."
                    .formatted(PROLONGATION_MAX_JOURS));
        }
        if (p.motif() == null || p.motif().isBlank()) {
            throw new RegleMetierException("MOTIF_REQUIS", "Indiquez pourquoi l'échéance est prolongée.");
        }
        LocalDate avant = jdbc.sql("select date_echeance from echeance_commande where id = :e and commande_id = :c and statut = 'A_PAYER'")
                .param("e", p.echeanceId()).param("c", commande.getId()).query(java.sql.Date.class).optional()
                .map(java.sql.Date::toLocalDate).orElseThrow(() -> new ConflitException("ECHEANCE_DEJA_PAYEE",
                        "Cette échéance n'est plus à payer."));
        jdbc.sql("update echeance_commande set date_echeance = :d, rappel_avant_le = null, rappel_du_jour_le = null where id = :e")
                .param("d", java.sql.Date.valueOf(p.nouvelleDate())).param("e", p.echeanceId()).update();
        commande.setRetardDepuis(null);
        journal.enregistrer("PROLONGATION_ECHEANCE", "Commande", numero, Map.of("echeance", p.echeanceId(), "date", String.valueOf(avant)),
                Map.of("echeance", p.echeanceId(), "date", p.nouvelleDate().toString(), "motif", p.motif().strip()));
    }

    /** Annule la commande, remet le stock en vente et inscrit ce qui est à rendre (versé moins les frais de dossier). */
    @Transactional
    public Remboursement annulerEtRembourser(String numero, Annulation a, String auteur) {
        if (a.motif() == null || a.motif().isBlank()) {
            throw new RegleMetierException("MOTIF_REQUIS", "Indiquez le motif de l'annulation.");
        }
        return annuler(verrouiller(numero), a.motif(), auteur, reglages.lire().fraisDossier(), "Échéance impayée : ");
    }

    /**
     * Même annulation, avec un plafond de frais retenus et un préfixe de motif choisis par l'appelant (vente sur
     * commande : aucun frais, « Sur commande : … »).
     */
    @Transactional
    public Remboursement annulerEtRembourser(String numero, String motifSaisi, String auteur, long fraisMax, String prefixe) {
        // Sans retard constaté : la décision vient d'ailleurs (vente sur commande : report du fournisseur)
        Commande commande = commandeDepot.findByNumeroPourMiseAJour(numero)
                .filter(c -> c.getModePaiement().avecEcheancier())
                .orElseThrow(() -> new RessourceIntrouvableException("Commande", numero));
        return annuler(commande, motifSaisi, auteur, fraisMax, prefixe);
    }

    private Remboursement annuler(Commande commande, String motifSaisi, String auteur, long fraisMax, String prefixe) {
        String numero = commande.getNumero();
        if (commande.getStatut() != StatutCommande.CONFIRMEE && commande.getStatut() != StatutCommande.EN_ATTENTE_PAIEMENT) {
            throw new ConflitException("STATUT_INVALIDE", "Cette commande est déjà en préparation ou expédiée : elle ne s'annule plus ici, "
                    + "traitez-la par un retour client.");
        }
        long verse = echeancier.verse(commande.getId());
        long frais = Math.min(fraisMax, verse);
        String motif = motifSaisi.strip();
        gestion.annulerVerrouillee(commande, auteur, MotifAnnulation.AUTRE, prefixe + motif);
        jdbc.sql("update echeance_commande set statut = 'ANNULEE' where commande_id = :c and statut = 'A_PAYER'")
                .param("c", commande.getId()).update();
        commande.setRetardDepuis(null);
        if (verse > 0) {
            jdbc.sql("""
                            insert into remboursement_echeancier (commande_id, verse, frais_retenus, a_rembourser, motif, decide_par,
                                date_decision)
                            values (:c, :v, :f, :a, :m, :p, :d)
                            """)
                    .param("c", commande.getId()).param("v", verse).param("f", frais).param("a", verse - frais)
                    .param("m", motif).param("p", auteur).param("d", OffsetDateTime.ofInstant(horloge.instant(), ZoneOffset.UTC))
                    .update();
            alertes.signaler("Remboursement à faire : commande " + numero,
                    "La commande %s est annulée : %s à rembourser au client (%s versés, %s de frais de dossier retenus)."
                            .formatted(numero, FormatFcfa.formater(verse - frais), FormatFcfa.formater(verse), FormatFcfa.formater(frais)));
        }
        journal.enregistrer("ANNULATION_ECHEANCIER", "Commande", numero, null,
                Map.of("motif", motif, "verse", verse, "fraisRetenus", frais));
        return remboursements().stream().filter(r -> r.numero().equals(numero)).findFirst().orElse(null);
    }

    @Transactional(readOnly = true)
    public List<Remboursement> remboursements() {
        return jdbc.sql("""
                        select r.id, c.numero, c.nom_client, c.telephone_client, r.verse, r.frais_retenus, r.a_rembourser, r.statut,
                               r.motif, r.decide_par, r.date_decision, r.reference
                          from remboursement_echeancier r join commande c on c.id = r.commande_id
                         order by (r.statut = 'A_FAIRE') desc, r.date_decision desc
                        """)
                .query((rs, i) -> new Remboursement(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getLong(5), rs.getLong(6), rs.getLong(7), rs.getString(8), rs.getString(9), rs.getString(10),
                        rs.getObject(11, OffsetDateTime.class).toInstant(), rs.getString(12)))
                .list();
    }

    /** L'équipe a rendu l'argent (virement, mobile money) : la référence de l'opération est gardée. */
    @Transactional
    public void marquerRembourse(long id, String reference, String auteur) {
        if (reference == null || reference.isBlank()) {
            throw new RegleMetierException("REFERENCE_REQUISE", "Indiquez la référence du remboursement.");
        }
        int lignes = jdbc.sql("""
                        update remboursement_echeancier set statut = 'FAIT', fait_par = :a, date_fait = :d, reference = :r
                         where id = :i and statut = 'A_FAIRE'
                        """)
                .param("a", auteur).param("d", OffsetDateTime.ofInstant(horloge.instant(), ZoneOffset.UTC))
                .param("r", reference.strip()).param("i", id).update();
        if (lignes == 0) {
            throw new ConflitException("DEJA_REMBOURSE", "Ce remboursement est déjà fait, ou n'existe pas.");
        }
        journal.enregistrer("REMBOURSEMENT_ECHEANCIER", "RemboursementEcheancier", id, null, Map.of("reference", reference.strip()));
    }

    private Commande verrouiller(String numero) {
        Commande commande = commandeDepot.findByNumeroPourMiseAJour(numero)
                .orElseThrow(() -> new RessourceIntrouvableException("Commande", numero));
        if (!commande.getModePaiement().avecEcheancier()) {
            throw new ConflitException("COMMANDE_SANS_ECHEANCIER", "Cette commande n'a pas d'échéancier.");
        }
        if (commande.getRetardDepuis() == null) {
            throw new ConflitException("PAS_EN_RETARD", "Cette commande n'est pas en retard à traiter.");
        }
        return commande;
    }
}
