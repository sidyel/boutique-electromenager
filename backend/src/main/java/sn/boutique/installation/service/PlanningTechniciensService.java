package sn.boutique.installation.service;

import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.installation.modele.Creneau;

/**
 * Planning par technicien et par zone, interventions à réaffecter (technicien absent ou désactivé) et créneaux qui ont
 * plus d'interventions que de techniciens disponibles. Tout est calculé à la lecture : supprimer une absence suffit à
 * rendre ses interventions au technicien.
 */
@Service
@RequiredArgsConstructor
public class PlanningTechniciensService {

    /** Au-delà, l'alerte du tableau de bord ne regarde pas. */
    public static final int HORIZON_ALERTES = 30;

    public record Intervention(long rendezVousId, String numero, LocalDate date, Creneau creneau, int dureeCreneaux,
                               long zoneId, String zone, String client, String quartier, List<String> prestations,
                               Long technicienId, String technicien, String etape, boolean confirmee,
                               List<String> memeAdresse, String aReaffecter) {
    }

    public record Technicien(long id, String nom, List<Long> zoneIds, List<LocalDate> absences) {
    }

    public record Surcharge(LocalDate date, Creneau creneau, int interventions, int disponibles) {
    }

    public record Vue(LocalDate du, List<LocalDate> jours, List<LocalDate> fermes, List<Technicien> techniciens,
                      List<Intervention> interventions, List<Surcharge> surcharges, List<Intervention> aReaffecter) {
    }

    // type-ligne: tous — le planning ne montre que les prestations (filtre dans la requête)
    private static final String SELECTION = """
            select r.id, c.numero, r.date_rdv, r.creneau, r.duree_creneaux, z.id, z.nom, c.nom_client,
                   coalesce(c.livraison_quartier, c.livraison_ville), r.technicien_id,
                   trim(u.prenom || ' ' || u.nom), i.etape, c.statut,
                   (select string_agg(l.quantite || ' × ' || l.nom_produit, E'\\n' order by l.id) from ligne_commande l
                     where l.commande_id = c.id and l.type = 'PRESTATION'),
                   (select string_agg(c2.numero, ',' order by c2.numero)
                      from rendez_vous r2 join commande c2 on c2.id = r2.commande_id
                     where r2.statut = 'PREVU' and r2.date_rdv = r.date_rdv and r2.creneau = r.creneau and r2.id <> r.id
                       and c2.statut not in ('ANNULEE', 'REMBOURSEE') and c2.telephone_client = c.telephone_client
                       and lower(coalesce(c2.livraison_adresse_ligne, '')) = lower(coalesce(c.livraison_adresse_ligne, ''))),
                   case when r.technicien_id is null or i.etape = 'TERMINEE' then null
                        when not u.actif then 'DESACTIVE'
                        when exists (select 1 from absence_technicien a where a.technicien_id = r.technicien_id
                                        and r.date_rdv between a.date_debut and a.date_fin) then 'ABSENT'
                   end
              from rendez_vous r
              join commande c on c.id = r.commande_id
              join zone_livraison z on z.id = r.zone_id
              left join utilisateur u on u.id = r.technicien_id
              left join intervention i on i.rendez_vous_id = r.id
             where r.statut = 'PREVU' and c.statut not in ('ANNULEE', 'REMBOURSEE')
               and r.date_rdv between :d and :f
             order by r.date_rdv, r.creneau desc, z.nom, r.id
            """;

    private final JdbcClient jdbc;
    private final DisponibiliteService disponibilites;
    private final Clock horloge;

