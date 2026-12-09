package sn.boutique.installation.service;

import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.installation.modele.Creneau;

/** Listes de l'administration : planning par jour, créneau et zone ; rendez-vous à fixer ; clients à appeler. */
@Service
@RequiredArgsConstructor
public class PlanningService {

    /**
     * @param livraisonMemeJour l'appareil n'est pas encore livré et part avec le technicien : une seule visite
     */
    public record Ligne(String numero, String statut, LocalDate date, Creneau creneau, int dureeCreneaux, long zoneId,
                        String zone, String client, String telephone, String adresse, String statutCommande,
                        boolean livraisonMemeJour, String aAppeler, Long technicienId, String technicien,
                        String etape) {
    }

    /** Places prises sur la capacité (« 7 / 10 ») : réservé à l'équipe, jamais montré au client. */
    public record Occupation(LocalDate date, long zoneId, String zone, Creneau creneau, int prises, int capacite) {
    }

    public record Planning(List<Occupation> occupations, List<Ligne> rendezVous) {
    }

    private static final String SELECTION = """
            select c.numero, r.statut, r.date_rdv, r.creneau, r.duree_creneaux, z.id, z.nom, c.nom_client, c.telephone_client,
                   concat_ws(', ', c.livraison_adresse_ligne, c.livraison_quartier, c.livraison_ville), c.statut,
                   (c.date_creation at time zone 'Africa/Dakar')::date, z.delai_jours, r.a_appeler, c.date_livraison_prevue, r.technicien_id,
                   (select trim(u.prenom || ' ' || u.nom) from utilisateur u where u.id = r.technicien_id),
                   (select i.etape from intervention i where i.rendez_vous_id = r.id)
              from rendez_vous r
              join commande c on c.id = r.commande_id
              join zone_livraison z on z.id = r.zone_id
             where c.statut not in ('ANNULEE', 'REMBOURSEE') and r.statut <> 'ANNULE'
            """;

    private final JdbcClient jdbc;
    private final DisponibiliteService disponibilites;
    private final Clock horloge;

    @Transactional(readOnly = true)
    public Planning planning(LocalDate du, LocalDate au, Long zoneId) {
        LocalDate debut = du == null ? LocalDate.ofInstant(horloge.instant(), Creneau.DAKAR) : du;
        LocalDate fin = au == null || au.isBefore(debut) ? debut.plusDays(13) : au.isAfter(debut.plusDays(60)) ? debut.plusDays(60) : au;
        long zone = zoneId == null ? -1 : zoneId;
        List<Ligne> lignes = lire(SELECTION + " and r.statut = 'PREVU' and r.date_rdv between :d and :f and (:z = -1 or r.zone_id = :z)"
                + " order by r.date_rdv, r.creneau desc, z.nom, r.id", Map.of("d", Date.valueOf(debut), "f", Date.valueOf(fin), "z", zone));
        // Un créneau figure dès qu'il a un rendez-vous ou une exception de capacité
        Map<String, List<LocalDate>> parZone = new LinkedHashMap<>();
        Map<Long, String> noms = new LinkedHashMap<>();
        Map<Long, TreeSet<LocalDate>> dates = new LinkedHashMap<>();
        lignes.forEach(l -> {
            noms.put(l.zoneId(), l.zone());
            dates.computeIfAbsent(l.zoneId(), x -> new TreeSet<>()).add(l.date());
        });
        jdbc.sql("""
                        select e.zone_id, z.nom, e.date_jour from capacite_exception e join zone_livraison z on z.id = e.zone_id
                         where e.date_jour between :d and :f and (:z = -1 or e.zone_id = :z)
                        """).param("d", Date.valueOf(debut)).param("f", Date.valueOf(fin)).param("z", zone)
                .query((rs, i) -> {
                    noms.put(rs.getLong(1), rs.getString(2));
                    return dates.computeIfAbsent(rs.getLong(1), x -> new TreeSet<>()).add(rs.getDate(3).toLocalDate());
                }).list();
        List<Occupation> occupations = new ArrayList<>();
        dates.forEach((id, jours) -> {
            var capacites = disponibilites.capacites(id, debut, fin, null);
            for (LocalDate jour : jours) {
                for (Creneau creneau : Creneau.values()) {
                    occupations.add(new Occupation(jour, id, noms.get(id), creneau, capacites.prises(jour, creneau),
                            capacites.capacite(jour, creneau)));
                }
            }
        });
        occupations.sort(java.util.Comparator.comparing(Occupation::date).thenComparing(Occupation::creneau).thenComparing(Occupation::zone));
        return new Planning(occupations, lignes);
    }

    /** Installations vendues sans créneau (commandes non annulées). */
    @Transactional(readOnly = true)
    public List<Ligne> aFixer() {
        return lire(SELECTION + " and r.statut = 'A_FIXER' order by c.date_creation", Map.of());
    }

    /** Rappel non parti (pas d'e-mail ou échec) ou commande livrée sans rendez-vous. */
    @Transactional(readOnly = true)
    public List<Ligne> aAppeler() {
        return lire(SELECTION + " and r.a_appeler is not null order by r.date_rdv nulls last, c.date_creation", Map.of());
    }

    private List<Ligne> lire(String requete, Map<String, ?> parametres) {
        record Brute(Ligne ligne, LocalDate commande, int delai, LocalDate livraisonFixee) {
        }
        List<Brute> brutes = jdbc.sql(requete).params(parametres)
                .query((rs, i) -> new Brute(new Ligne(rs.getString(1), rs.getString(2),
                        rs.getDate(3) == null ? null : rs.getDate(3).toLocalDate(),
                        rs.getString(4) == null ? null : Creneau.valueOf(rs.getString(4)), rs.getInt(5), rs.getLong(6), rs.getString(7),
                        rs.getString(8), rs.getString(9), rs.getString(10), rs.getString(11), false, rs.getString(14),
                        rs.getObject(16, Long.class), rs.getString(17), rs.getString(18)),
                        rs.getDate(12).toLocalDate(), rs.getInt(13), rs.getDate(15) == null ? null : rs.getDate(15).toLocalDate()))
                .list();
        // livraison et installation le même jour : une seule visite à annoncer à l'équipe
        return brutes.stream().map(b -> {
            Ligne l = b.ligne();
            boolean memeJour = l.date() != null && !"LIVREE".equals(l.statutCommande())
                    && l.date().equals(b.livraisonFixee() != null ? b.livraisonFixee()
                            : disponibilites.livraisonEstimee(b.commande(), b.delai()));
            return !memeJour ? l : new Ligne(l.numero(), l.statut(), l.date(), l.creneau(), l.dureeCreneaux(), l.zoneId(),
                    l.zone(), l.client(), l.telephone(), l.adresse(), l.statutCommande(), true, l.aAppeler(), l.technicienId(),
                    l.technicien(), l.etape());
        }).toList();
    }
}
