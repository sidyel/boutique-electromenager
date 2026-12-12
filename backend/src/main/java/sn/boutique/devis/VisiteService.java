package sn.boutique.devis;

import java.sql.Date;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.installation.modele.Creneau;
import sn.boutique.installation.service.DisponibiliteService;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/**
 * Visite technique d'une demande de devis : mêmes créneaux, capacités et techniciens que les poses. Prix et caractère
 * déductible sont figés à la planification.
 */
@Service
@RequiredArgsConstructor
public class VisiteService {

    public record Planification(@NotNull LocalDate date, @NotNull Creneau creneau, Long technicienId, Boolean forcer) {
    }

    public record Paiement(@NotNull ReglementService.Moyen moyen, @Size(max = 100) String reference) {
    }

    public record CompteRendu(@NotNull @Size(min = 1, max = 2000) String texte) {
    }

    public record Visite(long id, long demandeId, String reference, String statut, LocalDate date, Creneau creneau,
                         Long technicienId, String technicien, String zone, String nom, String telephone, String adresse,
                         long prix, boolean deductible, Instant regleLe, String compteRendu) {
    }

    public record VisitePlanifiee(long visiteId) {
    }

    private static final String SELECTION = """
            select v.id, v.demande_id, d.reference, v.statut, v.date_visite, v.creneau, v.technicien_id,
                   u.prenom || ' ' || u.nom, z.nom, d.nom_client, d.telephone_client,
                   concat_ws(', ', d.adresse_ligne, d.quartier, d.ville), v.prix, v.deductible, v.regle_le, v.compte_rendu
              from visite_technique v
              join demande_devis d on d.id = v.demande_id
              join zone_livraison z on z.id = v.zone_id
              left join utilisateur u on u.id = v.technicien_id
            """;

    private final JdbcClient jdbc;
    private final DisponibiliteService disponibilites;
    private final ReglageDevisService reglages;
    private final JournalAdministration journal;
    private final ApplicationEventPublisher evenements;
    private final Clock horloge;

    /** Planifie, ou replanifie, la visite d'une demande. {@code forcer} passe outre un créneau complet ou fermé. */
    @Transactional
    public Visite planifier(long demandeId, Planification p) {
        Long zone = jdbc.sql("select zone_id from demande_devis where id = :i for update").param("i", demandeId)
                .query((rs, i) -> rs.getObject(1, Long.class)).list().stream().findFirst()
                .orElseThrow(() -> new RessourceIntrouvableException("Demande de devis", demandeId));
        if (!p.creneau().debutLe(p.date()).isAfter(horloge.instant())) {
            throw new RegleMetierException("DATE_PASSEE", "Choisissez une date à venir.");
        }
        jdbc.sql("select pg_advisory_xact_lock(hashtext(:c))").param("c", "rdv:" + zone + ":" + p.date())
                .query((rs, i) -> 0).list();
        Long existante = jdbc.sql("select id from visite_technique where demande_id = :d and statut = 'PREVUE'")
                .param("d", demandeId).query(Long.class).optional().orElse(null);
        if (!Boolean.TRUE.equals(p.forcer())) {
            boolean ferme = disponibilites.joursHebdomadaires().contains(p.date().getDayOfWeek().getValue())
                    || jdbc.sql("select count(*) from jour_ferme where date_jour = :d").param("d", Date.valueOf(p.date()))
                            .query(Long.class).single() > 0;
            if (ferme || !disponibilites.capacites(zone, p.date(), p.date(), null).libre(p.date(), p.creneau(), 1)) {
                throw new ConflitException("CRENEAU_COMPLET", "Ce créneau est fermé ou complet dans la zone.");
            }
        }
        if (p.technicienId() != null) {
            verifierTechnicien(p, existante == null ? -1 : existante);
        }
        if (existante == null) {
            ReglageDevisService.Reglages r = reglages.lire();
            existante = jdbc.sql("""
                            insert into visite_technique (demande_id, zone_id, date_visite, creneau, technicien_id, prix, deductible,
                                date_creation, date_modification)
                            values (:d, :z, :date, :c, :t, :prix, :ded, :m, :m) returning id
                            """)
                    .param("d", demandeId).param("z", zone).param("date", Date.valueOf(p.date())).param("c", p.creneau().name())
                    .param("t", p.technicienId(), java.sql.Types.BIGINT).param("prix", r.visitePrix())
                    .param("ded", r.visiteDeductible()).param("m", maintenant()).query(Long.class).single();
        } else {
            jdbc.sql("""
                            update visite_technique set date_visite = :date, creneau = :c, technicien_id = :t, date_modification = :m
                             where id = :i
                            """)
                    .param("date", Date.valueOf(p.date())).param("c", p.creneau().name())
                    .param("t", p.technicienId(), java.sql.Types.BIGINT).param("m", maintenant()).param("i", existante).update();
        }
        jdbc.sql("update demande_devis set statut = 'VISITE_PLANIFIEE', date_modification = :m "
                        + "where id = :i and statut in ('NOUVELLE', 'VISITE_PLANIFIEE')")
                .param("m", maintenant()).param("i", demandeId).update();
        journal.enregistrer("VISITE_PLANIFIEE", "DemandeDevis", demandeId, null,
                Map.of("date", p.date().toString(), "creneau", p.creneau().name()));
        evenements.publishEvent(new VisitePlanifiee(existante));
        return trouver(existante);
    }

