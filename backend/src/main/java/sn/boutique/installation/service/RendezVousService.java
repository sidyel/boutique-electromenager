package sn.boutique.installation.service;

import java.sql.Date;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.installation.dto.RendezVousDto.VueClient;
import sn.boutique.installation.modele.Creneau;
import sn.boutique.installation.modele.StatutRendezVous;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/**
 * Rendez-vous d'installation. Une commande avec installation a un rendez-vous, d'abord « à fixer ». La réservation se
 * fait sous un verrou propre à la zone et au jour : deux clients ne prennent pas la dernière place en même temps.
 * <p>
 * Client : au plus tôt 48 h après la commande, jamais avant la livraison prévue ; report ou annulation jusqu'à 24 h
 * avant, deux fois au plus, ensuite par le service client. L'administration suit les mêmes disponibilités (elle les
 * ajuste par les exceptions de capacité) mais n'est pas limitée par les 24 h ni par le nombre de reports.
 */
@Service
@RequiredArgsConstructor
public class RendezVousService {

    public static final Duration DELAI_APRES_COMMANDE = Duration.ofHours(48);
    public static final Duration DELAI_MODIFICATION = Duration.ofHours(24);
    public static final int REPORTS_MAXIMUM = 2;

    private final JdbcClient jdbc;
    private final DisponibiliteService disponibilites;
    private final JournalAdministration journal;
    private final ApplicationEventPublisher evenements;
    private final Clock horloge;

    /** Le client doit être prévenu (après validation de la transaction). */
    public record RendezVousModifie(long commandeId, Nature nature) {
    }

    public enum Nature {
        FIXE, DEPLACE, ANNULE
    }

    /** Rendez-vous et ce qu'il faut de la commande pour appliquer les règles. */
    public record Etat(long id, long commandeId, String numero, long zoneId, StatutRendezVous statut, LocalDate date,
                       Creneau creneau, int duree, int reportsClient, Instant commandeLe, String statutCommande,
                       int delaiLivraisonJours, int delaiInstallationJours) {

        boolean commandeClose() {
            return "ANNULEE".equals(statutCommande) || "REMBOURSEE".equals(statutCommande);
        }

        /** Premier jour possible : délai de la zone, et jamais avant la livraison prévue tant qu'elle n'a pas eu lieu. */
        LocalDate premierJour() {
            LocalDate commande = LocalDate.ofInstant(commandeLe, Creneau.DAKAR);
            LocalDate zone = commande.plusDays(delaiInstallationJours);
            LocalDate livraison = "LIVREE".equals(statutCommande) ? commande : commande.plusDays(delaiLivraisonJours);
            return zone.isAfter(livraison) ? zone : livraison;
        }
    }

    // ------------------------------------------------------------------------------------------ cycle de vie

    /** À la création d'une commande avec installation (même transaction). */
    @Transactional
    public void creer(long commandeId, long zoneId, int duree) {
        OffsetDateTime maintenant = maintenant();
        jdbc.sql("""
                        insert into rendez_vous (commande_id, zone_id, statut, duree_creneaux, date_creation, date_modification)
                        values (:c, :z, 'A_FIXER', :d, :m, :m)
                        """).param("c", commandeId).param("z", zoneId).param("d", duree).param("m", maintenant).update();
    }

    /** Commande annulée (par le client, l'équipe ou à l'expiration) : la place est libérée. */
    @Transactional
    public void liberer(long commandeId) {
        jdbc.sql("""
                        update rendez_vous set statut = 'ANNULE', a_appeler = null, date_modification = :m, version = version + 1
                         where commande_id = :c and statut <> 'ANNULE'
                        """).param("c", commandeId).param("m", maintenant()).update();
    }

    /** Commande réactivée par un paiement tardif : le créneau libéré est à choisir de nouveau. */
    @Transactional
    public void reprendre(long commandeId) {
        jdbc.sql("""
                        update rendez_vous set statut = 'A_FIXER', date_rdv = null, creneau = null, rappel_envoye_le = null,
                               date_modification = :m, version = version + 1
                         where commande_id = :c and statut = 'ANNULE'
                        """).param("c", commandeId).param("m", maintenant()).update();
    }

