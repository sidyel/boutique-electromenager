package sn.boutique.echeancier;

import java.sql.Date;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Tâches du paiement en plusieurs fois : rappels avant l'échéance (et le jour même), puis constat des retards. */
@Slf4j
@Component
@RequiredArgsConstructor
public class TachesEcheancier {

    private record ARappeler(long echeanceId, long commandeId, String numero, String nom, String email, int rang,
                             long montant, java.time.LocalDate date, boolean jourJ) {
    }

    private final JdbcClient jdbc;
    private final ReglageEcheancierService reglages;
    private final EcheancierService echeancier;
    private final NotificationsEcheancier notifications;
    private final RetardsEcheancier retards;
    private final Clock horloge;

    /** Chaque matin à 9 h 15, heure de Dakar. @return rappels envoyés ou signalés */
    @Scheduled(cron = "${boutique.planification.rappels-echeances-cron:0 15 9 * * *}", zone = "Africa/Dakar")
    public int rappeler() {
        int avant = reglages.lire().rappelJoursAvant();
        var aujourdhui = echeancier.aujourdhui();
        List<ARappeler> liste = jdbc.sql("""
                        select e.id, c.id, c.numero, c.nom_client, c.email_client, e.rang, e.montant, e.date_echeance,
                               e.date_echeance = :j
                          from echeance_commande e join commande c on c.id = e.commande_id
                         where e.statut = 'A_PAYER' and e.date_echeance is not null
                           and c.mode_paiement in ('ACOMPTE_SOLDE', 'ECHELONNE')
                           and c.statut not in ('ANNULEE', 'REMBOURSEE', 'LIVREE', 'EN_ATTENTE_PAIEMENT')
                           and e.date_echeance between :j and :limite
                           and ((e.date_echeance > :j and e.rappel_avant_le is null)
                                or (e.date_echeance = :j and e.rappel_du_jour_le is null))
                         order by e.date_echeance, e.id
                        """)
                .param("j", Date.valueOf(aujourdhui)).param("limite", Date.valueOf(aujourdhui.plusDays(avant)))
                .query((rs, i) -> new ARappeler(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getInt(6), rs.getLong(7), rs.getDate(8).toLocalDate(), rs.getBoolean(9)))
                .list();
        int faits = 0;
        for (ARappeler r : liste) {
            String colonne = r.jourJ() ? "rappel_du_jour_le" : "rappel_avant_le";
            // Marqué d'abord : un rappel n'est jamais envoyé deux fois, même si l'e-mail tarde
            int marques = jdbc.sql("update echeance_commande set " + colonne + " = :m where id = :e and " + colonne + " is null")
                    .param("m", OffsetDateTime.ofInstant(horloge.instant(), ZoneOffset.UTC)).param("e", r.echeanceId()).update();
            if (marques == 1) {
                notifications.rappeler(r.commandeId(), r.numero(), r.nom(), r.email(), r.rang(), r.montant(), r.date(), r.jourJ());
                faits++;
            }
        }
        return faits;
    }

    /** Chaque matin à 9 h 45 : annule ce qui n'a rien reçu, met en « retard à traiter » ce que le client a déjà payé en partie. */
    @Scheduled(cron = "${boutique.planification.retards-echeances-cron:0 45 9 * * *}", zone = "Africa/Dakar")
    public int constaterLesRetards() {
        return retards.constater();
    }
}
