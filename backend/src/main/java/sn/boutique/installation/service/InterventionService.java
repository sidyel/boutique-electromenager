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
import sn.boutique.commande.depot.CommandeDepot;
import sn.boutique.commande.facture.EmissionFactureService;
import sn.boutique.commande.facture.EncaissementService;
import sn.boutique.commande.facture.EncaissementService.MoyenEncaissement;
import sn.boutique.commande.modele.Commande;
import sn.boutique.commande.modele.LigneCommande;
import sn.boutique.commande.modele.ModePaiement;
import sn.boutique.commande.modele.StatutCommande;
import sn.boutique.commande.modele.TypeLigneCommande;
import sn.boutique.contenu.depot.ParametresSiteDepot;
import sn.boutique.contenu.modele.ParametresSite;
import sn.boutique.contenu.modele.RegimeTva;
import sn.boutique.installation.depot.SupplementDepot;
import sn.boutique.installation.dto.InterventionDto.Action;
import sn.boutique.installation.dto.InterventionDto.Appareil;
import sn.boutique.installation.dto.InterventionDto.Intervention;
import sn.boutique.installation.dto.InterventionDto.Marchands;
import sn.boutique.installation.dto.InterventionDto.Prestation;
import sn.boutique.installation.dto.InterventionDto.SupplementCatalogue;
import sn.boutique.installation.dto.InterventionDto.SupplementPose;
import sn.boutique.installation.dto.InterventionDto.SupplementSaisi;
import sn.boutique.installation.dto.InterventionDto.Tournee;
import sn.boutique.installation.modele.Creneau;
import sn.boutique.installation.modele.Supplement;
import sn.boutique.noyau.alerte.AlerteAdminService;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/**
 * Interventions d'un technicien : sa tournée (de la veille à sept jours) et ses actions.
 * <p>
 * Chaque action porte une clé enregistrée dans la même transaction que son effet : renvoyée après une coupure réseau,
 * elle ne fait rien de plus. Une intervention qui n'est pas la sienne n'existe pas (404).
 */
@Service
@RequiredArgsConstructor
public class InterventionService {

    static final int JOURS_AVANT = 1;
    static final int JOURS_APRES = 7;
    /** Au-delà, « le technicien est en route » arriverait trop tard pour avoir un sens. */
    static final Duration FRAICHEUR_EN_ROUTE = Duration.ofHours(2);

    public record TechnicienEnRoute(long commandeId, long technicienId) {
    }

    public record InterventionTerminee(long rendezVousId, long commandeId, long technicienId) {
    }

    private final JdbcClient jdbc;
    private final CommandeDepot commandeDepot;
    private final SupplementDepot supplements;
    private final ParametresSiteDepot parametres;
    private final EncaissementService encaissement;
    private final sn.boutique.devis.ReglementService reglements;
    private final EmissionFactureService emission;
    private final PhotosInterventionService photos;
    private final AlerteAdminService alertes;
    private final ApplicationEventPublisher evenements;
    private final Clock horloge;

    // ------------------------------------------------------------------------------------------ tournée

    @Transactional(readOnly = true)
    public Tournee tournee(long technicienId) {
        LocalDate aujourdhui = aujourdhui();
        List<Long> ids = jdbc.sql("""
                        select r.id from rendez_vous r
                         where r.technicien_id = :t and r.statut = 'PREVU' and r.date_rdv between :du and :au
                         order by r.date_rdv, r.creneau desc, r.id
                        """)
                .param("t", technicienId).param("du", Date.valueOf(aujourdhui.minusDays(JOURS_AVANT)))
                .param("au", Date.valueOf(aujourdhui.plusDays(JOURS_APRES))).query(Long.class).list();
        List<SupplementCatalogue> catalogue = tarifSupplements();
        ParametresSite site = parametres.lire();
        return new Tournee(horloge.instant(), ids.stream().map(this::lire).toList(), catalogue,
                new Marchands(site.getNumeroMarchandWave(), site.getNumeroMarchandOrangeMoney()));
    }

    /** Journée d'un technicien à imprimer : ses interventions dans l'ordre, et le tarif des suppléments. */
    public record FeuilleDeRoute(String technicien, LocalDate date, List<Intervention> interventions,
                                 List<SupplementCatalogue> tarifSupplements) {
    }

