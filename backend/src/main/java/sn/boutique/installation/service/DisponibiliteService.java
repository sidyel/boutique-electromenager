package sn.boutique.installation.service;

import java.sql.Date;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import sn.boutique.installation.modele.Creneau;

/**
 * Créneaux ouverts d'une zone. Capacité = nombre d'interventions par créneau et par zone, remplacée par une exception
 * datée (créneau précis d'abord, journée entière sinon). Une intervention de deux créneaux compte dans les deux. Les
 * jours fermés (hebdomadaires et saisis dans l'administration) ne proposent rien. Le client ne reçoit jamais de nombre :
 * seulement « disponible » ou « complet ».
 */
@Service
@RequiredArgsConstructor
public class DisponibiliteService {

    /** Nombre de jours proposés à partir du premier jour possible. */
    public static final int HORIZON_JOURS = 30;

    private final JdbcClient jdbc;
    private final Clock horloge;

    public record Choix(Creneau creneau, boolean disponible) {
    }

    public record Jour(LocalDate date, List<Choix> creneaux) {
    }

    /** Ce que voit l'équipe : places prises, capacité, et ce qu'il faudrait forcer. */
    public record ChoixEquipe(Creneau creneau, int prises, int capacite, boolean complet, boolean delaiCourt) {
    }

    public record JourEquipe(LocalDate date, List<ChoixEquipe> creneaux) {
    }

    /** Jours ouvrés : ni fermés chaque semaine, ni dans la liste de l'administration. */
    public Predicate<LocalDate> joursOuvres(LocalDate depuis) {
        Set<Integer> hebdomadaires = joursHebdomadaires();
        Set<LocalDate> fermes = new HashSet<>(jdbc.sql("select date_jour from jour_ferme where date_jour >= :d")
                .param("d", Date.valueOf(depuis)).query((rs, i) -> rs.getDate(1).toLocalDate()).list());
        // semaine entièrement fermée : on ne boucle pas sans fin
        boolean toutFerme = hebdomadaires.size() >= 7;
        return d -> toutFerme || !hebdomadaires.contains(d.getDayOfWeek().getValue()) && !fermes.contains(d);
    }

    /** Date de livraison estimée : le délai de la zone compté en jours ouvrés (pas de livraison les jours fermés). */
    public LocalDate livraisonEstimee(LocalDate commande, int delaiJours) {
        Predicate<LocalDate> ouvre = joursOuvres(commande);
        LocalDate date = commande;
        for (int restants = delaiJours; restants > 0; ) {
            date = date.plusDays(1);
            if (ouvre.test(date)) {
                restants--;
            }
        }
        while (!ouvre.test(date)) {
            date = date.plusDays(1);
        }
        return date;
    }

    /**
     * Créneaux proposés à l'équipe : tous ceux qui sont à venir à partir du premier jour de livraison possible, même
     * complets ou sous le délai habituel (elle peut les forcer, avec confirmation).
     *
     * @param delaiHabituel un créneau commençant avant cet instant est « sous le délai »
     */
    public List<JourEquipe> disponibilitesEquipe(long zoneId, int duree, LocalDate premierJour, Instant delaiHabituel,
                                                 Long exclureRdvId) {
        LocalDate dernier = premierJour.plusDays(HORIZON_JOURS - 1);
        Predicate<LocalDate> ouvre = joursOuvres(premierJour);
        Capacites capacites = capacites(zoneId, premierJour, dernier, exclureRdvId);
        List<JourEquipe> jours = new ArrayList<>();
        for (LocalDate date = premierJour; !date.isAfter(dernier); date = date.plusDays(1)) {
            if (!ouvre.test(date)) {
                continue;
            }
            List<ChoixEquipe> choix = new ArrayList<>();
            for (Creneau creneau : departs(duree)) {
                if (creneau.debutLe(date).isAfter(horloge.instant())) {
                    // le créneau le plus chargé de la visite est celui qui compte
                    Creneau charge = creneau;
                    for (Creneau c : duree > 1 ? List.of(Creneau.values()) : List.of(creneau)) {
                        if (capacites.capacite(date, c) - capacites.prises(date, c)
                                < capacites.capacite(date, charge) - capacites.prises(date, charge)) {
                            charge = c;
                        }
                    }
                    choix.add(new ChoixEquipe(creneau, capacites.prises(date, charge), capacites.capacite(date, charge),
                            !capacites.libre(date, creneau, duree), creneau.debutLe(date).isBefore(delaiHabituel)));
                }
            }
            if (!choix.isEmpty()) {
                jours.add(new JourEquipe(date, choix));
            }
        }
        return jours;
    }