    /** Choix fait pendant la commande : mêmes règles, sans e-mail à part (la confirmation de commande l'annonce). */
    @Transactional
    public void choisirALaCommande(long commandeId, LocalDate date, Creneau creneau) {
        reserver(exiger(commandeId), date, creneau, true);
    }

    // ------------------------------------------------------------------------------------------ tunnel

    public record CreneauxPanier(int dureeCreneaux, List<DisponibiliteService.Jour> jours) {
    }

    /** Créneaux proposés avant la commande : rien sans installation ou dans une zone qui n'en propose pas. */
    @Transactional(readOnly = true)
    public CreneauxPanier creneauxPanier(long zoneId, int duree) {
        record Zone(boolean installation, int delaiLivraison, int delaiInstallation) {
        }
        Zone zone = jdbc.sql("select installation_disponible, delai_jours, delai_installation_jours from zone_livraison where id = :z")
                .param("z", zoneId).query((rs, i) -> new Zone(rs.getBoolean(1), rs.getInt(2), rs.getInt(3))).optional()
                .orElseThrow(() -> new RessourceIntrouvableException("Zone", zoneId));
        if (duree == 0 || !zone.installation()) {
            return new CreneauxPanier(duree, List.of());
        }
        Instant maintenant = horloge.instant();
        LocalDate premier = LocalDate.ofInstant(maintenant, Creneau.DAKAR)
                .plusDays(Math.max(zone.delaiLivraison(), zone.delaiInstallation()));
        return new CreneauxPanier(duree, disponibilites.disponibilites(zoneId, duree, premier,
                maintenant.plus(DELAI_APRES_COMMANDE), null));
    }

    // ------------------------------------------------------------------------------------------ client

    @Transactional(readOnly = true)
    public Optional<VueClient> vueClient(long commandeId) {
        return trouver(commandeId).filter(e -> !e.commandeClose() && e.statut() != StatutRendezVous.ANNULE).map(this::vue);
    }

    @Transactional
    public VueClient choisirParClient(long commandeId, LocalDate date, Creneau creneau) {
        Etat etat = modifiableParClient(commandeId);
        boolean report = etat.statut() == StatutRendezVous.PREVU;
        if (report && date.equals(etat.date()) && creneau == etat.creneau()) {
            return vue(etat);
        }
        reserver(etat, date, creneau, true);
        if (report) {
            jdbc.sql("update rendez_vous set reports_client = reports_client + 1 where id = :i").param("i", etat.id()).update();
        }
        evenements.publishEvent(new RendezVousModifie(commandeId, report ? Nature.DEPLACE : Nature.FIXE));
        return vue(exiger(commandeId));
    }

    @Transactional
    public VueClient annulerParClient(long commandeId) {
        Etat etat = modifiableParClient(commandeId);
        if (etat.statut() != StatutRendezVous.PREVU) {
            throw new ConflitException("RENDEZ_VOUS_NON_PREVU", "Aucun rendez-vous n'est prévu pour cette commande.");
        }
        remettreAFixer(etat);
        jdbc.sql("update rendez_vous set reports_client = reports_client + 1 where id = :i").param("i", etat.id()).update();
        evenements.publishEvent(new RendezVousModifie(commandeId, Nature.ANNULE));
        return vue(exiger(commandeId));
    }

    private Etat modifiableParClient(long commandeId) {
        Etat etat = exiger(commandeId);
        String blocage = blocage(etat);
        if (blocage != null) {
            throw new RegleMetierException(blocage, message(blocage));
        }
        return etat;
    }

    /** Code expliquant pourquoi le client ne peut plus agir en ligne, ou null. */
    private String blocage(Etat etat) {
        if (etat.commandeClose() || etat.statut() == StatutRendezVous.ANNULE) {
            return "COMMANDE_CLOSE";
        }
        if (etat.statut() == StatutRendezVous.PREVU
                && etat.creneau().debutLe(etat.date()).minus(DELAI_MODIFICATION).isBefore(horloge.instant())) {
            return "RENDEZ_VOUS_TROP_PROCHE";
        }
        return etat.reportsClient() >= REPORTS_MAXIMUM ? "REPORTS_EPUISES" : null;
    }

