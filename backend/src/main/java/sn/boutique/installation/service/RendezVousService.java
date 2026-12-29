package sn.boutique.installation.service;

import java.sql.Date;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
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
    private final AgendaTechniciens agenda;
    private final JournalAdministration journal;
    private final ApplicationEventPublisher evenements;
    private final Clock horloge;

    /** Le client doit être prévenu (après validation de la transaction). */
    public record RendezVousModifie(long commandeId, Nature nature) {
    }

    public enum Nature {
        FIXE, DEPLACE, ANNULE
    }

    /** Le technicien doit être prévenu. {@code ancienne…} : seulement pour une intervention déplacée. */
    public record AffectationModifiee(long rendezVousId, long technicienId, Changement changement, LocalDate date,
                                      Creneau creneau, LocalDate ancienneDate, Creneau ancienCreneau) {
    }

    public enum Changement {
        AFFECTEE, RETIREE, DEPLACEE
    }

    /** Rendez-vous et ce qu'il faut de la commande pour appliquer les règles. */
    public record Etat(long id, long commandeId, String numero, long zoneId, StatutRendezVous statut, LocalDate date,
                       Creneau creneau, int duree, int reportsClient, Instant commandeLe, String statutCommande,
                       int delaiLivraisonJours, int delaiInstallationJours, LocalDate livraisonFixee) {

        boolean commandeClose() {
            return "ANNULEE".equals(statutCommande) || "REMBOURSEE".equals(statutCommande);
        }

        LocalDate dateCommande() {
            return LocalDate.ofInstant(commandeLe, Creneau.DAKAR);
        }
    }

    /** Date de livraison qui borne l'installation : celle fixée par l'équipe, sinon l'estimation en jours ouvrés. */
    private LocalDate livraison(Etat etat) {
        if (etat.livraisonFixee() != null) {
            return etat.livraisonFixee();
        }
        return "LIVREE".equals(etat.statutCommande()) ? etat.dateCommande()
                : disponibilites.livraisonEstimee(etat.dateCommande(), etat.delaiLivraisonJours());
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
        trouver(commandeId).filter(e -> e.statut() == StatutRendezVous.PREVU && !interventionTerminee(e.id()))
                .ifPresent(this::retirerTechnicien);
        jdbc.sql("""
                        update rendez_vous set statut = 'ANNULE', a_appeler = null, technicien_id = null, date_modification = :m,
                               version = version + 1
                         where commande_id = :c and type = 'INSTALLATION' and statut <> 'ANNULE'
                        """).param("c", commandeId).param("m", maintenant()).update();
    }

    /** Commande réactivée par un paiement tardif : le créneau libéré est à choisir de nouveau. */
    @Transactional
    public void reprendre(long commandeId) {
        jdbc.sql("""
                        update rendez_vous set statut = 'A_FIXER', date_rdv = null, creneau = null, rappel_envoye_le = null,
                               date_modification = :m, version = version + 1
                         where commande_id = :c and type = 'INSTALLATION' and statut = 'ANNULE'
                        """).param("c", commandeId).param("m", maintenant()).update();
    }

    /** Choix fait pendant la commande : mêmes règles, sans e-mail à part (la confirmation de commande l'annonce). */
    @Transactional
    public void choisirALaCommande(long commandeId, LocalDate date, Creneau creneau) {
        reserver(exiger(commandeId), date, creneau);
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
        LocalDate aujourdhui = LocalDate.ofInstant(maintenant, Creneau.DAKAR);
        LocalDate livraison = disponibilites.livraisonEstimee(aujourdhui, zone.delaiLivraison());
        LocalDate installation = aujourdhui.plusDays(zone.delaiInstallation());
        LocalDate premier = livraison.isAfter(installation) ? livraison : installation;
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
        reserver(etat, date, creneau);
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
        if (attendLAcompte(etat.commandeId())) {
            return "ACOMPTE_ATTENDU";
        }
        if (attendLAppareil(etat.commandeId())) {
            return "APPAREIL_ATTENDU";
        }
        if (interventionTerminee(etat.id())) {
            return "INTERVENTION_FAITE";
        }
        if (etat.statut() == StatutRendezVous.PREVU
                && etat.creneau().debutLe(etat.date()).minus(DELAI_MODIFICATION).isBefore(horloge.instant())) {
            return "RENDEZ_VOUS_TROP_PROCHE";
        }
        return etat.reportsClient() >= REPORTS_MAXIMUM ? "REPORTS_EPUISES" : null;
    }

    /** Devis avec acompte pas encore versé : le client attend pour choisir sa date ; l'équipe peut toujours la fixer. */
    @Transactional(readOnly = true)
    public boolean attendLAcompte(long commandeId) {
        return jdbc.sql("""
                        select exists (select 1 from commande c join devis d on d.commande_id = c.id
                         where c.id = :c and c.statut = 'EN_ATTENTE_CONFIRMATION' and d.acompte_pourcent > 0)
                        """).param("c", commandeId).query(Boolean.class).single();
    }

    /** Commande sur commande dont un appareil n'est pas encore arrivé : la date d'installation se choisit après. */
    public boolean attendLAppareil(long commandeId) {
        // type-ligne: tous — seules les lignes d'appareil sur commande ont un stock à réserver
        return jdbc.sql("""
                        select exists (select 1 from commande c where c.id = :c and c.sur_commande_etape is not null
                           and exists (select 1 from ligne_commande l where l.commande_id = c.id and l.stock_a_reserver))
                        """).param("c", commandeId).query(Boolean.class).single();
    }

    private static String message(String blocage) {
        return switch (blocage) {
            case "ACOMPTE_ATTENDU" -> "Vous pourrez choisir votre date dès réception de l'acompte.";
            case "APPAREIL_ATTENDU" -> "Vous pourrez choisir votre date dès l'arrivée de votre appareil : nous vous prévenons.";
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
    public List<DisponibiliteService.Jour> creneaux(long commandeId) {
        Etat etat = exiger(commandeId);
        if (etat.commandeClose() || etat.statut() == StatutRendezVous.ANNULE) {
            return List.of();
        }
        return disponibilites.disponibilites(etat.zoneId(), etat.duree(), premierJour(etat), auPlusTotClient(etat), etat.id());
    }

    // ------------------------------------------------------------------------------------------ administration

    /** Rendez-vous d'une commande vu par l'équipe : date de livraison qui le borne et créneaux, forçables ou non. */
    public record FicheEquipe(VueClient rendezVous, LocalDate livraison, boolean livraisonFixee,
                              List<DisponibiliteService.JourEquipe> creneaux, Long technicienId, String etape) {
    }

    @Transactional(readOnly = true)
    public Optional<FicheEquipe> ficheEquipe(long commandeId) {
        return vueClient(commandeId).map(vue -> {
            Etat e = exiger(commandeId);
            Long technicien = jdbc.sql("select technicien_id from rendez_vous where id = :r").param("r", e.id())
                    .query((rs, i) -> (Long) rs.getObject(1, Long.class)).list().getFirst();
            String etape = jdbc.sql("select etape from intervention where rendez_vous_id = :r").param("r", e.id())
                    .query(String.class).optional().orElse(null);
            return new FicheEquipe(vue, livraison(e), e.livraisonFixee() != null,
                    e.commandeClose() ? List.of() : disponibilites.disponibilitesEquipe(e.zoneId(), e.duree(),
                            apresLivraison(e), delaiHabituel(e), e.id()), technicien, etape);
        });
    }

    /**
     * Fixer ou retirer la date de livraison. Un rendez-vous prévu avant elle n'est pas annulé en silence : le client
     * passe dans la liste « à appeler ».
     */
    /** Le client doit être prévenu de la nouvelle date de livraison (après validation de la transaction). */
    public record LivraisonModifiee(long commandeId) {
    }

    @Transactional
    public void fixerLivraison(long commandeId, LocalDate date) {
        Optional<Etat> existant = trouver(commandeId);
        if (existant.isEmpty()) {
            fixerLivraisonSansRendezVous(commandeId, date);
            return;
        }
        Etat etat = existant.get();
        if (etat.commandeClose()) {
            throw new ConflitException("COMMANDE_CLOSE", "La commande est annulée ou remboursée.");
        }
        if (date != null && (date.isBefore(etat.dateCommande()) || date.isAfter(etat.dateCommande().plusYears(1)))) {
            throw new RegleMetierException("DATE_LIVRAISON_INVALIDE",
                    "La livraison doit être prévue après la commande, dans l'année.");
        }
        jdbc.sql("update commande set date_livraison_prevue = :d where id = :c")
                .param("d", date == null ? null : Date.valueOf(date), java.sql.Types.DATE).param("c", commandeId).update();
        if (etat.statut() == StatutRendezVous.PREVU && date != null && etat.date().isBefore(date)) {
            jdbc.sql("update rendez_vous set a_appeler = 'LIVRAISON_APRES', date_modification = :m where id = :i")
                    .param("m", maintenant()).param("i", etat.id()).update();
        } else {
            jdbc.sql("update rendez_vous set a_appeler = null where id = :i and a_appeler = 'LIVRAISON_APRES'")
                    .param("i", etat.id()).update();
        }
        Map<String, Object> avant = new LinkedHashMap<>();
        avant.put("dateLivraison", etat.livraisonFixee() == null ? null : etat.livraisonFixee().toString());
        Map<String, Object> apres = new LinkedHashMap<>();
        apres.put("dateLivraison", date == null ? null : date.toString());
        journal.enregistrer("DATE_LIVRAISON_MODIFIEE", "RendezVous", etat.numero(), avant, apres);
        evenements.publishEvent(new LivraisonModifiee(commandeId));
    }

    /** Commande sans installation : seule la date de la commande est mise à jour. */
    private void fixerLivraisonSansRendezVous(long commandeId, LocalDate date) {
        var ligne = jdbc.sql("select numero, statut, (date_creation at time zone 'Africa/Dakar')::date, date_livraison_prevue "
                        + "from commande where id = :c").param("c", commandeId)
                .query((rs, i) -> new Object[]{rs.getString(1), rs.getString(2), rs.getDate(3).toLocalDate(), rs.getDate(4)})
                .optional().orElseThrow(() -> new RessourceIntrouvableException("Commande", commandeId));
        String statut = (String) ligne[1];
        LocalDate commande = (LocalDate) ligne[2];
        if ("ANNULEE".equals(statut) || "REMBOURSEE".equals(statut)) {
            throw new ConflitException("COMMANDE_CLOSE", "La commande est annulée ou remboursée.");
        }
        if (date != null && (date.isBefore(commande) || date.isAfter(commande.plusYears(1)))) {
            throw new RegleMetierException("DATE_LIVRAISON_INVALIDE",
                    "La livraison doit être prévue après la commande, dans l'année.");
        }
        jdbc.sql("update commande set date_livraison_prevue = :d where id = :c")
                .param("d", date == null ? null : Date.valueOf(date), java.sql.Types.DATE).param("c", commandeId).update();
        Map<String, Object> avant = new LinkedHashMap<>();
        avant.put("dateLivraison", ligne[3] == null ? null : ((Date) ligne[3]).toLocalDate().toString());
        Map<String, Object> apres = new LinkedHashMap<>();
        apres.put("dateLivraison", date == null ? null : date.toString());
        journal.enregistrer("DATE_LIVRAISON_MODIFIEE", "Commande", (String) ligne[0], avant, apres);
        evenements.publishEvent(new LivraisonModifiee(commandeId));
    }

    /**
     * Fixer ou déplacer un rendez-vous (pendant l'appel de confirmation, ou à la demande du client). L'équipe peut
     * forcer un créneau complet ou sous le délai habituel, après confirmation, et c'est tracé. Jamais un jour fermé,
     * un créneau passé ni avant la livraison.
     */
    @Transactional
    public void fixerParAdmin(long commandeId, LocalDate date, Creneau creneau, boolean forcer) {
        Etat etat = exiger(commandeId);
        if (etat.commandeClose() || etat.statut() == StatutRendezVous.ANNULE) {
            throw new ConflitException("COMMANDE_CLOSE", "La commande est annulée ou remboursée : aucun rendez-vous à fixer.");
        }
        boolean deplacement = etat.statut() == StatutRendezVous.PREVU;
        verrouiller(etat, date);
        LocalDate premier = apresLivraison(etat);
        if (date.isBefore(premier) || date.isAfter(premier.plusDays(DisponibiliteService.HORIZON_JOURS - 1))
                || !creneau.debutLe(date).isAfter(horloge.instant())
                || !DisponibiliteService.departs(etat.duree()).contains(creneau)) {
            throw new ConflitException("CRENEAU_NON_PROPOSE",
                    "Ce créneau n'est pas possible : il est passé, trop lointain ou avant la date de livraison.");
        }
        if (!disponibilites.joursOuvres(date).test(date)) {
            throw new ConflitException("JOUR_FERME", "Ce jour est fermé : rouvrez-le dans les capacités pour y intervenir.");
        }
        List<String> derogations = new ArrayList<>();
        if (!disponibilites.capacites(etat.zoneId(), date, date, etat.id()).libre(date, creneau, etat.duree())) {
            derogations.add("dépasse la capacité");
        }
        if (creneau.debutLe(date).isBefore(delaiHabituel(etat))) {
            derogations.add(creneau.debutLe(date).isBefore(etat.commandeLe().plus(DELAI_APRES_COMMANDE))
                    ? "délai inférieur à 48 h" : "délai inférieur à celui de la zone");
        }
        if (!derogations.isEmpty() && !forcer) {
            throw new ConflitException("DEROGATION_REQUISE",
                    "À confirmer pour ce créneau : " + String.join(" ; ", derogations) + ".");
        }
        prevoir(etat, date, creneau);
        Map<String, Object> apres = new LinkedHashMap<>(valeurs(exiger(commandeId)));
        if (!derogations.isEmpty()) {
            apres.put("derogations", String.join(" ; ", derogations));
        }
        String action = !derogations.isEmpty() ? "RENDEZ_VOUS_FORCE" : deplacement ? "RENDEZ_VOUS_DEPLACE" : "RENDEZ_VOUS_FIXE";
        journal.enregistrer(action, "RendezVous", etat.numero(), valeurs(etat), apres);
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

    /** Premier jour de livraison possible, jamais dans le passé (commande ancienne encore « à fixer »). */
    private LocalDate apresLivraison(Etat etat) {
        LocalDate aujourdhui = LocalDate.ofInstant(horloge.instant(), Creneau.DAKAR);
        LocalDate livraison = livraison(etat);
        return livraison.isAfter(aujourdhui) ? livraison : aujourdhui;
    }

    /** Premier jour proposé au client : aussi le délai d'installation de la zone. */
    private LocalDate premierJour(Etat etat) {
        LocalDate zone = etat.dateCommande().plusDays(etat.delaiInstallationJours());
        LocalDate livraison = apresLivraison(etat);
        return zone.isAfter(livraison) ? zone : livraison;
    }

    /** Le client : 48 h après la commande au plus tôt, et jamais à moins de 24 h. */
    private Instant auPlusTotClient(Etat etat) {
        Instant apresCommande = etat.commandeLe().plus(DELAI_APRES_COMMANDE);
        Instant plancher = horloge.instant().plus(DELAI_MODIFICATION);
        return apresCommande.isAfter(plancher) ? apresCommande : plancher;
    }

    /** En dessous, l'équipe doit confirmer qu'elle force : 48 h après la commande et délai d'installation de la zone. */
    private Instant delaiHabituel(Etat etat) {
        Instant apresCommande = etat.commandeLe().plus(DELAI_APRES_COMMANDE);
        Instant zone = etat.dateCommande().plusDays(etat.delaiInstallationJours()).atStartOfDay(Creneau.DAKAR).toInstant();
        return apresCommande.isAfter(zone) ? apresCommande : zone;
    }

    /** Un seul à la fois par zone et par jour : la capacité est relue après le verrou. */
    private void verrouiller(Etat etat, LocalDate date) {
        jdbc.sql("select pg_advisory_xact_lock(hashtext(:cle))").param("cle", "rdv:" + etat.zoneId() + ":" + date)
                .query((rs, i) -> 0).list();
    }

    private void reserver(Etat etat, LocalDate date, Creneau creneau) {
        verrouiller(etat, date);
        DisponibiliteService.Etat disponibilite = disponibilites.etat(etat.zoneId(), date, creneau, etat.duree(),
                premierJour(etat), auPlusTotClient(etat), etat.id());
        switch (disponibilite) {
            case COMPLET -> throw new ConflitException("CRENEAU_COMPLET", "Ce créneau est complet : choisissez-en un autre.");
            case JOUR_FERME -> throw new ConflitException("JOUR_FERME", "Nous n'intervenons pas ce jour-là : choisissez une autre date.");
            case HORS_PERIODE -> throw new ConflitException("CRENEAU_NON_PROPOSE",
                    "Ce créneau n'est pas proposé (au plus tôt 48 heures après la commande, et pas avant la livraison).");
            case LIBRE -> prevoir(etat, date, creneau);
        }
    }

    /**
     * Un nouveau créneau remet à zéro le rappel et les appels à passer. Le technicien garde l'intervention s'il est
     * libre et présent au nouveau créneau ; sinon elle redevient à affecter.
     */
    private void prevoir(Etat etat, LocalDate date, Creneau creneau) {
        oublierIntervention(etat);
        Long technicien = agenda.technicienVerrouille(etat.id());
        boolean change = technicien != null && !(date.equals(etat.date()) && creneau == etat.creneau());
        Long garde = technicien;
        if (change) {
            agenda.verrouiller(technicien, date);
            if (!agenda.disponible(technicien, date, creneau, etat.duree(), etat.id())) {
                garde = null;
            }
        }
        jdbc.sql("""
                        update rendez_vous set statut = 'PREVU', date_rdv = :d, date_fin_rdv = :fin, creneau = :c, rappel_envoye_le = null,
                               technicien_id = :t, a_appeler = null, date_modification = :m, version = version + 1
                         where id = :i
                        """).param("d", Date.valueOf(date)).param("c", creneau.name()).param("m", maintenant())
                .param("fin", etat.duree() > 2 ? Date.valueOf(disponibilites.joursCouverts(date, etat.duree()).getLast()) : null,
                        java.sql.Types.DATE)
                .param("t", garde, java.sql.Types.BIGINT).param("i", etat.id()).update();
        if (change) {
            evenements.publishEvent(garde != null
                    ? new AffectationModifiee(etat.id(), technicien, Changement.DEPLACEE, date, creneau, etat.date(), etat.creneau())
                    : new AffectationModifiee(etat.id(), technicien, Changement.RETIREE, etat.date(), etat.creneau(), null, null));
        }
    }

    private void retirerTechnicien(Etat etat) {
        Long technicien = agenda.technicienVerrouille(etat.id());
        if (technicien != null) {
            evenements.publishEvent(new AffectationModifiee(etat.id(), technicien, Changement.RETIREE, etat.date(),
                    etat.creneau(), null, null));
        }
    }

    /** Une date qui change repart de zéro (le technicien est à réaffecter) ; une intervention faite ne se déplace pas. */
    private void oublierIntervention(Etat etat) {
        if (interventionTerminee(etat.id())) {
            throw new ConflitException("INTERVENTION_FAITE", "L'installation est déjà faite : ce rendez-vous ne change plus.");
        }
        jdbc.sql("delete from intervention where rendez_vous_id = :r").param("r", etat.id()).update();
    }

    private boolean interventionTerminee(long rendezVousId) {
        return jdbc.sql("select count(*) from intervention where rendez_vous_id = :r and etape = 'TERMINEE'")
                .param("r", rendezVousId).query(Long.class).single() > 0;
    }

    private void remettreAFixer(Etat etat) {
        oublierIntervention(etat);
        retirerTechnicien(etat);
        jdbc.sql("""
                        update rendez_vous set statut = 'A_FIXER', date_rdv = null, creneau = null, rappel_envoye_le = null,
                               technicien_id = null, a_appeler = null, date_modification = :m, version = version + 1
                         where id = :i
                        """).param("m", maintenant()).param("i", etat.id()).update();
    }

    public Optional<Etat> trouver(long commandeId) {
        return jdbc.sql("""
                        select r.id, r.commande_id, c.numero, r.zone_id, r.statut, r.date_rdv, r.creneau, r.duree_creneaux,
                               r.reports_client, c.date_creation, c.statut, z.delai_jours, z.delai_installation_jours,
                               c.date_livraison_prevue
                          from rendez_vous r
                          join commande c on c.id = r.commande_id
                          join zone_livraison z on z.id = r.zone_id
                         where r.commande_id = :c and r.type = 'INSTALLATION'
                        """)
                .param("c", commandeId)
                .query((rs, i) -> new Etat(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getLong(4),
                        StatutRendezVous.valueOf(rs.getString(5)), rs.getDate(6) == null ? null : rs.getDate(6).toLocalDate(),
                        rs.getString(7) == null ? null : Creneau.valueOf(rs.getString(7)), rs.getInt(8), rs.getInt(9),
                        rs.getObject(10, OffsetDateTime.class).toInstant(), rs.getString(11), rs.getInt(12), rs.getInt(13),
                        rs.getDate(14) == null ? null : rs.getDate(14).toLocalDate()))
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
