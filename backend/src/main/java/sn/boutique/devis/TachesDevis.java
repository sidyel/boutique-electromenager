package sn.boutique.devis;

import java.sql.Date;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import sn.boutique.noyau.alerte.AlerteAdminService;

/** Expiration des devis à la fin de leur validité, et relance cinq jours avant. */
@Component
@RequiredArgsConstructor
public class TachesDevis {

    static final int JOURS_AVANT_RELANCE = 5;

    private final JdbcClient jdbc;
    private final DevisService devis;
    private final NotificationsDevis notifications;
    private final AlerteAdminService alertes;
    private final Clock horloge;

    @Scheduled(cron = "${boutique.planification.expiration-devis-cron:0 5 * * * *}", zone = "Africa/Dakar")
    public int expirer() {
        record Expire(long id, Long demandeId) {
        }
        List<Expire> expires = jdbc.sql("""
                        update devis set statut = 'EXPIRE', date_modification = :m, version = version + 1
                         where statut = 'ENVOYE' and valable_jusqua < :j
                        returning id, case when remplace_le is null then demande_id end
                        """)
                .param("m", maintenant()).param("j", Date.valueOf(devis.aujourdhui()))
                .query((rs, i) -> new Expire(rs.getLong(1), rs.getObject(2, Long.class))).list();
        expires.forEach(e -> devis.statutDemande(e.demandeId(), "EXPIREE"));
        return expires.size();
    }

    @Scheduled(cron = "${boutique.planification.relances-devis-cron:0 30 10 * * *}", zone = "Africa/Dakar")
    public int relancer() {
        record ARelancer(long id, String numero) {
        }
        List<ARelancer> liste = jdbc.sql("""
                        update devis set relance_envoyee_le = :m
                         where statut = 'ENVOYE' and remplace_le is null and relance_envoyee_le is null
                           and valable_jusqua between :j and :limite
                        returning id, numero
                        """)
                .param("m", maintenant()).param("j", Date.valueOf(devis.aujourdhui()))
                .param("limite", Date.valueOf(devis.aujourdhui().plusDays(JOURS_AVANT_RELANCE)))
                .query((rs, i) -> new ARelancer(rs.getLong(1), rs.getString(2))).list();
        for (ARelancer r : liste) {
            if (!notifications.relancer(r.id())) {
                alertes.signaler("Devis à relancer par téléphone : " + r.numero(),
                        "Le devis %s expire bientôt et le client n'a pas d'adresse e-mail.".formatted(r.numero()));
            }
        }
        return liste.size();
    }

    private OffsetDateTime maintenant() {
        return OffsetDateTime.ofInstant(horloge.instant(), ZoneOffset.UTC);
    }
}
