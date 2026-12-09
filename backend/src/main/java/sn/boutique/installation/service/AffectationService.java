package sn.boutique.installation.service;

import java.sql.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.installation.modele.StatutRendezVous;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/**
 * Affectation d'un technicien à un rendez-vous (le planning complet viendra avec E2d). Un technicien n'a jamais deux
 * interventions sur le même créneau ; une intervention d'une journée occupe les deux.
 */
@Service
@RequiredArgsConstructor
public class AffectationService {

    public record Technicien(long id, String nom) {
    }

    private final JdbcClient jdbc;
    private final RendezVousService rendezVous;
    private final JournalAdministration journal;

    @Transactional(readOnly = true)
    public List<Technicien> techniciens() {
        return jdbc.sql("select id, trim(prenom || ' ' || nom) from utilisateur where role = 'TECHNICIEN' and actif order by 2")
                .query((rs, i) -> new Technicien(rs.getLong(1), rs.getString(2))).list();
    }

    /** @param technicienId null pour retirer l'affectation */
    @Transactional
    public void affecter(long commandeId, Long technicienId) {
        var etat = rendezVous.trouver(commandeId).orElseThrow(() -> new RessourceIntrouvableException("Rendez-vous", commandeId));
        if (etat.statut() != StatutRendezVous.PREVU) {
            throw new ConflitException("RENDEZ_VOUS_NON_PREVU", "Fixez d'abord la date du rendez-vous.");
        }
        String etape = jdbc.sql("select etape from intervention where rendez_vous_id = :r").param("r", etat.id())
                .query(String.class).optional().orElse(null);
        if (etape != null && !"IMPOSSIBLE".equals(etape)) {
            throw new ConflitException("INTERVENTION_COMMENCEE", "L'intervention a commencé : le technicien ne change plus.");
        }
        Long ancien = jdbc.sql("select technicien_id from rendez_vous where id = :r").param("r", etat.id())
                .query((rs, i) -> (Long) rs.getObject(1, Long.class)).list().getFirst();
        if (technicienId != null) {
            String nom = jdbc.sql("select trim(prenom || ' ' || nom) from utilisateur where id = :i and role = 'TECHNICIEN' and actif")
                    .param("i", technicienId).query(String.class).optional().orElseThrow(() -> new RegleMetierException(
                            "TECHNICIEN_INVALIDE", "Choisissez un technicien actif."));
            // un seul à la fois par technicien et par jour : la disponibilité est relue après le verrou
            jdbc.sql("select pg_advisory_xact_lock(hashtext(:cle))").param("cle", "tech:" + technicienId + ":" + etat.date())
                    .query((rs, i) -> 0).list();
            String conflit = jdbc.sql("""
                            select c.numero from rendez_vous r join commande c on c.id = r.commande_id
                             where r.technicien_id = :t and r.statut = 'PREVU' and r.date_rdv = :d and r.id <> :r
                               and (r.duree_creneaux > 1 or :duree > 1 or r.creneau = :c)
                             limit 1
                            """)
                    .param("t", technicienId).param("d", Date.valueOf(etat.date())).param("r", etat.id())
                    .param("duree", etat.duree()).param("c", etat.creneau().name()).query(String.class).optional().orElse(null);
            if (conflit != null) {
                throw new ConflitException("TECHNICIEN_OCCUPE",
                        "%s a déjà une intervention sur ce créneau (commande %s).".formatted(nom, conflit));
            }
        }
        jdbc.sql("delete from intervention where rendez_vous_id = :r and etape = 'IMPOSSIBLE'").param("r", etat.id()).update();
        jdbc.sql("update rendez_vous set technicien_id = :t where id = :r").param("t", technicienId, java.sql.Types.BIGINT)
                .param("r", etat.id()).update();
        Map<String, Object> avant = new LinkedHashMap<>();
        avant.put("technicien", ancien);
        Map<String, Object> apres = new LinkedHashMap<>();
        apres.put("technicien", technicienId);
        journal.enregistrer("TECHNICIEN_AFFECTE", "RendezVous", etat.numero(), avant, apres);
    }
}