    @Transactional(readOnly = true)
    public FeuilleDeRoute feuilleDeRoute(long technicienId, LocalDate date) {
        String nom = jdbc.sql("select trim(prenom || ' ' || nom) from utilisateur where id = :i and role = 'TECHNICIEN'")
                .param("i", technicienId).query(String.class).optional()
                .orElseThrow(() -> new RessourceIntrouvableException("Technicien", technicienId));
        List<Long> ids = jdbc.sql("""
                        select r.id from rendez_vous r join commande c on c.id = r.commande_id
                         where r.technicien_id = :t and r.statut = 'PREVU' and r.date_rdv = :d
                           and c.statut not in ('ANNULEE', 'REMBOURSEE')
                         order by r.creneau desc, r.id
                        """).param("t", technicienId).param("d", Date.valueOf(date)).query(Long.class).list();
        return new FeuilleDeRoute(nom, date, ids.stream().map(this::lire).toList(), tarifSupplements());
    }

    private List<SupplementCatalogue> tarifSupplements() {
        return jdbc.sql("select id, nom, unite, prix from supplement where actif order by nom")
                .query((rs, i) -> new SupplementCatalogue(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4)))
                .list();
    }

    private record Fiche(long id, long commandeId, String numero, LocalDate date, Creneau creneau, int duree, String zone,
                         String etape, String signataire, String motif) {
    }

    private Intervention lire(long rendezVousId) {
        Fiche f = jdbc.sql("""
                        select r.id, r.commande_id, c.numero, r.date_rdv, r.creneau, r.duree_creneaux, z.nom,
                               i.etape, i.signataire, i.motif
                          from rendez_vous r
                          join commande c on c.id = r.commande_id
                          join zone_livraison z on z.id = r.zone_id
                          left join intervention i on i.rendez_vous_id = r.id
                         where r.id = :r
                        """)
                .param("r", rendezVousId)
                .query((rs, i) -> new Fiche(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getDate(4).toLocalDate(),
                        Creneau.valueOf(rs.getString(5)), rs.getInt(6), rs.getString(7), rs.getString(8), rs.getString(9),
                        rs.getString(10)))
                .single();
        Commande c = commandeDepot.findById(f.commandeId()).orElseThrow();
        var adresse = c.getAdresseLivraison();
        String texteAdresse = adresse == null ? null : String.join(", ", java.util.stream.Stream
                .of(adresse.getAdresseLigne(), adresse.getQuartier(), adresse.getVille(), adresse.getPointDeRepere())
                .filter(v -> v != null && !v.isBlank()).toList());
        List<Appareil> appareils = c.lignesProduit().stream()
                .map(l -> new Appareil(l.getNomProduit(), l.getLibelleVariante(), l.getQuantite())).toList();
        // type-ligne: tous — prestations vendues, avec ce qu'elles incluent
        List<Prestation> prestations = c.getLignes().stream().filter(l -> l.getType() == TypeLigneCommande.PRESTATION)
                .map(l -> new Prestation(l.getNomProduit(), l.getPrestation() == null ? null : l.getPrestation().getInclus(),
                        l.getQuantite()))
                .toList();
        // type-ligne: tous — suppléments déjà constatés sur place
        List<SupplementPose> poses = c.getLignes().stream().filter(l -> l.getType() == TypeLigneCommande.SUPPLEMENT)
                .map(l -> new SupplementPose(l.getNomProduit(), l.getSupplement() == null ? "" : l.getSupplement().getUnite(),
                        l.getQuantite(), l.getPrixUnitaire(), l.getTotalLigne()))
                .toList();
        // Sur devis : le technicien encaisse le reste dû, même si l'appareil a été livré avant la pose
        long aPercevoir = c.getModePaiement().parVersements() ? reglements.resteDu(c.getId())
                : c.getModePaiement() == ModePaiement.A_LA_LIVRAISON && c.getStatut() != StatutCommande.LIVREE ? c.getTotal() : 0;
        var sav = jdbc.sql("""
                        select s.objet, s.description, s.payante, s.montant_estime, l.nom_produit from demande_sav s
                          join rendez_vous r on r.demande_sav_id = s.id left join ligne_commande l on l.id = s.ligne_commande_id
                         where r.id = :r
                        """).param("r", rendezVousId)
                .query((rs, i) -> new Object[]{rs.getString(1), rs.getString(2), rs.getBoolean(3), rs.getLong(4), rs.getString(5)})
                .optional();
        if (sav.isPresent()) {
            Object[] s = sav.get();
            appareils = s[4] == null ? List.of() : List.of(new Appareil((String) s[4], null, 1));
            prestations = List.of(new Prestation("Après-vente (" + ((String) s[0]).toLowerCase() + ")", (String) s[1], 1));
            poses = List.of();
            aPercevoir = (Boolean) s[2] ? (Long) s[3] : 0;
        }
        return new Intervention(f.id(), f.numero(), f.date(), f.creneau(), f.duree(), c.getNomClient(),
                c.getTelephoneClient(), texteAdresse, f.zone(), appareils, prestations, aPercevoir,
                confirmee(c.getStatut()), f.etape(), f.signataire(), f.motif(), poses, photos.lister(f.id()),
                sav.isEmpty() && c.getModePaiement().parVersements());
    }

    private static boolean confirmee(StatutCommande statut) {
        return statut != StatutCommande.EN_ATTENTE_CONFIRMATION && statut != StatutCommande.EN_ATTENTE_PAIEMENT;
    }

    // ------------------------------------------------------------------------------------------ actions

    private record Cible(long rendezVousId, long commandeId, LocalDate date, String etape) {
    }

    /** @return l'intervention à jour, ou vide si l'action était déjà reçue et que l'intervention n'est plus la sienne */
    @Transactional
    public Optional<Intervention> agir(long technicienId, long rendezVousId, Action action) {
        Instant maintenant = horloge.instant();
        Instant faiteLe = action.faiteLe() == null || action.faiteLe().isAfter(maintenant) ? maintenant : action.faiteLe();
        if (dejaRecue(technicienId, rendezVousId, action)) {
            return trouver(technicienId, rendezVousId).map(c -> lire(c.rendezVousId()));
        }
        Cible cible = trouver(technicienId, rendezVousId)
                .orElseThrow(() -> new RessourceIntrouvableException("Intervention", rendezVousId));
        // la clé est posée avant l'effet : un envoi simultané de la même action attend ici puis ne fait rien
        int posee = jdbc.sql("""
                        insert into action_technicien (cle, technicien_id, rendez_vous_id, type, faite_le, recue_le)
                        values (:cle, :t, :r, :type, :faite, :recue) on conflict (cle) do nothing
                        """)
                .param("cle", action.cle()).param("t", technicienId).param("r", rendezVousId).param("type", action.type().name())
                .param("faite", utc(faiteLe)).param("recue", utc(maintenant)).update();
        if (posee == 0) {
            return Optional.of(lire(rendezVousId));
        }
        switch (action.type()) {
            case EN_ROUTE -> partir(technicienId, cible, faiteLe);
            case ARRIVE -> arriver(technicienId, cible, faiteLe);
            case TERMINER -> terminer(technicienId, cible, action, faiteLe);
            case IMPOSSIBLE -> renoncer(technicienId, cible, action.motif());
        }
        return Optional.of(lire(rendezVousId));
    }

    private boolean dejaRecue(long technicienId, long rendezVousId, Action action) {
        record Recue(long technicien, long rendezVous, String type) {
        }
        Optional<Recue> recue = jdbc.sql("select technicien_id, rendez_vous_id, type from action_technicien where cle = :c")
                .param("c", action.cle()).query((rs, i) -> new Recue(rs.getLong(1), rs.getLong(2), rs.getString(3))).optional();
        if (recue.isPresent() && !recue.get().equals(new Recue(technicienId, rendezVousId, action.type().name()))) {
            throw new ConflitException("CLE_REUTILISEE", "Cette clé a déjà servi à une autre action.");
        }
        return recue.isPresent();
    }

    /** L'intervention du technicien, verrouillée jusqu'à la fin de la transaction. */
    private Optional<Cible> trouver(long technicienId, long rendezVousId) {
        return jdbc.sql("""
                        select r.id, r.commande_id, r.date_rdv from rendez_vous r
                         where r.id = :r and r.technicien_id = :t and r.statut = 'PREVU' for update
                        """)
                .param("r", rendezVousId).param("t", technicienId)
                .query((rs, i) -> new Cible(rs.getLong(1), rs.getLong(2), rs.getDate(3).toLocalDate(), null))
                .optional()
                .map(c -> new Cible(c.rendezVousId(), c.commandeId(), c.date(),
                        jdbc.sql("select etape from intervention where rendez_vous_id = :r").param("r", rendezVousId)
                                .query(String.class).optional().orElse(null)));
    }

    private void partir(long technicienId, Cible cible, Instant faiteLe) {
        refuserSiImpossible(cible);
        if (cible.etape() != null) {
            return;
        }
        exigerLeJourVenu(cible);
        Commande commande = commandeDepot.findById(cible.commandeId()).orElseThrow();
        if (!confirmee(commande.getStatut())) {
            throw new ConflitException("COMMANDE_NON_CONFIRMEE",
                    "Cette commande n'est pas encore confirmée : appelez le service client avant de partir.");
        }
        jdbc.sql("insert into intervention (rendez_vous_id, technicien_id, etape, en_route_le) values (:r, :t, 'EN_ROUTE', :d)")
                .param("r", cible.rendezVousId()).param("t", technicienId).param("d", utc(faiteLe)).update();
        long demandeSav = jdbc.sql("update demande_sav set statut = 'EN_COURS', date_modification = :d, version = version + 1 where id = (select demande_sav_id from rendez_vous where id = :r) and statut = 'PLANIFIEE'")
                .param("d", utc(faiteLe)).param("r", cible.rendezVousId()).update();
        if (demandeSav > 0) {
            evenements.publishEvent(new sn.boutique.apresvente.service.StatutSavChange(
                    jdbc.sql("select demande_sav_id from rendez_vous where id = :r").param("r", cible.rendezVousId()).query(Long.class).single(),
                    sn.boutique.apresvente.modele.StatutSav.EN_COURS));
        } else if (Duration.between(faiteLe, horloge.instant()).compareTo(FRAICHEUR_EN_ROUTE) <= 0
                && jdbc.sql("select demande_sav_id is null from rendez_vous where id = :r").param("r", cible.rendezVousId()).query(Boolean.class).single()) {
            evenements.publishEvent(new TechnicienEnRoute(cible.commandeId(), technicienId));
        }
    }

    private void arriver(long technicienId, Cible cible, Instant faiteLe) {
        refuserSiImpossible(cible);
        if ("SUR_PLACE".equals(cible.etape()) || "TERMINEE".equals(cible.etape())) {
            return;
        }
        exigerLeJourVenu(cible);
        jdbc.sql("""
                        insert into intervention (rendez_vous_id, technicien_id, etape, arrive_le) values (:r, :t, 'SUR_PLACE', :d)
                        on conflict (rendez_vous_id) do update set etape = 'SUR_PLACE', arrive_le = excluded.arrive_le
                        """)
                .param("r", cible.rendezVousId()).param("t", technicienId).param("d", utc(faiteLe)).update();
    }

    private void renoncer(long technicienId, Cible cible, String motif) {
        if ("TERMINEE".equals(cible.etape())) {
            throw new ConflitException("DEJA_TERMINEE", "Cette intervention est déjà terminée.");
        }
        if (motif == null || motif.isBlank()) {
            throw new RegleMetierException("MOTIF_REQUIS", "Indiquez pourquoi l'intervention n'a pas pu se faire.");
        }
        jdbc.sql("""
                        insert into intervention (rendez_vous_id, technicien_id, etape, motif) values (:r, :t, 'IMPOSSIBLE', :m)
                        on conflict (rendez_vous_id) do update set etape = 'IMPOSSIBLE', motif = excluded.motif
                        """)
                .param("r", cible.rendezVousId()).param("t", technicienId).param("m", motif.strip()).update();
        jdbc.sql("update rendez_vous set a_appeler = 'IMPOSSIBLE' where id = :r").param("r", cible.rendezVousId()).update();
    }

    private void terminer(long technicienId, Cible cible, Action action, Instant faiteLe) {
        refuserSiImpossible(cible);
        if ("TERMINEE".equals(cible.etape())) {
            throw new ConflitException("DEJA_TERMINEE", "Cette intervention est déjà terminée.");
        }
        exigerLeJourVenu(cible);
        boolean sav = jdbc.sql("select type = 'SAV' from rendez_vous where id = :r").param("r", cible.rendezVousId()).query(Boolean.class).single();
        if (!Boolean.TRUE.equals(action.atteste()) || action.signataire() == null || action.signataire().isBlank()) {
            throw new RegleMetierException("ATTESTATION_REQUISE",
                    "Le client doit donner son nom et attester que l'installation a été faite et fonctionne.");
        }
        if (sav) {
            terminerSav(technicienId, cible, action, faiteLe);
            return;
        }
        String technicien = jdbc.sql("select trim(prenom || ' ' || nom) from utilisateur where id = :i").param("i", technicienId)
                .query(String.class).single();
        String numero = jdbc.sql("select numero from commande where id = :c").param("c", cible.commandeId())
                .query(String.class).single();
        Commande commande = commandeDepot.findByNumeroPourMiseAJour(numero).orElseThrow();
        if (!confirmee(commande.getStatut()) || commande.getStatut() == StatutCommande.ANNULEE
                || commande.getStatut() == StatutCommande.REMBOURSEE) {
            throw new ConflitException("COMMANDE_NON_CONFIRMEE",
                    "Cette commande n'est pas confirmée ou a été annulée : appelez le service client.");
        }

        verifierMoyen(action);

        // L'appareil installé est livré : c'est le même passage que la livraison (facture, encaissement). Une commande
        // déjà livrée garde sa facture, et son achat n'est pas redéclaré à la publicité.
        long aEncaisser = 0;
        boolean surDevis = commande.getModePaiement().parVersements();
        if (surDevis) {
            aEncaisser = soldeDeclare(commande, technicien, action);
        } else if (commande.getStatut() == StatutCommande.LIVREE && action.montantCommande() != null && action.montantCommande() > 0) {
            alertes.signaler("Encaissement à vérifier : commande " + numero,
                    "%s déclare %d FCFA pour la commande %s, déjà livrée avant son passage. Rien n'a été enregistré à ce titre."
                            .formatted(technicien, action.montantCommande(), numero));
        }
        if (commande.getStatut() != StatutCommande.LIVREE) {
            boolean aLaLivraison = commande.getModePaiement() == ModePaiement.A_LA_LIVRAISON;
            encaissement.livrer(numero, technicien, technicienId, aLaLivraison
                    ? new EncaissementService.LivraisonRequete(action.montantCommande(), action.moyen(), action.moyenPrecision(),
                            technicien, action.motifEcart(), action.motifEcartPrecision())
                    : null);
            if (aLaLivraison) {
                aEncaisser = action.montantCommande();
            }
        }
        if (aEncaisser > 0) {
            encaisser(technicienId, cible, "COMMANDE", aEncaisser, action.moyen().name(), faiteLe);
        }
        facturerSupplements(technicienId, cible, commande, action, faiteLe);

        jdbc.sql("""
                        insert into intervention (rendez_vous_id, technicien_id, etape, terminee_le, signataire)
                        values (:r, :t, 'TERMINEE', :d, :s)
                        on conflict (rendez_vous_id) do update set etape = 'TERMINEE', terminee_le = excluded.terminee_le,
                            signataire = excluded.signataire, motif = null
                        """)
                .param("r", cible.rendezVousId()).param("t", technicienId).param("d", utc(faiteLe))
                .param("s", action.signataire().strip()).update();
        jdbc.sql("update rendez_vous set a_appeler = null where id = :r").param("r", cible.rendezVousId()).update();
        evenements.publishEvent(new InterventionTerminee(cible.rendezVousId(), cible.commandeId(), technicienId));
    }

    /** Après-vente : le client atteste, la demande est résolue ; hors garantie, le technicien encaisse l'intervention. */
    private void terminerSav(long technicienId, Cible cible, Action action, Instant faiteLe) {
        var demande = jdbc.sql("select s.id, s.payante from demande_sav s join rendez_vous r on r.demande_sav_id = s.id where r.id = :r")
                .param("r", cible.rendezVousId()).query((rs, i) -> new Object[]{rs.getLong(1), rs.getBoolean(2)}).single();
        long recu = action.montantCommande() == null ? 0 : action.montantCommande();
        if (!(Boolean) demande[1] && recu > 0) {
            throw new RegleMetierException("SAV_SOUS_GARANTIE", "Cette intervention est couverte par la garantie : rien à encaisser.");
        }
        if (recu > 0 && action.moyen() == null) {
            throw new RegleMetierException("MOYEN_REQUIS", "Indiquez le moyen de paiement de l'encaissement.");
        }
        verifierMoyen(action);
        if (recu > 0) {
            encaisser(technicienId, cible, "SAV", recu, action.moyen().name(), faiteLe);
        }
        jdbc.sql("""
                        insert into intervention (rendez_vous_id, technicien_id, etape, terminee_le, signataire)
                        values (:r, :t, 'TERMINEE', :d, :s)
                        on conflict (rendez_vous_id) do update set etape = 'TERMINEE', terminee_le = excluded.terminee_le,
                            signataire = excluded.signataire, motif = null
                        """)
                .param("r", cible.rendezVousId()).param("t", technicienId).param("d", utc(faiteLe))
                .param("s", action.signataire().strip()).update();
        jdbc.sql("update demande_sav set statut = 'RESOLUE', derniere_activite = :d, date_modification = :d, version = version + 1 where id = :s")
                .param("d", utc(faiteLe)).param("s", demande[0]).update();
        evenements.publishEvent(new sn.boutique.apresvente.service.StatutSavChange((Long) demande[0], sn.boutique.apresvente.modele.StatutSav.RESOLUE));
    }

    /** Devis : le technicien encaisse tout ou partie du reste dû ; ce qui manque est signalé à l'équipe. */
    private long soldeDeclare(Commande commande, String technicien, Action action) {
        long reste = reglements.resteDu(commande.getId());
        long recu = action.montantCommande() == null ? 0 : action.montantCommande();
        if (recu < 0 || recu > reste) {
            throw new RegleMetierException("MONTANT_SUPERIEUR_AU_TOTAL",
                    "Le montant dépasse le reste à payer (%d FCFA).".formatted(reste));
        }
        if (recu > 0 && action.moyen() == null) {
            throw new RegleMetierException("ENCAISSEMENT_REQUIS", "Indiquez le moyen de paiement.");
        }
        if (recu < reste) {
            alertes.signaler("Solde à réclamer : commande " + commande.getNumero(),
                    "Pose terminée par %s : %d FCFA encaissés sur %d FCFA dus.".formatted(technicien, recu, reste));
        }
        return recu;
    }

    /**
     * Sur place : espèces, ou paiement mobile sur un numéro marchand de la boutique. Jamais « autre » : ce serait
     * accepter un versement sur un compte personnel.
     */
    private void verifierMoyen(Action action) {
        long recu = (action.montantCommande() == null ? 0 : action.montantCommande())
                + (action.montantSupplements() == null ? 0 : action.montantSupplements());
        if (recu == 0 || action.moyen() == null || action.moyen() == MoyenEncaissement.ESPECES) {
            return;
        }
        if (action.moyen() == MoyenEncaissement.AUTRE) {
            throw new RegleMetierException("MOYEN_NON_AUTORISE",
                    "Sur place, seuls les espèces, Wave et Orange Money (numéro de la boutique) sont acceptés.");
        }
        ParametresSite site = parametres.lire();
        String marchand = action.moyen() == MoyenEncaissement.WAVE_LIVREUR ? site.getNumeroMarchandWave()
                : site.getNumeroMarchandOrangeMoney();
        if (marchand == null) {
            throw new RegleMetierException("NUMERO_MARCHAND_ABSENT",
                    "La boutique n'a pas de numéro marchand pour ce moyen : encaissez en espèces.");
        }
    }

    /** Suppléments constatés sur place : lignes de la commande, facture complémentaire, encaissement. */
    private void facturerSupplements(long technicienId, Cible cible, Commande commande, Action action, Instant faiteLe) {
        Map<Long, Integer> quantites = new LinkedHashMap<>();
        if (action.supplements() != null) {
            for (SupplementSaisi s : action.supplements()) {
                quantites.merge(s.supplementId(), s.quantite(), Integer::sum);
            }
        }
        long recu = action.montantSupplements() == null ? 0 : action.montantSupplements();
        if (quantites.isEmpty()) {
            if (recu > 0) {
                throw new RegleMetierException("SUPPLEMENTS_ABSENTS", "Aucun supplément n'est saisi : rien à encaisser à ce titre.");
            }
            return;
        }
        // Prix du catalogue, jamais ceux du téléphone
        ParametresSite site = parametres.lire();
        int tauxBp = site.getFactureRegimeTva() == RegimeTva.ASSUJETTI ? site.getFactureTauxTvaBp() : 0;
        List<LigneCommande> lignes = new ArrayList<>();
        quantites.forEach((id, quantite) -> {
            Supplement s = supplements.findById(id).orElseThrow(() -> new RessourceIntrouvableException("Supplément", id));
            LigneCommande ligne = commande.ajouterLigneService(TypeLigneCommande.SUPPLEMENT, null, s.getCode(), s.getNom(),
                    s.getPrix(), quantite);
            ligne.setSupplement(s);
            ligne.figerTauxTva(tauxBp);
            lignes.add(ligne);
        });
        long total = lignes.stream().mapToLong(LigneCommande::getTotalLigne).sum();
        if (recu > total) {
            throw new RegleMetierException("MONTANT_SUPERIEUR_AU_TOTAL",
                    "Le montant encaissé pour les suppléments (%d FCFA) dépasse leur total (%d FCFA).".formatted(recu, total));
        }
        if (recu > 0 && action.moyen() == null) {
            throw new RegleMetierException("ENCAISSEMENT_REQUIS", "Indiquez le moyen de paiement.");
        }
        if (recu < total && (action.motifEcart() == null)) {
            throw new RegleMetierException("MOTIF_ECART_REQUIS",
                    "Les suppléments ne sont pas entièrement encaissés : indiquez le motif.");
        }
        commande.recalculerTotaux();
        commandeDepot.saveAndFlush(commande);
        var facture = emission.emettreComplementaire(commande, lignes,
                recu > 0 ? action.moyen().libelle() : null);
        if (recu > 0) {
            encaisser(technicienId, cible, "SUPPLEMENTS", recu, action.moyen().name(), faiteLe);
        }
        if (recu < total) {
            alertes.signaler("Suppléments non entièrement encaissés : commande " + commande.getNumero(),
                    "Facture complémentaire %s de %d FCFA, encaissé %d FCFA (motif : %s). Le solde est à réclamer au client."
                            .formatted(facture.numero(), total, recu, action.motifEcart()));
        }
    }

    private void encaisser(long technicienId, Cible cible, String nature, long montant, String moyen, Instant date) {
        jdbc.sql("""
                        insert into encaissement_technicien (technicien_id, commande_id, rendez_vous_id, nature, montant, moyen,
                            date_encaissement)
                        values (:t, :c, :r, :n, :m, :moyen, :d)
                        """)
                .param("t", technicienId).param("c", cible.commandeId()).param("r", cible.rendezVousId()).param("n", nature)
                .param("m", montant).param("moyen", moyen).param("d", utc(date)).update();
    }

    private void refuserSiImpossible(Cible cible) {
        if ("IMPOSSIBLE".equals(cible.etape())) {
            throw new ConflitException("INTERVENTION_IMPOSSIBLE",
                    "Cette intervention a été signalée impossible : le service client doit fixer une nouvelle date.");
        }
    }

    private void exigerLeJourVenu(Cible cible) {
        if (cible.date().isAfter(aujourdhui())) {
            throw new ConflitException("INTERVENTION_A_VENIR", "Cette intervention n'est pas prévue pour aujourd'hui.");
        }
    }

    private LocalDate aujourdhui() {
        return LocalDate.ofInstant(horloge.instant(), Creneau.DAKAR);
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
