package sn.boutique.installation.service;

import java.sql.Date;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import sn.boutique.installation.modele.Creneau;

/**
 * Rappel la veille et relance des commandes livrées sans rendez-vous. Chaque envoi est d'abord revendiqué en base :
 * un second passage (ou une seconde instance) n'envoie pas deux fois.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TachesRendezVous {

    public static final Duration DELAI_RELANCE = Duration.ofDays(3);

    private final JdbcClient jdbc;
    private final NotificationsRendezVous notifications;
    private final Clock horloge;

    /** @return nombre de rendez-vous du lendemain traités */
    @Scheduled(cron = "${boutique.planification.rappels-rendez-vous-cron:0 0 10-20 * * *}", zone = "Africa/Dakar")
    public int rappeler() {
        LocalDate demain = LocalDate.ofInstant(horloge.instant(), Creneau.DAKAR).plusDays(1);
        List<Long> commandes = jdbc.sql("""
                        select commande_id from rendez_vous
                         where type = 'INSTALLATION' and statut = 'PREVU' and date_rdv = :d and rappel_envoye_le is null
                         order by id
                        """).param("d", Date.valueOf(demain)).query(Long.class).list();
        int traites = 0;
        for (Long commande : commandes) {
            if (revendiquer("rappel_envoye_le", commande)) {
                traites++;
                if (!notifications.rappeler(commande)) {
                    aAppeler(commande, "RAPPEL");
                }
            }
        }
        return traites;
    }

    /** Livrée depuis trois jours sans rendez-vous : e-mail de relance et passage dans la liste « à appeler ». */
    @Scheduled(cron = "${boutique.planification.relances-rendez-vous-cron:0 15 10 * * *}", zone = "Africa/Dakar")
    public int relancer() {
        List<Long> commandes = jdbc.sql("""
                        select r.commande_id from rendez_vous r
                          join commande c on c.id = r.commande_id
                         where r.type = 'INSTALLATION' and r.statut = 'A_FIXER' and r.relance_envoyee_le is null and c.statut = 'LIVREE'
                           and exists (select 1 from historique_statut_commande h
                                        where h.commande_id = c.id and h.nouveau_statut = 'LIVREE' and h.date_creation <= :limite)
                         order by r.id
                        """)
                .param("limite", OffsetDateTime.ofInstant(horloge.instant().minus(DELAI_RELANCE), ZoneOffset.UTC))
                .query(Long.class).list();
        int relances = 0;
        for (Long commande : commandes) {
            if (revendiquer("relance_envoyee_le", commande)) {
                relances++;
                notifications.relancer(commande);
                aAppeler(commande, "SANS_RENDEZ_VOUS");
            }
        }
        return relances;
    }

    private boolean revendiquer(String colonne, long commandeId) {
        // colonne : constante du code, jamais une saisie
        return jdbc.sql("update rendez_vous set " + colonne + " = :m where commande_id = :c and type = 'INSTALLATION' and " + colonne + " is null")
                .param("m", OffsetDateTime.ofInstant(horloge.instant(), ZoneOffset.UTC)).param("c", commandeId).update() == 1;
    }

    private void aAppeler(long commandeId, String motif) {
        jdbc.sql("update rendez_vous set a_appeler = :a where commande_id = :c and type = 'INSTALLATION'").param("a", motif).param("c", commandeId).update();
    }
}