    /**
     * @param premierJour  premier jour possible (livraison prévue, délai de la zone)
     * @param auPlusTot    aucun créneau ne commence avant cet instant (48 h après la commande)
     * @param exclureRdvId rendez-vous en cours de déplacement : il ne se bloque pas lui-même
     */
    public List<Jour> disponibilites(long zoneId, int duree, LocalDate premierJour, Instant auPlusTot, Long exclureRdvId) {
        LocalDate dernier = premierJour.plusDays(HORIZON_JOURS - 1);
        Set<Integer> hebdomadaires = joursHebdomadaires();
        Set<LocalDate> fermes = new HashSet<>(jdbc.sql("select date_jour from jour_ferme where date_jour between :d and :f")
                .param("d", Date.valueOf(premierJour)).param("f", Date.valueOf(dernier))
                .query((rs, i) -> rs.getDate(1).toLocalDate()).list());
        Capacites capacites = capacites(zoneId, premierJour, dernier, exclureRdvId);
        List<Jour> jours = new ArrayList<>();
        for (LocalDate date = premierJour; !date.isAfter(dernier); date = date.plusDays(1)) {
            if (hebdomadaires.contains(date.getDayOfWeek().getValue()) || fermes.contains(date)) {
                continue;
            }
            List<Choix> choix = new ArrayList<>();
            for (Creneau creneau : departs(duree)) {
                if (!creneau.debutLe(date).isBefore(auPlusTot)) {
                    choix.add(new Choix(creneau, capacites.libre(date, creneau, duree)));
                }
            }
            if (!choix.isEmpty()) {
                jours.add(new Jour(date, choix));
            }
        }
        return jours;
    }

    /** Le créneau demandé est-il proposé et encore libre ? À appeler sous le verrou de la zone et du jour. */
    public Etat etat(long zoneId, LocalDate date, Creneau creneau, int duree, LocalDate premierJour, Instant auPlusTot,
                     Long exclureRdvId) {
        if (date.isBefore(premierJour) || date.isAfter(premierJour.plusDays(HORIZON_JOURS - 1)) || creneau.debutLe(date).isBefore(auPlusTot)
                || creneau.debutLe(date).isBefore(horloge.instant()) || !departs(duree).contains(creneau)) {
            return Etat.HORS_PERIODE;
        }
        if (joursHebdomadaires().contains(date.getDayOfWeek().getValue())
                || jdbc.sql("select count(*) from jour_ferme where date_jour = :d").param("d", Date.valueOf(date))
                        .query(Long.class).single() > 0) {
            return Etat.JOUR_FERME;
        }
        List<LocalDate> jours = joursCouverts(date, duree);
        Capacites capacites = capacites(zoneId, date, jours.getLast(), exclureRdvId);
        return jours.stream().allMatch(j -> capacites.libre(j, creneau, duree)) ? Etat.LIBRE : Etat.COMPLET;
    }

