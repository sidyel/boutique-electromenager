package sn.boutique.installation.service;

import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import sn.boutique.installation.modele.Creneau;

/** Ce qui empêche un technicien d'intervenir sur un créneau, et le verrou qui rend la réponse fiable. */
@Component
@RequiredArgsConstructor
class AgendaTechniciens {

    private final JdbcClient jdbc;
    private final DisponibiliteService disponibilites;

    /** Un seul à la fois par technicien et par jour : à prendre avant de relire ses disponibilités. */
    void verrouiller(long technicienId, LocalDate date) {
        jdbc.sql("select pg_advisory_xact_lock(hashtext(:cle))").param("cle", "tech:" + technicienId + ":" + date)
                .query((rs, i) -> 0).list();
    }

    /** Technicien du rendez-vous, la ligne étant verrouillée jusqu'à la fin de la transaction. */
    Long technicienVerrouille(long rendezVousId) {
        return jdbc.sql("select technicien_id from rendez_vous where id = :r for update").param("r", rendezVousId)
                .query((rs, i) -> (Long) rs.getObject(1, Long.class)).list().getFirst();
    }

    boolean actif(long technicienId) {
        return jdbc.sql("select count(*) from utilisateur where id = :i and role = 'TECHNICIEN' and actif")
                .param("i", technicienId).query(Long.class).single() > 0;
    }

    boolean absent(long technicienId, LocalDate date) {
        return absent(technicienId, date, date);
    }

    boolean absent(long technicienId, LocalDate debut, LocalDate fin) {
        return jdbc.sql("""
                        select count(*) from absence_technicien
                         where technicien_id = :t and date_debut <= :f and date_fin >= :d
                        """).param("t", technicienId).param("d", Date.valueOf(debut)).param("f", Date.valueOf(fin))
                .query(Long.class).single() > 0;
    }

    /** Numéro de la commande qui occupe déjà ce créneau ; une journée entière occupe les deux. */
    Optional<String> occupation(long technicienId, LocalDate date, Creneau creneau, int duree, long saufRendezVousId) {
        // La fin d'une longue pose : celle des jours ouvrés qu'elle couvre
        LocalDate fin = disponibilites.joursCouverts(date, duree).getLast();
        return jdbc.sql("""
                        select c.numero from rendez_vous r join commande c on c.id = r.commande_id
                         where r.technicien_id = :t and r.statut = 'PREVU' and r.id <> :r
                           and r.date_rdv <= :f and coalesce(r.date_fin_rdv, r.date_rdv) >= :d
                           and (r.duree_creneaux > 1 or :duree > 1 or r.creneau = :c)
                        union all
                        select 'visite ' || d.reference from visite_technique v join demande_devis d on d.id = v.demande_id
                         where v.technicien_id = :t and v.statut = 'PREVUE' and v.date_visite between :d and :f
                           and (:duree > 1 or v.creneau = :c)
                        limit 1
                        """)
                .param("t", technicienId).param("d", Date.valueOf(date)).param("f", Date.valueOf(fin))
                .param("r", saufRendezVousId).param("duree", duree).param("c", creneau.name()).query(String.class).optional();
    }

    boolean disponible(long technicienId, LocalDate date, Creneau creneau, int duree, long saufRendezVousId) {
        return actif(technicienId) && !absent(technicienId, date, disponibilites.joursCouverts(date, duree).getLast())
                && occupation(technicienId, date, creneau, duree, saufRendezVousId).isEmpty();
    }

    /** Prestations vendues sur la commande que le technicien n'a pas dans ses compétences. */
    List<String> competencesManquantes(long technicienId, long commandeId) {
        // type-ligne: tous — seules les prestations comptent (filtre dans la requête)
        return jdbc.sql("""
                        select distinct p.nom from ligne_commande l join prestation p on p.id = l.prestation_id
                         where l.commande_id = :c and l.type = 'PRESTATION'
                           and not exists (select 1 from technicien_competence t
                                            where t.technicien_id = :t and t.prestation_id = p.id)
                         order by p.nom
                        """).param("c", commandeId).param("t", technicienId).query(String.class).list();
    }
}
