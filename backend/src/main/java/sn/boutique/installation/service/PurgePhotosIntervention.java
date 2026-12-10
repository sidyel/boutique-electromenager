package sn.boutique.installation.service;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.contenu.depot.ParametresSiteDepot;
import sn.boutique.media.ProprietesMedias;
import sn.boutique.media.StockageMedia;

/**
 * Photos d'intervention arrivées au bout de leur durée de conservation : supprimées du stockage, puis de la base, avec
 * une trace au journal. Une suppression refusée par le stockage laisse la ligne en place : elle repart le lendemain.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PurgePhotosIntervention {

    private static final int LOT = 500;

    private final JdbcClient jdbc;
    private final StockageMedia stockage;
    private final ProprietesMedias medias;
    private final ParametresSiteDepot parametres;
    private final JournalAdministration journal;
    private final PlatformTransactionManager transactions;
    private final Clock horloge;

    /** @return le nombre de photos supprimées */
    @Scheduled(cron = "${boutique.planification.purge-photos-cron:0 20 4 * * *}", zone = "Africa/Dakar")
    public int purger() {
        int mois = parametres.lire().getConservationPhotosMois();
        OffsetDateTime limite = OffsetDateTime.ofInstant(horloge.instant(), ZoneOffset.UTC).minusMonths(mois);
        record Photo(UUID cle, long rendezVousId, String idPublic) {
        }
        List<Photo> expirees = jdbc.sql("""
                        select cle, rendez_vous_id, id_public from photo_intervention
                         where date_creation < :limite and id_public like :dossier order by date_creation limit :lot
                        """)
                // Une base recopiée d'un autre environnement ne fait jamais supprimer ses photos
                .param("limite", limite).param("lot", LOT).param("dossier", medias.dossierRacine() + "/%")
                .query((rs, i) -> new Photo(rs.getObject(1, UUID.class), rs.getLong(2), rs.getString(3)))
                .list();
        int supprimees = 0;
        for (Photo photo : expirees) {
            try {
                // Hors transaction : appel réseau
                stockage.supprimerPhotoPrivee(photo.idPublic());
            } catch (RuntimeException e) {
                log.warn("Photo d'intervention {} non supprimée du stockage, nouvel essai demain : {}", photo.idPublic(),
                        e.getMessage());
                continue;
            }
            new TransactionTemplate(transactions).executeWithoutResult(t -> {
                jdbc.sql("delete from photo_intervention where cle = :c").param("c", photo.cle()).update();
                journal.enregistrer("PHOTO_INTERVENTION_SUPPRIMEE", "PhotoIntervention", photo.cle(), null,
                        Map.of("rendezVous", photo.rendezVousId(), "conservationMois", mois));
            });
            supprimees++;
        }
        if (supprimees > 0) {
            log.info("{} photo(s) d'intervention supprimée(s) après {} mois", supprimees, mois);
        }
        return supprimees;
    }
}
