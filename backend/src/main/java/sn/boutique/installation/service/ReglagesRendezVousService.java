package sn.boutique.installation.service;

import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.installation.modele.Creneau;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/**
 * Exceptions de capacité par date, jours fermés. Réduire une capacité ne déplace aucun rendez-vous déjà pris : le
 * créneau est seulement « complet » pour les suivants. Tout est tracé dans le journal d'administration.
 */
@Service
@RequiredArgsConstructor
public class ReglagesRendezVousService {

    public record ExceptionCapacite(long id, long zoneId, String zone, LocalDate date, Creneau creneau, int capacite, String motif) {
    }

    public record JourFerme(LocalDate date, String libelle) {
    }

    public record Reglages(List<ExceptionCapacite> exceptions, List<JourFerme> joursFermes, Set<Integer> joursHebdomadaires) {
    }

    private final JdbcClient jdbc;
    private final DisponibiliteService disponibilites;
    private final JournalAdministration journal;
    private final Clock horloge;

    @Transactional(readOnly = true)
    public Reglages lire() {
        Date aujourdhui = Date.valueOf(LocalDate.ofInstant(horloge.instant(), Creneau.DAKAR));
        List<ExceptionCapacite> exceptions = jdbc.sql("""
                        select e.id, e.zone_id, z.nom, e.date_jour, e.creneau, e.capacite, e.motif
                          from capacite_exception e join zone_livraison z on z.id = e.zone_id
                         where e.date_jour >= :j order by e.date_jour, z.nom, e.creneau nulls first
                        """).param("j", aujourdhui)
                .query((rs, i) -> new ExceptionCapacite(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getDate(4).toLocalDate(),
                        rs.getString(5) == null ? null : Creneau.valueOf(rs.getString(5)), rs.getInt(6), rs.getString(7)))
                .list();
        List<JourFerme> fermes = jdbc.sql("select date_jour, libelle from jour_ferme where date_jour >= :j order by date_jour")
                .param("j", aujourdhui).query((rs, i) -> new JourFerme(rs.getDate(1).toLocalDate(), rs.getString(2))).list();
        return new Reglages(exceptions, fermes, new TreeSet<>(disponibilites.joursHebdomadaires()));
    }

    /** Crée ou remplace l'exception de cette zone, cette date et ce créneau (nul = journée entière). */
    @Transactional
    public void definirException(long zoneId, LocalDate date, Creneau creneau, int capacite, String motif) {
        if (jdbc.sql("select count(*) from zone_livraison where id = :z").param("z", zoneId).query(Long.class).single() == 0) {
            throw new RessourceIntrouvableException("Zone", zoneId);
        }
        String code = creneau == null ? "" : creneau.name();
        Integer avant = jdbc.sql("select capacite from capacite_exception where zone_id = :z and date_jour = :d and coalesce(creneau, '') = :c")
                .param("z", zoneId).param("d", Date.valueOf(date)).param("c", code).query(Integer.class).optional().orElse(null);
        jdbc.sql("""
                        insert into capacite_exception (zone_id, date_jour, creneau, capacite, motif)
                        values (:z, :d, nullif(:c, ''), :n, :m)
                        on conflict (zone_id, date_jour, (coalesce(creneau, '')))
                        do update set capacite = excluded.capacite, motif = excluded.motif
                        """).param("z", zoneId).param("d", Date.valueOf(date)).param("c", code).param("n", capacite)
                .param("m", motif == null || motif.isBlank() ? null : motif.strip()).update();
        journal.enregistrer("CAPACITE_EXCEPTION_ENREGISTREE", "ZoneLivraison", zoneId,
                avant == null ? null : valeurs(date, creneau, avant), valeurs(date, creneau, capacite));
    }

    @Transactional
    public void supprimerException(long id) {
        record Ancienne(long zone, LocalDate date, String creneau, int capacite) {
        }
        Ancienne a = jdbc.sql("select zone_id, date_jour, creneau, capacite from capacite_exception where id = :i").param("i", id)
                .query((rs, i) -> new Ancienne(rs.getLong(1), rs.getDate(2).toLocalDate(), rs.getString(3), rs.getInt(4)))
                .optional().orElseThrow(() -> new RessourceIntrouvableException("Exception de capacité", id));
        jdbc.sql("delete from capacite_exception where id = :i").param("i", id).update();
        journal.enregistrer("CAPACITE_EXCEPTION_SUPPRIMEE", "ZoneLivraison", a.zone(),
                valeurs(a.date(), a.creneau() == null ? null : Creneau.valueOf(a.creneau()), a.capacite()), null);
    }

    @Transactional
    public void fermerJour(LocalDate date, String libelle) {
        jdbc.sql("insert into jour_ferme (date_jour, libelle) values (:d, :l) on conflict (date_jour) do update set libelle = excluded.libelle")
                .param("d", Date.valueOf(date)).param("l", libelle.strip()).update();
        journal.enregistrer("JOUR_FERME_AJOUTE", "JourFerme", date.toString(), null, Map.of("date", date.toString(), "libelle", libelle.strip()));
    }

    @Transactional
    public void rouvrirJour(LocalDate date) {
        if (jdbc.sql("delete from jour_ferme where date_jour = :d").param("d", Date.valueOf(date)).update() == 0) {
            throw new RessourceIntrouvableException("Jour fermé", date);
        }
        journal.enregistrer("JOUR_FERME_RETIRE", "JourFerme", date.toString(), Map.of("date", date.toString()), null);
    }

    @Transactional
    public void definirJoursHebdomadaires(Set<Integer> jours) {
        Set<Integer> avant = new TreeSet<>(disponibilites.joursHebdomadaires());
        jdbc.sql("delete from jour_ferme_hebdomadaire").update();
        new TreeSet<>(jours).forEach(j -> jdbc.sql("insert into jour_ferme_hebdomadaire (jour) values (:j)").param("j", j).update());
        journal.enregistrer("JOURS_HEBDOMADAIRES_MODIFIES", "JourFerme", "hebdomadaire",
                Map.of("jours", avant.toString()), Map.of("jours", new TreeSet<>(jours).toString()));
    }

    private static Map<String, Object> valeurs(LocalDate date, Creneau creneau, int capacite) {
        return Map.of("date", date.toString(), "creneau", creneau == null ? "JOURNEE" : creneau.name(), "capacite", capacite);
    }
}