    /** Les jours qu'une pose de {@code duree} demi-journées occupe à partir de {@code depart}, jours fermés sautés. */
    public List<LocalDate> joursCouverts(LocalDate depart, int duree) {
        List<LocalDate> jours = new ArrayList<>(List.of(depart));
        Predicate<LocalDate> ouvre = joursOuvres(depart);
        for (LocalDate date = depart.plusDays(1); jours.size() < (duree + 1) / 2; date = date.plusDays(1)) {
            if (ouvre.test(date)) {
                jours.add(date);
            }
        }
        return jours;
    }

    public enum Etat {
        LIBRE, COMPLET, JOUR_FERME, HORS_PERIODE
    }

    public static List<Creneau> departs(int duree) {
        return duree > 1 ? List.of(Creneau.MATIN) : List.of(Creneau.values());
    }

    public Set<Integer> joursHebdomadaires() {
        return new HashSet<>(jdbc.sql("select jour from jour_ferme_hebdomadaire").query(Integer.class).list());
    }

    /** Places prises et capacité de chaque créneau d'une zone sur une période. */
    public Capacites capacites(long zoneId, LocalDate debut, LocalDate fin, Long exclureRdvId) {
        int normale = jdbc.sql("select capacite_creneau from zone_livraison where id = :z").param("z", zoneId)
                .query(Integer.class).single();
        Map<String, Integer> exceptions = new HashMap<>();
        jdbc.sql("select date_jour, creneau, capacite from capacite_exception where zone_id = :z and date_jour between :d and :f")
                .param("z", zoneId).param("d", Date.valueOf(debut)).param("f", Date.valueOf(fin))
                .query((rs, i) -> exceptions.put(rs.getDate(1).toLocalDate() + "|" + (rs.getString(2) == null ? "" : rs.getString(2)),
                        rs.getInt(3))).list();
        Map<String, Integer> prises = new HashMap<>();
        Predicate<LocalDate> ouvre = joursOuvres(debut);
        // Une visite technique prend un créneau comme une pose ; une longue pose occupe chacun de ses jours ouvrés
        jdbc.sql("""
                        select date_rdv, creneau, duree_creneaux, coalesce(date_fin_rdv, date_rdv) from rendez_vous
                         where zone_id = :z and statut = 'PREVU' and date_rdv <= :f and coalesce(date_fin_rdv, date_rdv) >= :d
                           and id <> :x
                        union all
                        select date_visite, creneau, 1, date_visite from visite_technique
                         where zone_id = :z and statut = 'PREVUE' and date_visite between :d and :f
                        """)
                .param("z", zoneId).param("d", Date.valueOf(debut)).param("f", Date.valueOf(fin))
                .param("x", exclureRdvId == null ? -1L : exclureRdvId)
                .query((rs, i) -> {
                    LocalDate date = rs.getDate(1).toLocalDate();
                    if (rs.getInt(3) > 1) {
                        for (LocalDate jour = date; !jour.isAfter(rs.getDate(4).toLocalDate()); jour = jour.plusDays(1)) {
                            if (jour.equals(date) || ouvre.test(jour)) {
                                for (Creneau c : Creneau.values()) {
                                    prises.merge(jour + "|" + c, 1, Integer::sum);
                                }
                            }
                        }
                    } else {
                        prises.merge(date + "|" + rs.getString(2), 1, Integer::sum);
                    }
                    return 0;
                }).list();
        return new Capacites(normale, exceptions, prises);
    }

    public record Capacites(int normale, Map<String, Integer> exceptions, Map<String, Integer> prises) {

        public int capacite(LocalDate date, Creneau creneau) {
            Integer precise = exceptions.get(date + "|" + creneau);
            return precise != null ? precise : exceptions.getOrDefault(date + "|", normale);
        }

        public int prises(LocalDate date, Creneau creneau) {
            return prises.getOrDefault(date + "|" + creneau, 0);
        }

        public boolean libre(LocalDate date, Creneau depart, int duree) {
            List<Creneau> couverts = duree > 1 ? List.of(Creneau.values()) : List.of(depart);
            return couverts.stream().allMatch(c -> prises(date, c) < capacite(date, c));
        }
    }
}
