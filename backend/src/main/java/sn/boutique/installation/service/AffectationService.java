package sn.boutique.installation.service;

import java.sql.Date;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.installation.modele.StatutRendezVous;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/**
 * Affectation manuelle d'un technicien, avec suggestion. Un technicien n'a jamais deux interventions sur le même
 * créneau et n'est pas affecté un jour d'absence. Sans la compétence, il faut forcer, et c'est tracé.
 */
@Service
@RequiredArgsConstructor
public class AffectationService {

    /**
     * @param couvreZone          la zone du rendez-vous fait partie des siennes
     * @param interventionsDuJour sa charge ce jour-là, hors ce rendez-vous
     * @param occupePar           commande qui occupe déjà le créneau, ou null
     */
    public record Candidat(long id, String nom, boolean couvreZone, int interventionsDuJour, boolean absent,
                           String occupePar, List<String> competencesManquantes) {

        /** Libre, présent et compétent : seul cas proposé. */
        @JsonProperty("propose")
        public boolean propose() {
            return !absent && occupePar == null && competencesManquantes.isEmpty();
        }
    }

    private final JdbcClient jdbc;
    private final RendezVousService rendezVous;
    private final AgendaTechniciens agenda;
    private final JournalAdministration journal;
    private final ApplicationEventPublisher evenements;

    /** Tous les techniciens actifs, les proposés d'abord : zone couverte, puis le moins chargé ce jour-là. */
    @Transactional(readOnly = true)
    public List<Candidat> suggestions(long commandeId) {
        var etat = prevu(commandeId);
        record Base(long id, String nom, boolean couvre, int charge) {
        }
        return jdbc.sql("""
                        select u.id, trim(u.prenom || ' ' || u.nom),
                               exists (select 1 from technicien_zone z where z.technicien_id = u.id and z.zone_id = :z),
                               (select count(*) from rendez_vous r
                                 where r.technicien_id = u.id and r.statut = 'PREVU' and r.date_rdv = :d and r.id <> :r)
                          from utilisateur u where u.role = 'TECHNICIEN' and u.actif
                        """)
                .param("z", etat.zoneId()).param("d", Date.valueOf(etat.date())).param("r", etat.id())
                .query((rs, i) -> new Base(rs.getLong(1), rs.getString(2), rs.getBoolean(3), rs.getInt(4))).list().stream()
                .map(b -> new Candidat(b.id(), b.nom(), b.couvre(), b.charge(), agenda.absent(b.id(), etat.date()),
                        agenda.occupation(b.id(), etat.date(), etat.creneau(), etat.duree(), etat.id()).orElse(null),
                        agenda.competencesManquantes(b.id(), commandeId)))
                .sorted(Comparator.comparing((Candidat c) -> !c.propose()).thenComparing(c -> !c.couvreZone())
                        .thenComparingInt(Candidat::interventionsDuJour).thenComparing(Candidat::nom))
                .toList();
    }

    /**
     * @param technicienId null pour retirer l'affectation
     * @param forcer       confirmation d'un technicien sans la compétence
     */
    @Transactional
    public void affecter(long commandeId, Long technicienId, boolean forcer) {
        Long ancien = agenda.technicienVerrouille(prevu(commandeId).id());
        // lu après le verrou : le rendez-vous a pu être déplacé entre-temps
        var etat = prevu(commandeId);
        String etape = jdbc.sql("select etape from intervention where rendez_vous_id = :r").param("r", etat.id())
                .query(String.class).optional().orElse(null);
        if (etape != null && !"IMPOSSIBLE".equals(etape)) {
            throw new ConflitException("INTERVENTION_COMMENCEE", "L'intervention a commencé : le technicien ne change plus.");
        }
        List<String> manquantes = List.of();
        if (technicienId != null) {
            String nom = jdbc.sql("select trim(prenom || ' ' || nom) from utilisateur where id = :i and role = 'TECHNICIEN' and actif")
                    .param("i", technicienId).query(String.class).optional().orElseThrow(() -> new RegleMetierException(
                            "TECHNICIEN_INVALIDE", "Choisissez un technicien actif."));
            agenda.verrouiller(technicienId, etat.date());
            if (agenda.absent(technicienId, etat.date())) {
                throw new ConflitException("TECHNICIEN_ABSENT", "%s est absent ce jour-là.".formatted(nom));
            }
            String conflit = agenda.occupation(technicienId, etat.date(), etat.creneau(), etat.duree(), etat.id()).orElse(null);
            if (conflit != null) {
                throw new ConflitException("TECHNICIEN_OCCUPE",
                        "%s a déjà une intervention sur ce créneau (commande %s).".formatted(nom, conflit));
            }
            manquantes = agenda.competencesManquantes(technicienId, commandeId);
            if (!manquantes.isEmpty() && !forcer) {
                throw new ConflitException("COMPETENCE_MANQUANTE",
                        "%s n'a pas la compétence : %s. Confirmez pour l'affecter quand même."
                                .formatted(nom, String.join(", ", manquantes)));
            }
        }
        jdbc.sql("delete from intervention where rendez_vous_id = :r and etape = 'IMPOSSIBLE'").param("r", etat.id()).update();
        jdbc.sql("update rendez_vous set technicien_id = :t where id = :r").param("t", technicienId, java.sql.Types.BIGINT)
                .param("r", etat.id()).update();
        Map<String, Object> avant = new LinkedHashMap<>();
        avant.put("technicien", ancien);
        Map<String, Object> apres = new LinkedHashMap<>();
        apres.put("technicien", technicienId);
        if (!manquantes.isEmpty()) {
            apres.put("competencesManquantes", String.join(", ", manquantes));
        }
        journal.enregistrer(manquantes.isEmpty() ? "TECHNICIEN_AFFECTE" : "TECHNICIEN_AFFECTE_SANS_COMPETENCE",
                "RendezVous", etat.numero(), avant, apres);
        if (Objects.equals(ancien, technicienId)) {
            return;
        }
        if (ancien != null) {
            evenements.publishEvent(new RendezVousService.AffectationModifiee(etat.id(), ancien,
                    RendezVousService.Changement.RETIREE, etat.date(), etat.creneau(), null, null));
        }
        if (technicienId != null) {
            evenements.publishEvent(new RendezVousService.AffectationModifiee(etat.id(), technicienId,
                    RendezVousService.Changement.AFFECTEE, etat.date(), etat.creneau(), null, null));
        }
    }

    private RendezVousService.Etat prevu(long commandeId) {
        var etat = rendezVous.trouver(commandeId).orElseThrow(() -> new RessourceIntrouvableException("Rendez-vous", commandeId));
        if (etat.statut() != StatutRendezVous.PREVU) {
            throw new ConflitException("RENDEZ_VOUS_NON_PREVU", "Fixez d'abord la date du rendez-vous.");
        }
        return etat;
    }
}
