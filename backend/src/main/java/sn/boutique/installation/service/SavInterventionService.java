package sn.boutique.installation.service;

import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.installation.modele.Creneau;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/**
 * Intervention d'après-vente : un rendez-vous de type SAV rattaché à la demande, qui suit ensuite le circuit des
 * techniciens (en route, sur place, photos, attestation du client, caisse si l'intervention est payante).
 * La capacité de la zone ne s'applique pas (ce n'est pas une pose) ; c'est la disponibilité du technicien qui décide.
 */
@Service
@RequiredArgsConstructor
public class SavInterventionService {

    public record Planifiee(long demandeId, long rendezVousId, LocalDate date, Creneau creneau, long technicienId) {
    }

    private final JdbcClient jdbc;
    private final AgendaTechniciens agenda;
    private final DisponibiliteService disponibilites;
    private final JournalAdministration journal;
    private final ApplicationEventPublisher evenements;
    private final Clock horloge;

    @Transactional
    public Planifiee planifier(long demandeId, LocalDate date, Creneau creneau, long technicienId) {
        var demande = jdbc.sql("""
                        select s.statut, c.id, c.numero, c.statut, c.zone_livraison_id from demande_sav s join commande c on c.id = s.commande_id
                         where s.id = :d for update of s
                        """).param("d", demandeId)
                .query((rs, i) -> new Object[]{rs.getString(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getObject(5, Long.class)})
                .optional().orElseThrow(() -> new RessourceIntrouvableException("Demande SAV", demandeId));
        if ("RESOLUE".equals(demande[0]) || "REFUSEE".equals(demande[0])) {
            throw new ConflitException("DEMANDE_CLOSE", "Cette demande est close : rouvrez-la avant de planifier une intervention.");
        }
        if (demande[4] == null) {
            throw new RegleMetierException("ZONE_INCONNUE", "La commande n'a pas de zone de livraison : fixez l'intervention par téléphone.");
        }
        if (!creneau.debutLe(date).isAfter(horloge.instant())) {
            throw new ConflitException("CRENEAU_PASSE", "Ce créneau est déjà passé.");
        }
        if (!disponibilites.joursOuvres(date).test(date)) {
            throw new ConflitException("JOUR_FERME", "Ce jour est fermé : choisissez un jour d'intervention.");
        }
        long commandeId = (Long) demande[1];
        Long ancien = jdbc.sql("select id from rendez_vous where demande_sav_id = :d for update").param("d", demandeId)
                .query(Long.class).optional().orElse(null);
        agenda.verrouiller(technicienId, date);
        if (!agenda.disponible(technicienId, date, creneau, 1, ancien == null ? 0 : ancien)) {
            throw new ConflitException("TECHNICIEN_INDISPONIBLE",
                    "Ce technicien n'est pas disponible à ce créneau (absence, autre intervention ou compte inactif).");
        }
        OffsetDateTime maintenant = OffsetDateTime.ofInstant(horloge.instant(), ZoneOffset.UTC);
        long id;
        if (ancien == null) {
            id = jdbc.sql("""
                            insert into rendez_vous (commande_id, zone_id, statut, date_rdv, creneau, duree_creneaux, type, demande_sav_id,
                                technicien_id, date_creation, date_modification)
                            values (:c, :z, 'PREVU', :d, :cr, 1, 'SAV', :s, :t, :m, :m) returning id
                            """)
                    .param("c", commandeId).param("z", demande[4]).param("d", Date.valueOf(date)).param("cr", creneau.name())
                    .param("s", demandeId).param("t", technicienId).param("m", maintenant).query(Long.class).single();
        } else {
            id = ancien;
            jdbc.sql("delete from intervention where rendez_vous_id = :r").param("r", id).update();
            jdbc.sql("""
                            update rendez_vous set statut = 'PREVU', date_rdv = :d, creneau = :cr, technicien_id = :t, a_appeler = null,
                                   date_modification = :m, version = version + 1 where id = :r
                            """)
                    .param("d", Date.valueOf(date)).param("cr", creneau.name()).param("t", technicienId).param("m", maintenant)
                    .param("r", id).update();
        }
        jdbc.sql("update demande_sav set statut = 'PLANIFIEE', derniere_activite = :m, date_modification = :m, version = version + 1 where id = :d")
                .param("m", maintenant).param("d", demandeId).update();
        Map<String, Object> apres = new LinkedHashMap<>();
        apres.put("date", date.toString());
        apres.put("creneau", creneau.name());
        apres.put("technicien", technicienId);
        journal.enregistrer("SAV_INTERVENTION_PLANIFIEE", "DemandeSav", demandeId, null, apres);
        evenements.publishEvent(new RendezVousService.AffectationModifiee(id, technicienId, RendezVousService.Changement.AFFECTEE,
                date, creneau, null, null));
        evenements.publishEvent(new sn.boutique.apresvente.service.StatutSavChange(demandeId, sn.boutique.apresvente.modele.StatutSav.PLANIFIEE));
        return new Planifiee(demandeId, id, date, creneau, technicienId);
    }

    /** Retire l'intervention prévue (la demande redevient « reçue »). */
    @Transactional
    public void annuler(long demandeId) {
        int n = jdbc.sql("delete from rendez_vous where demande_sav_id = :d and not exists (select 1 from intervention i where i.rendez_vous_id = rendez_vous.id and i.etape = 'TERMINEE')")
                .param("d", demandeId).update();
        if (n == 0) {
            throw new ConflitException("AUCUNE_INTERVENTION", "Aucune intervention à annuler pour cette demande.");
        }
        jdbc.sql("update demande_sav set statut = 'OUVERTE', date_modification = :m, version = version + 1 where id = :d and statut in ('PLANIFIEE', 'EN_COURS')")
                .param("m", OffsetDateTime.ofInstant(horloge.instant(), ZoneOffset.UTC)).param("d", demandeId).update();
        journal.enregistrer("SAV_INTERVENTION_ANNULEE", "DemandeSav", demandeId, null, null);
    }
}