    private void verifierTechnicien(Planification p, long saufVisite) {
        boolean actif = jdbc.sql("select count(*) from utilisateur where id = :i and role = 'TECHNICIEN' and actif")
                .param("i", p.technicienId()).query(Long.class).single() > 0;
        if (!actif) {
            throw new RegleMetierException("TECHNICIEN_INCONNU", "Ce technicien n'est pas actif.");
        }
        long occupe = jdbc.sql("""
                        select (select count(*) from absence_technicien
                                 where technicien_id = :t and :d between date_debut and date_fin)
                             + (select count(*) from visite_technique
                                 where technicien_id = :t and statut = 'PREVUE' and date_visite = :d and creneau = :c and id <> :v)
                             + (select count(*) from rendez_vous
                                 where technicien_id = :t and statut = 'PREVU' and date_rdv <= :d
                                   and coalesce(date_fin_rdv, date_rdv) >= :d and (duree_creneaux > 1 or creneau = :c))
                        """)
                .param("t", p.technicienId()).param("d", Date.valueOf(p.date())).param("c", p.creneau().name())
                .param("v", saufVisite).query(Long.class).single();
        if (occupe > 0) {
            throw new ConflitException("TECHNICIEN_OCCUPE", "Ce technicien est absent ou déjà pris sur ce créneau.");
        }
    }

    @Transactional
    public void annuler(long id) {
        if (jdbc.sql("update visite_technique set statut = 'ANNULEE', date_modification = :m where id = :i and statut = 'PREVUE'")
                .param("m", maintenant()).param("i", id).update() == 0) {
            throw new ConflitException("STATUT_INVALIDE", "Cette visite n'est plus prévue.");
        }
        journal.enregistrer("VISITE_ANNULEE", "Visite", id, null, null);
    }

    /** Visite payante : encaissement saisi par l'administration. */
    @Transactional
    public Visite encaisser(long id, Paiement p) {
        String reference = p.reference() == null || p.reference().isBlank() ? null : p.reference().strip();
        if (p.moyen() != ReglementService.Moyen.ESPECES && reference == null) {
            throw new RegleMetierException("REFERENCE_REQUISE", "Indiquez la référence de la transaction ou du virement.");
        }
        if (jdbc.sql("""
                        update visite_technique set regle_le = :m, moyen = :moyen, reference = :ref, date_modification = :m
                         where id = :i and prix > 0 and regle_le is null and statut <> 'ANNULEE'
                        """)
                .param("m", maintenant()).param("moyen", p.moyen().name()).param("ref", reference).param("i", id).update() == 0) {
            throw new ConflitException("STATUT_INVALIDE", "Visite gratuite, annulée ou déjà réglée.");
        }
        journal.enregistrer("VISITE_REGLEE", "Visite", id, null, Map.of("moyen", p.moyen().name()));
        return trouver(id);
    }

    /** Le technicien (le sien) ou l'équipe note la visite faite. */
    @Transactional
    public void terminer(long id, Long technicienId, CompteRendu compteRendu) {
        if (jdbc.sql("""
                        update visite_technique set statut = 'FAITE', faite_le = :m, compte_rendu = :c, date_modification = :m
                         where id = :i and statut = 'PREVUE' and (cast(:t as bigint) is null or technicien_id = :t)
                        """)
                .param("m", maintenant()).param("c", compteRendu.texte().strip()).param("i", id)
                .param("t", technicienId, java.sql.Types.BIGINT).update() == 0) {
            throw new RessourceIntrouvableException("Visite", id);
        }
    }

    @Transactional(readOnly = true)
    public List<Visite> deLaDemande(long demandeId) {
        return lire(" where v.demande_id = :p order by v.date_visite desc, v.id desc", demandeId);
    }

    /** Les visites à faire d'un technicien, d'hier à J+7, comme sa tournée de poses. */
    @Transactional(readOnly = true)
    public List<Visite> duTechnicien(long technicienId) {
        LocalDate aujourdhui = LocalDate.ofInstant(horloge.instant(), Creneau.DAKAR);
        return jdbc.sql(SELECTION + """
                         where v.technicien_id = :t and v.statut = 'PREVUE' and v.date_visite between :d and :f
                         order by v.date_visite, v.creneau desc
                        """)
                .param("t", technicienId).param("d", Date.valueOf(aujourdhui.minusDays(1)))
                .param("f", Date.valueOf(aujourdhui.plusDays(7))).query((rs, i) -> visite(rs)).list();
    }

    @Transactional(readOnly = true)
    public List<Visite> entre(LocalDate du, LocalDate au) {
        return jdbc.sql(SELECTION + " where v.statut = 'PREVUE' and v.date_visite between :d and :f order by v.date_visite")
                .param("d", Date.valueOf(du)).param("f", Date.valueOf(au)).query((rs, i) -> visite(rs)).list();
    }

    Visite trouver(long id) {
        return lire(" where v.id = :p", id).stream().findFirst()
                .orElseThrow(() -> new RessourceIntrouvableException("Visite", id));
    }

    private List<Visite> lire(String suite, long parametre) {
        return jdbc.sql(SELECTION + suite).param("p", parametre).query((rs, i) -> visite(rs)).list();
    }

    private static Visite visite(java.sql.ResultSet rs) throws java.sql.SQLException {
        OffsetDateTime regle = rs.getObject(15, OffsetDateTime.class);
        return new Visite(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getDate(5).toLocalDate(),
                Creneau.valueOf(rs.getString(6)), rs.getObject(7, Long.class), rs.getString(8), rs.getString(9),
                rs.getString(10), rs.getString(11), rs.getString(12), rs.getLong(13), rs.getBoolean(14),
                regle == null ? null : regle.toInstant(), rs.getString(16));
    }

    private OffsetDateTime maintenant() {
        return OffsetDateTime.ofInstant(horloge.instant(), ZoneOffset.UTC);
    }
}
