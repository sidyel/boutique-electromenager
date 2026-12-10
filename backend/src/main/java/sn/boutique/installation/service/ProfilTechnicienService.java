package sn.boutique.installation.service;

import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.installation.modele.Creneau;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/** Compétences, zones couvertes et absences des techniciens. */
@Service
@RequiredArgsConstructor
public class ProfilTechnicienService {

    public enum MotifAbsence {
        CONGE, MALADIE, AUTRE
    }

    public record Absence(long id, LocalDate du, LocalDate au, MotifAbsence motif) {
    }

    public record Profil(long id, String nom, boolean actif, List<Long> prestationIds, List<Long> zoneIds,
                         List<Absence> absences) {
    }

    public record Choix(long id, String nom) {
    }

    public record Equipe(List<Profil> techniciens, List<Choix> prestations, List<Choix> zones) {
    }

    private final JdbcClient jdbc;
    private final JournalAdministration journal;
    private final Clock horloge;

    @Transactional(readOnly = true)
    public Equipe lister() {
        LocalDate aujourdhui = LocalDate.ofInstant(horloge.instant(), Creneau.DAKAR);
        List<Profil> profils = jdbc.sql("""
                        select id, trim(prenom || ' ' || nom), actif from utilisateur
                         where role = 'TECHNICIEN' order by actif desc, 2
                        """)
                .query((rs, i) -> new Profil(rs.getLong(1), rs.getString(2), rs.getBoolean(3), List.of(), List.of(), List.of()))
                .list().stream()
                .map(p -> new Profil(p.id(), p.nom(), p.actif(), competences(p.id()), zones(p.id()),
                        // les absences passées ne servent plus à rien à l'écran
                        jdbc.sql("""
                                        select id, date_debut, date_fin, motif from absence_technicien
                                         where technicien_id = :t and date_fin >= :j order by date_debut
                                        """)
                                .param("t", p.id()).param("j", Date.valueOf(aujourdhui))
                                .query((rs, i) -> new Absence(rs.getLong(1), rs.getDate(2).toLocalDate(),
                                        rs.getDate(3).toLocalDate(), MotifAbsence.valueOf(rs.getString(4))))
                                .list()))
                .toList();
        return new Equipe(profils,
                choix("select id, nom from prestation where actif order by nom"),
                choix("select id, nom from zone_livraison where installation_disponible order by nom"));
    }

    private List<Choix> choix(String requete) {
        return jdbc.sql(requete).query((rs, i) -> new Choix(rs.getLong(1), rs.getString(2))).list();
    }

    private List<Long> competences(long technicienId) {
        return jdbc.sql("select prestation_id from technicien_competence where technicien_id = :t order by 1")
                .param("t", technicienId).query(Long.class).list();
    }

    private List<Long> zones(long technicienId) {
        return jdbc.sql("select zone_id from technicien_zone where technicien_id = :t order by 1")
                .param("t", technicienId).query(Long.class).list();
    }

    @Transactional
    public void enregistrer(long technicienId, Set<Long> prestationIds, Set<Long> zoneIds) {
        String nom = exiger(technicienId);
        Map<String, Object> avant = Map.of("prestations", competences(technicienId), "zones", zones(technicienId));
        jdbc.sql("delete from technicien_competence where technicien_id = :t").param("t", technicienId).update();
        jdbc.sql("delete from technicien_zone where technicien_id = :t").param("t", technicienId).update();
        for (Long prestation : prestationIds) {
            if (jdbc.sql("""
                            insert into technicien_competence (technicien_id, prestation_id)
                            select :t, id from prestation where id = :p
                            """).param("t", technicienId).param("p", prestation).update() == 0) {
                throw new RegleMetierException("PRESTATION_INCONNUE", "Une des prestations choisies n'existe plus.");
            }
        }
        for (Long zone : zoneIds) {
            if (jdbc.sql("insert into technicien_zone (technicien_id, zone_id) select :t, id from zone_livraison where id = :z")
                    .param("t", technicienId).param("z", zone).update() == 0) {
                throw new RegleMetierException("ZONE_INCONNUE", "Une des zones choisies n'existe plus.");
            }
        }
        journal.enregistrer("PROFIL_TECHNICIEN_MODIFIE", "Technicien", nom, avant,
                Map.of("prestations", prestationIds.stream().sorted().toList(), "zones", zoneIds.stream().sorted().toList()));
    }

    @Transactional
    public void ajouterAbsence(long technicienId, LocalDate du, LocalDate au, MotifAbsence motif) {
        String nom = exiger(technicienId);
        if (au.isBefore(du) || au.isAfter(du.plusYears(1))) {
            throw new RegleMetierException("PERIODE_INVALIDE", "La fin doit suivre le début, dans la limite d'un an.");
        }
        jdbc.sql("""
                        insert into absence_technicien (technicien_id, date_debut, date_fin, motif, date_creation)
                        values (:t, :d, :f, :m, :c)
                        """)
                .param("t", technicienId).param("d", Date.valueOf(du)).param("f", Date.valueOf(au)).param("m", motif.name())
                .param("c", OffsetDateTime.ofInstant(horloge.instant(), ZoneOffset.UTC)).update();
        journal.enregistrer("ABSENCE_AJOUTEE", "Technicien", nom, null,
                Map.of("du", du.toString(), "au", au.toString(), "motif", motif.name()));
    }

    @Transactional
    public void supprimerAbsence(long technicienId, long absenceId) {
        String nom = exiger(technicienId);
        if (jdbc.sql("delete from absence_technicien where id = :i and technicien_id = :t")
                .param("i", absenceId).param("t", technicienId).update() == 0) {
            throw new RessourceIntrouvableException("Absence", absenceId);
        }
        journal.enregistrer("ABSENCE_SUPPRIMEE", "Technicien", nom, Map.of("absence", absenceId), null);
    }

    private String exiger(long technicienId) {
        return jdbc.sql("select trim(prenom || ' ' || nom) from utilisateur where id = :i and role = 'TECHNICIEN'")
                .param("i", technicienId).query(String.class).optional()
                .orElseThrow(() -> new RessourceIntrouvableException("Technicien", technicienId));
    }
}
