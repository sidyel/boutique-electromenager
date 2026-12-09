package sn.boutique.installation.service;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import sn.boutique.installation.dto.InterventionDto.DemandePhoto;
import sn.boutique.installation.dto.InterventionDto.Moment;
import sn.boutique.installation.dto.InterventionDto.Photo;
import sn.boutique.media.ProprietesMedias;
import sn.boutique.media.StockageMedia;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/**
 * Photos avant et après : envoi signé directement vers le stockage, en mode authentifié. Elles ne sont jamais
 * publiques : chaque lecture reçoit une adresse temporaire. La clé choisie par le téléphone désigne un seul fichier :
 * un envoi répété retombe sur le même.
 */
@Service
@RequiredArgsConstructor
public class PhotosInterventionService {

    static final int PHOTOS_MAXIMUM = 12;
    private static final java.time.Duration DUREE_ADRESSE = java.time.Duration.ofMinutes(15);

    /** @param envoi null si la photo est déjà arrivée : le téléphone n'a plus rien à faire */
    public record PreparationEnvoi(boolean dejaRecue, StockageMedia.SignatureEnvoi envoi) {
    }

    private final JdbcClient jdbc;
    private final StockageMedia stockage;
    private final ProprietesMedias proprietes;
    private final Clock horloge;

    public PreparationEnvoi preparer(long technicienId, long rendezVousId, DemandePhoto demande) {
        exigerIntervention(technicienId, rendezVousId);
        String idPublic = proprietes.dossierRacine() + "/interventions/" + rendezVousId + "/" + demande.cle();
        long autres = jdbc.sql("select count(*) from photo_intervention where rendez_vous_id = :r and cle <> :c")
                .param("r", rendezVousId).param("c", demande.cle()).query(Long.class).single();
        if (autres >= PHOTOS_MAXIMUM) {
            throw new RegleMetierException("TROP_DE_PHOTOS", "Douze photos au maximum par intervention.");
        }
        jdbc.sql("""
                        insert into photo_intervention (cle, rendez_vous_id, technicien_id, moment, id_public, date_creation)
                        values (:c, :r, :t, :m, :p, :d) on conflict (cle) do nothing
                        """)
                .param("c", demande.cle()).param("r", rendezVousId).param("t", technicienId).param("m", demande.moment().name())
                .param("p", idPublic).param("d", maintenant()).update();
        Ligne ligne = ligne(rendezVousId, demande.cle());
        return ligne.recue() ? new PreparationEnvoi(true, null)
                : new PreparationEnvoi(false, stockage.signerEnvoiPhotoPrivee(ligne.idPublic(), horloge.instant()));
    }

    /** Le téléphone a envoyé le fichier : on vérifie qu'il est bien là. Sans transaction (appel au stockage). */
    public void confirmer(long technicienId, long rendezVousId, UUID cle) {
        exigerIntervention(technicienId, rendezVousId);
        Ligne ligne = ligne(rendezVousId, cle);
        if (ligne.recue()) {
            return;
        }
        var media = stockage.lirePhotoPrivee(ligne.idPublic()).orElseThrow(() -> new ConflitException("PHOTO_ABSENTE",
                "La photo n'est pas arrivée : elle sera renvoyée."));
        jdbc.sql("update photo_intervention set version_media = :v, format = :f, octets = :o, date_envoi = :d where cle = :c")
                .param("v", media.version()).param("f", media.format()).param("o", media.octets()).param("d", maintenant())
                .param("c", cle).update();
    }

    public List<Photo> lister(long rendezVousId) {
        return jdbc.sql("""
                        select cle, moment, id_public, version_media, format, octets from photo_intervention
                         where rendez_vous_id = :r and date_envoi is not null order by moment desc, date_creation
                        """)
                .param("r", rendezVousId)
                .query((rs, i) -> new Photo(rs.getObject(1, UUID.class), Moment.valueOf(rs.getString(2)),
                        stockage.urlPhotoPrivee(new StockageMedia.MediaStocke(rs.getString(3), rs.getLong(4), rs.getString(5),
                                null, null, rs.getLong(6)), horloge.instant().plus(DUREE_ADRESSE))))
                .list();
    }

    private record Ligne(String idPublic, boolean recue) {
    }

    private Ligne ligne(long rendezVousId, UUID cle) {
        return jdbc.sql("select id_public, date_envoi is not null from photo_intervention where cle = :c and rendez_vous_id = :r")
                .param("c", cle).param("r", rendezVousId).query((rs, i) -> new Ligne(rs.getString(1), rs.getBoolean(2)))
                .optional().orElseThrow(() -> new RessourceIntrouvableException("Photo", cle));
    }

    private void exigerIntervention(long technicienId, long rendezVousId) {
        if (jdbc.sql("select count(*) from rendez_vous where id = :r and technicien_id = :t and statut = 'PREVU'")
                .param("r", rendezVousId).param("t", technicienId).query(Long.class).single() == 0) {
            throw new RessourceIntrouvableException("Intervention", rendezVousId);
        }
    }

    private OffsetDateTime maintenant() {
        return OffsetDateTime.ofInstant(horloge.instant(), ZoneOffset.UTC);
    }
}