    private static String message(String blocage) {
        return switch (blocage) {
            case "RENDEZ_VOUS_TROP_PROCHE" -> "À moins de 24 heures du rendez-vous, appelez-nous pour le modifier.";
            case "REPORTS_EPUISES" -> "Ce rendez-vous a déjà été modifié deux fois : contactez notre service client.";
            default -> "Cette commande ne permet plus de prendre rendez-vous.";
        };
    }

    private VueClient vue(Etat etat) {
        String blocage = blocage(etat);
        boolean prevu = etat.statut() == StatutRendezVous.PREVU;
        return new VueClient(etat.statut(), etat.date(), etat.creneau(), etat.duree(), blocage == null,
                prevu && blocage == null, Math.max(0, REPORTS_MAXIMUM - etat.reportsClient()), blocage,
                blocage == null ? null : message(blocage));
    }

    /** Créneaux proposés pour une commande déjà passée. */
    @Transactional(readOnly = true)
    public List<DisponibiliteService.Jour> creneaux(long commandeId, boolean client) {
        Etat etat = exiger(commandeId);
        if (etat.commandeClose() || etat.statut() == StatutRendezVous.ANNULE) {
            return List.of();
        }
        return disponibilites.disponibilites(etat.zoneId(), etat.duree(), premierJour(etat), auPlusTot(etat, client), etat.id());
    }

    // ------------------------------------------------------------------------------------------ administration

    /** Fixer ou déplacer un rendez-vous (pendant l'appel de confirmation, ou à la demande du client). */
    @Transactional
    public void fixerParAdmin(long commandeId, LocalDate date, Creneau creneau) {
        Etat etat = exiger(commandeId);
        if (etat.commandeClose() || etat.statut() == StatutRendezVous.ANNULE) {
            throw new ConflitException("COMMANDE_CLOSE", "La commande est annulée ou remboursée : aucun rendez-vous à fixer.");
        }
        boolean deplacement = etat.statut() == StatutRendezVous.PREVU;
        reserver(etat, date, creneau, false);
        journal.enregistrer(deplacement ? "RENDEZ_VOUS_DEPLACE" : "RENDEZ_VOUS_FIXE", "RendezVous", etat.numero(),
                valeurs(etat), valeurs(exiger(commandeId)));
        evenements.publishEvent(new RendezVousModifie(commandeId, deplacement ? Nature.DEPLACE : Nature.FIXE));
    }

    @Transactional
    public void annulerParAdmin(long commandeId) {
        Etat etat = exiger(commandeId);
        if (etat.statut() != StatutRendezVous.PREVU) {
            throw new ConflitException("RENDEZ_VOUS_NON_PREVU", "Aucun rendez-vous n'est prévu pour cette commande.");
        }
        remettreAFixer(etat);
        journal.enregistrer("RENDEZ_VOUS_ANNULE", "RendezVous", etat.numero(), valeurs(etat), valeurs(exiger(commandeId)));
        evenements.publishEvent(new RendezVousModifie(commandeId, Nature.ANNULE));
    }

    /** Le client a été appelé : il sort de la liste « à appeler ». */
    @Transactional
    public void marquerAppele(long commandeId) {
        Etat etat = exiger(commandeId);
        jdbc.sql("update rendez_vous set a_appeler = null, date_modification = :m where id = :i")
                .param("m", maintenant()).param("i", etat.id()).update();
        journal.enregistrer("RENDEZ_VOUS_CLIENT_APPELE", "RendezVous", etat.numero(), null, null);
    }

    // ------------------------------------------------------------------------------------------ interne

    /** Premier jour proposé : jamais dans le passé, même pour une commande ancienne encore « à fixer ». */
    private LocalDate premierJour(Etat etat) {
        LocalDate aujourdhui = LocalDate.ofInstant(horloge.instant(), Creneau.DAKAR);
        return etat.premierJour().isAfter(aujourdhui) ? etat.premierJour() : aujourdhui;
    }