    /** @param nombreJours de 1 (jour) à 7 (semaine à partir de la date demandée) */
    @Transactional(readOnly = true)
    public Vue vue(LocalDate du, int nombreJours) {
        LocalDate debut = du == null ? aujourdhui() : du;
        LocalDate fin = debut.plusDays(Math.clamp(nombreJours, 1, 7) - 1L);
        var ouvre = disponibilites.joursOuvres(debut);
        List<LocalDate> jours = debut.datesUntil(fin.plusDays(1)).toList();
        Map<Long, List<LocalDate>> absences = new LinkedHashMap<>();
        jdbc.sql("select technicien_id, date_debut, date_fin from absence_technicien where date_fin >= :d and date_debut <= :f")
                .param("d", Date.valueOf(debut)).param("f", Date.valueOf(fin))
                .query((rs, i) -> {
                    LocalDate de = rs.getDate(2).toLocalDate();
                    LocalDate a = rs.getDate(3).toLocalDate();
                    return absences.computeIfAbsent(rs.getLong(1), x -> new ArrayList<>())
                            .addAll(jours.stream().filter(j -> !j.isBefore(de) && !j.isAfter(a)).toList());
                }).list();
        record Compte(long id, String nom) {
        }
        // les actifs, et ceux qui ont encore des interventions sur la période
        List<Technicien> techniciens = jdbc.sql("""
                        select u.id, trim(u.prenom || ' ' || u.nom) from utilisateur u
                         where u.role = 'TECHNICIEN' and (u.actif or exists (select 1 from rendez_vous r
                               where r.technicien_id = u.id and r.statut = 'PREVU' and r.date_rdv between :d and :f))
                         order by 2
                        """).param("d", Date.valueOf(debut)).param("f", Date.valueOf(fin))
                .query((rs, i) -> new Compte(rs.getLong(1), rs.getString(2))).list().stream()
                .map(t -> new Technicien(t.id(), t.nom(),
                        jdbc.sql("select zone_id from technicien_zone where technicien_id = :t").param("t", t.id())
                                .query(Long.class).list(),
                        absences.getOrDefault(t.id(), List.of()).stream().distinct().sorted().toList()))
                .toList();
        return new Vue(debut, jours, jours.stream().filter(j -> !ouvre.test(j)).toList(), techniciens, lire(debut, fin),
                surcharges(debut, fin), aReaffecter());
    }

    /** Interventions à venir dont le technicien est absent ce jour-là ou désactivé. */
    @Transactional(readOnly = true)
    public List<Intervention> aReaffecter() {
        return lire(aujourdhui(), aujourdhui().plusYears(1)).stream().filter(i -> i.aReaffecter() != null).toList();
    }

    /** Créneaux à venir qui ont plus d'interventions à faire que de techniciens actifs et présents. */
    @Transactional(readOnly = true)
    public List<Surcharge> surcharges(LocalDate du, LocalDate au) {
        LocalDate debut = du.isBefore(aujourdhui()) ? aujourdhui() : du;
        if (au.isBefore(debut)) {
            return List.of();
        }
        List<Intervention> aFaire = lire(debut, au).stream().filter(i -> !"TERMINEE".equals(i.etape())).toList();
        List<Surcharge> surcharges = new ArrayList<>();
        for (LocalDate jour : aFaire.stream().map(Intervention::date).distinct().toList()) {
            int disponibles = jdbc.sql("""
                            select count(*) from utilisateur u where u.role = 'TECHNICIEN' and u.actif
                               and not exists (select 1 from absence_technicien a where a.technicien_id = u.id
                                                  and :d between a.date_debut and a.date_fin)
                            """).param("d", Date.valueOf(jour)).query(Integer.class).single();
            for (Creneau creneau : Creneau.values()) {
                int nombre = (int) aFaire.stream()
                        .filter(i -> i.date().equals(jour) && (i.dureeCreneaux() > 1 || i.creneau() == creneau)).count();
                if (nombre > disponibles) {
                    surcharges.add(new Surcharge(jour, creneau, nombre, disponibles));
                }
            }
        }
        return surcharges;
    }

    private List<Intervention> lire(LocalDate debut, LocalDate fin) {
        return jdbc.sql(SELECTION).param("d", Date.valueOf(debut)).param("f", Date.valueOf(fin))
                .query((rs, i) -> new Intervention(rs.getLong(1), rs.getString(2), rs.getDate(3).toLocalDate(),
                        Creneau.valueOf(rs.getString(4)), rs.getInt(5), rs.getLong(6), rs.getString(7), rs.getString(8),
                        rs.getString(9), liste(rs.getString(14), "\n"), rs.getObject(10, Long.class), rs.getString(11),
                        rs.getString(12), !rs.getString(13).startsWith("EN_ATTENTE"), liste(rs.getString(15), ","),
                        rs.getString(16)))
                .list();
    }

    private static List<String> liste(String texte, String separateur) {
        return texte == null ? List.of() : List.of(texte.split(separateur));
    }

    private LocalDate aujourdhui() {
        return LocalDate.ofInstant(horloge.instant(), Creneau.DAKAR);
    }
}