    /** 48 h après la commande au plus tôt ; le client ne prend pas non plus un créneau à moins de 24 h. */
    private Instant auPlusTot(Etat etat, boolean client) {
        Instant apresCommande = etat.commandeLe().plus(DELAI_APRES_COMMANDE);
        Instant plancher = client ? horloge.instant().plus(DELAI_MODIFICATION) : horloge.instant();
        return apresCommande.isAfter(plancher) ? apresCommande : plancher;
    }

    private void reserver(Etat etat, LocalDate date, Creneau creneau, boolean client) {
        // Un seul à la fois par zone et par jour : la capacité est relue après le verrou
        jdbc.sql("select pg_advisory_xact_lock(hashtext(:cle))").param("cle", "rdv:" + etat.zoneId() + ":" + date)
                .query((rs, i) -> 0).list();
        DisponibiliteService.Etat disponibilite = disponibilites.etat(etat.zoneId(), date, creneau, etat.duree(),
                premierJour(etat), auPlusTot(etat, client), etat.id());
        switch (disponibilite) {
            case COMPLET -> throw new ConflitException("CRENEAU_COMPLET", "Ce créneau est complet : choisissez-en un autre.");
            case JOUR_FERME -> throw new ConflitException("JOUR_FERME", "Nous n'intervenons pas ce jour-là : choisissez une autre date.");
            case HORS_PERIODE -> throw new ConflitException("CRENEAU_NON_PROPOSE",
                    "Ce créneau n'est pas proposé (au plus tôt 48 heures après la commande, et pas avant la livraison).");
            case LIBRE -> {
                // un nouveau créneau remet à zéro le rappel et les appels à passer
                jdbc.sql("""
                                update rendez_vous set statut = 'PREVU', date_rdv = :d, creneau = :c, rappel_envoye_le = null,
                                       a_appeler = null, date_modification = :m, version = version + 1
                                 where id = :i
                                """).param("d", Date.valueOf(date)).param("c", creneau.name()).param("m", maintenant())
                        .param("i", etat.id()).update();
            }
        }
    }

    private void remettreAFixer(Etat etat) {
        jdbc.sql("""
                        update rendez_vous set statut = 'A_FIXER', date_rdv = null, creneau = null, rappel_envoye_le = null,
                               a_appeler = null, date_modification = :m, version = version + 1
                         where id = :i
                        """).param("m", maintenant()).param("i", etat.id()).update();
    }

    public Optional<Etat> trouver(long commandeId) {
        return jdbc.sql("""
                        select r.id, r.commande_id, c.numero, r.zone_id, r.statut, r.date_rdv, r.creneau, r.duree_creneaux,
                               r.reports_client, c.date_creation, c.statut, z.delai_jours, z.delai_installation_jours
                          from rendez_vous r
                          join commande c on c.id = r.commande_id
                          join zone_livraison z on z.id = r.zone_id
                         where r.commande_id = :c
                        """)
                .param("c", commandeId)
                .query((rs, i) -> new Etat(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getLong(4),
                        StatutRendezVous.valueOf(rs.getString(5)), rs.getDate(6) == null ? null : rs.getDate(6).toLocalDate(),
                        rs.getString(7) == null ? null : Creneau.valueOf(rs.getString(7)), rs.getInt(8), rs.getInt(9),
                        rs.getObject(10, OffsetDateTime.class).toInstant(), rs.getString(11), rs.getInt(12), rs.getInt(13)))
                .optional();
    }

    private Etat exiger(long commandeId) {
        return trouver(commandeId).orElseThrow(() -> new RessourceIntrouvableException("Rendez-vous", commandeId));
    }

    private static Map<String, Object> valeurs(Etat etat) {
        Map<String, Object> valeurs = new LinkedHashMap<>();
        valeurs.put("statut", etat.statut().name());
        valeurs.put("date", etat.date() == null ? null : etat.date().toString());
        valeurs.put("creneau", etat.creneau() == null ? null : etat.creneau().name());
        return valeurs;
    }

    private OffsetDateTime maintenant() {
        return OffsetDateTime.ofInstant(horloge.instant(), ZoneOffset.UTC);
    }
}
