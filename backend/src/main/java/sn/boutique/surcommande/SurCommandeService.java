package sn.boutique.surcommande;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.commande.depot.CommandeDepot;
import sn.boutique.commande.modele.Commande;
import sn.boutique.commande.modele.EtapeSurCommande;
import sn.boutique.commande.modele.LigneCommande;
import sn.boutique.commande.modele.MotifAnnulation;
import sn.boutique.commande.modele.StatutCommande;
import sn.boutique.commande.service.GestionCommandeService;
import sn.boutique.echeancier.EcheancierService;
import sn.boutique.echeancier.LienEcheancier;
import sn.boutique.echeancier.RetardsEcheancier;
import sn.boutique.installation.service.DisponibiliteService;
import sn.boutique.installation.service.LivraisonPrevueService;
import sn.boutique.installation.service.RendezVousService;
import sn.boutique.noyau.alerte.AlerteAdminService;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;
import sn.boutique.noyau.format.FormatFcfa;
import sn.boutique.stock.service.StockService;

/**
 * Parcours d'une commande sur commande, après sa création sans paiement (C2) :
 * <ol>
 *   <li>l'équipe vérifie chez le fournisseur, puis <strong>demande l'acompte</strong> (ou le paiement complet) : une
 *       date limite est fixée, et l'annulation automatique n'arrive qu'un délai plus tard (24 h par défaut) ;</li>
 *   <li>« Paiement à vérifier » (équipe) ou « J'ai payé » (client) suspend l'annulation : jamais d'annulation d'une
 *       commande que le client a peut-être payée ;</li>
 *   <li>le premier versement confirme la commande (échéancier) ; la date de livraison promise est le jour du versement
 *       plus le délai le plus long, reportée au jour de livraison suivant ;</li>
 *   <li>l'appareil arrivé, son stock est réservé ; un retard du fournisseur se dit au client par une nouvelle date, et
 *       le client peut alors demander l'annulation et le remboursement de ce qu'il a versé.</li>
 * </ol>
 * Un paiement arrivé après une annulation n'est jamais perdu : l'équipe est prévenue et choisit de rouvrir la commande
 * (si le stock le permet) ou de rembourser.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SurCommandeService {

    public static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");
    public static final String AUTEUR_CLIENT = "CLIENT";

    private final JdbcClient jdbc;
    private final CommandeDepot commandeDepot;
    private final RegleSurCommande regle;
    private final GestionCommandeService gestion;
    private final StockService stock;
    private final EcheancierService echeancier;
    private final RetardsEcheancier retards;
    private final RendezVousService rendezVous;
    private final LivraisonPrevueService livraisonPrevue;
    private final DisponibiliteService disponibilites;
    private final LienEcheancier liensVersements;
    private final AlerteAdminService alertes;
    private final JournalAdministration journal;
    private final ApplicationEventPublisher evenements;
    private final Clock horloge;

    // ------------------------------------------------------------------ événements (notifications après commit)

    /** L'équipe a vérifié : l'acompte (ou le paiement complet) est demandé au client. */
    public record AcompteDemande(long commandeId) {
    }

    /** La date limite de l'acompte est passée sans versement : client et équipe prévenus. */
    public record LimiteDepassee(long commandeId) {
    }

    /** Tous les appareils attendus sont arrivés et réservés : le client peut choisir sa date. */
    public record AppareilsArrives(long commandeId) {
    }

    // ------------------------------------------------------------------ état

    /** Une ligne sur commande, telle que l'équipe la suit. */
    public record LigneSurCommande(long ligneId, String sku, String nom, int quantite, int delaiJours, boolean enAttente) {
    }

    /**
     * Ce que l'équipe voit (fiche de la commande) ; le client en reçoit une partie ({@link Suivi}).
     *
     * @param premierVersement acompte (ou paiement complet) à verser
     * @param datePromise      jour du premier versement + délai, reporté au jour de livraison suivant (null avant)
     * @param dateLivraison    date prévue aujourd'hui (fixée par l'équipe, sinon la date promise)
     */
    public record Etat(String numero, String statut, String etape, boolean paiementComplet, long total,
                       long premierVersement, long verse, Instant verifieeLe, Instant acompteDemandeLe,
                       Instant acompteLimiteLe, Instant expireLe, Instant paiementAVerifierLe, String paiementAVerifierPar,
                       String paiementDeclareReference, Instant annulationDemandeeLe, int delaiJours,
                       boolean attendAppareil, LocalDate datePromise, LocalDate dateLivraison,
                       boolean peutDemanderAnnulation, String numeroWave, String numeroOrangeMoney,
                       boolean paiementEnLigne, List<LigneSurCommande> lignes, String messageAcompte) {
    }

    /** Partie de l'état montrée au client sur sa page de suivi (aucune donnée de l'équipe). */
    public record Suivi(String etape, boolean paiementComplet, long premierVersement, Instant acompteLimiteLe,
                        int delaiJours, boolean paiementDeclare, boolean attendAppareil, LocalDate datePromise,
                        boolean peutDemanderAnnulation, boolean annulationDemandee, String numeroWave,
                        String numeroOrangeMoney, boolean paiementEnLigne, String lienVersements) {
    }

    @Transactional(readOnly = true)
    public Etat etat(String numero) {
        return etat(commandeDepot.findByNumero(numero)
                .filter(Commande::estSurCommande)
                .orElseThrow(() -> new RessourceIntrouvableException("Commande sur commande", numero)));
    }

    Etat etat(Commande c) {
        RegleSurCommande.Reglage r = regle.lire();
        List<LigneSurCommande> lignes = c.lignesProduit().stream().filter(LigneCommande::isSurCommande)
                .map(l -> new LigneSurCommande(l.getId(), l.getSku(), l.getNomProduit() + " " + l.getLibelleVariante(),
                        l.getQuantite(), l.getDelaiSurCommandeJours(), l.isStockAReserver()))
                .toList();
        Optional<LocalDate> promise = datePromise(c);
        LocalDate prevue = livraisonPrevue.lire(c.getId()).map(LivraisonPrevueService.Livraison::date).orElse(null);
        return new Etat(c.getNumero(), c.getStatut().name(), c.getSurCommandeEtape().name(),
                c.isSurCommandePaiementComplet(), c.getTotal(), premierVersement(c), echeancier.verse(c.getId()),
                c.getSurCommandeVerifieeLe(), c.getAcompteDemandeLe(), c.getAcompteLimiteLe(), c.getExpireLe(),
                c.getPaiementAVerifierLe(), c.getPaiementAVerifierPar(), c.getPaiementDeclareReference(),
                c.getAnnulationDemandeeLe(), delaiJours(c), c.stockAReserver(), promise.orElse(null), prevue,
                peutDemanderAnnulation(c, promise.orElse(null), prevue), r.numeroWave(), r.numeroOrangeMoney(),
                r.paiementEnLigne(), lignes,
                // Le même texte que le message envoyé, pour le bouton WhatsApp de l'équipe
                c.getSurCommandeEtape() == EtapeSurCommande.ACOMPTE_DEMANDE && c.getAcompteLimiteLe() != null
                        ? NotificationsSurCommande.texteDemande(c.getNumero(), premierVersement(c),
                        c.isSurCommandePaiementComplet(), c.getAcompteLimiteLe(), delaiJours(c), r.numeroWave(),
                        r.numeroOrangeMoney(), r.paiementEnLigne())
                        : null);
    }

    /** Partie client de l'état ; vide si la commande n'est pas sur commande. */
    @Transactional(readOnly = true)
    public Optional<Suivi> suivi(long commandeId) {
        Commande c = commandeDepot.findById(commandeId).orElse(null);
        if (c == null || !c.estSurCommande()) {
            return Optional.empty();
        }
        Etat e = etat(c);
        boolean annulee = c.getStatut() == StatutCommande.ANNULEE || c.getStatut() == StatutCommande.REMBOURSEE;
        return Optional.of(new Suivi(e.etape(), e.paiementComplet(), e.premierVersement(), e.acompteLimiteLe(),
                e.delaiJours(), e.paiementDeclareReference() != null, e.attendAppareil(), e.datePromise(),
                e.peutDemanderAnnulation(), e.annulationDemandeeLe() != null,
                annulee ? null : e.numeroWave(), annulee ? null : e.numeroOrangeMoney(), !annulee && e.paiementEnLigne(),
                annulee ? null : liensVersements.url(c.getId())));
    }

    // ------------------------------------------------------------------ actions de l'équipe

    /**
     * Prix et disponibilité confirmés chez le fournisseur : l'acompte est demandé. La date limite est fixée
     * ({@code sur_commande_delai_acompte_heures}) ; l'annulation automatique n'arrive qu'après le délai d'annulation
     * ({@code sur_commande_delai_annulation_heures}), pour laisser au client et à l'équipe le temps de signaler un
     * paiement. Le prix payé reste celui de la commande (une hausse du fournisseur ne le change pas).
     */
    @Transactional
    public Etat demanderAcompte(String numero, String auteur) {
        Commande c = verrouiller(numero);
        exigerEnAttente(c, EtapeSurCommande.A_VERIFIER);
        RegleSurCommande.Reglage r = regle.lire();
        Instant maintenant = horloge.instant();
        Instant limite = maintenant.plus(Duration.ofHours(r.delaiAcompteHeures()));
        c.setSurCommandeVerifieeLe(maintenant);
        c.setAcompteDemandeLe(maintenant);
        c.setAcompteLimiteLe(limite);
        c.setExpireLe(limite.plus(Duration.ofHours(r.delaiAnnulationHeures())));
        c.setSurCommandeEtape(EtapeSurCommande.ACOMPTE_DEMANDE);
        journal.enregistrer("SUR_COMMANDE_ACOMPTE_DEMANDE", "Commande", numero, null,
                Map.of("limite", limite.toString(), "montant", premierVersement(c)));
        evenements.publishEvent(new AcompteDemande(c.getId()));
        log.info("Commande {} vérifiée chez le fournisseur par {} : acompte demandé", numero, auteur);
        return etat(c);
    }

    /**
     * Le fournisseur n'a pas l'appareil, ou à un autre prix : la commande est annulée (rien n'a été payé) et le client
     * est invité à demander un devis.
     */
    @Transactional
    public void annulerIndisponible(String numero, String precision, String auteur) {
        Commande c = verrouiller(numero);
        if (c.getStatut() != StatutCommande.EN_ATTENTE_PAIEMENT
                || c.getSurCommandeEtape() == EtapeSurCommande.ACOMPTE_RECU) {
            throw new ConflitException("ETAPE_INVALIDE",
                    "Un versement est déjà reçu : utilisez « Annuler et rembourser ».");
        }
        if (echeancier.verse(c.getId()) > 0) {
            throw new ConflitException("VERSEMENT_RECU", "Un versement est déjà reçu : utilisez « Annuler et rembourser ».");
        }
        String texte = precision == null || precision.isBlank() ? "Indisponible chez notre fournisseur" : precision.strip();
        gestion.annulerVerrouillee(c, auteur, MotifAnnulation.RUPTURE, texte);
        jdbc.sql("update echeance_commande set statut = 'ANNULEE' where commande_id = :c and statut = 'A_PAYER'")
                .param("c", c.getId()).update();
        journal.enregistrer("SUR_COMMANDE_ANNULEE", "Commande", numero, null, Map.of("motif", texte));
    }

    /**
     * L'équipe attend la confirmation d'un paiement (Wave, Orange Money) : l'annulation automatique est suspendue
     * jusqu'à sa décision.
     */
    @Transactional
    public Etat marquerPaiementAVerifier(String numero, String auteur) {
        Commande c = verrouiller(numero);
        exigerEnAttente(c, EtapeSurCommande.ACOMPTE_DEMANDE);
        suspendre(c, auteur);
        journal.enregistrer("SUR_COMMANDE_PAIEMENT_A_VERIFIER", "Commande", numero, null, null);
        return etat(c);
    }

    /** Les appareils attendus sont arrivés : leur stock est réservé. La date d'installation peut alors se choisir. */
    @Transactional
    public Etat reserverArrivee(String numero, String auteur) {
        Commande c = verrouiller(numero);
        if (c.getStatut() == StatutCommande.ANNULEE || c.getStatut() == StatutCommande.REMBOURSEE) {
            throw new ConflitException("STATUT_INVALIDE", "Cette commande est annulée.");
        }
        if (!c.stockAReserver()) {
            throw new ConflitException("RIEN_A_RESERVER", "Aucun appareil n'attend son stock sur cette commande.");
        }
        stock.reserverLesManquants(c);
        journal.enregistrer("SUR_COMMANDE_ARRIVEE", "Commande", numero, null, null);
        if (!c.stockAReserver()) {
            evenements.publishEvent(new AppareilsArrives(c.getId()));
        }
        log.info("Commande {} : appareils arrivés et réservés par {}", numero, auteur);
        return etat(c);
    }

    /**
     * Paiement reçu après l'annulation : la commande est rouverte si le stock des articles en stock le permet encore.
     * Un versement en ligne mis « à rembourser » par la réception du paiement est alors appliqué à l'échéance ; un
     * versement Wave ou Orange Money s'enregistre ensuite, comme d'habitude. Sinon : rembourser.
     */
    @Transactional
    public Etat rouvrir(String numero, String auteur) {
        Commande c = verrouiller(numero);
        if (c.getStatut() != StatutCommande.ANNULEE) {
            throw new ConflitException("STATUT_INVALIDE", "Seule une commande annulée se rouvre.");
        }
        try {
            stock.reserverSaufSurCommande(c);
        } catch (sn.boutique.noyau.erreur.StockInsuffisantException e) {
            throw new ConflitException("REOUVERTURE_IMPOSSIBLE",
                    "Un article en stock de cette commande n'est plus disponible : remboursez le client.");
        }
        rendezVous.reprendre(c.getId());
        c.changerStatut(StatutCommande.EN_ATTENTE_PAIEMENT, auteur, "Paiement reçu après l'annulation : commande rouverte");
        c.setMotifAnnulation(null);
        c.setPrecisionAnnulation(null);
        c.setSurCommandeEtape(EtapeSurCommande.ACOMPTE_DEMANDE);
        suspendre(c, auteur);
        jdbc.sql("update echeance_commande set statut = 'A_PAYER' where commande_id = :c and statut = 'ANNULEE'")
                .param("c", c.getId()).update();
        // Versements en ligne arrivés pendant l'annulation : appliqués à leur échéance
        List<PaiementTardif> tardifs = jdbc.sql("""
                        select id, echeance_id, reference_externe from paiement
                         where commande_id = :c and statut = 'A_REMBOURSER' and echeance_id is not null order by id
                        """)
                .param("c", c.getId())
                .query((rs, i) -> new PaiementTardif(rs.getLong(1), rs.getLong(2), rs.getString(3))).list();
        for (PaiementTardif p : tardifs) {
            if (echeancier.enregistrerEnLigne(c, p.echeanceId(), p.reference())) {
                jdbc.sql("update paiement set statut = 'REUSSI' where id = :p").param("p", p.id()).update();
            }
        }
        journal.enregistrer("SUR_COMMANDE_ROUVERTE", "Commande", numero, null, Map.of("paiementsAppliques", tardifs.size()));
        return etat(c);
    }

    private record PaiementTardif(long id, long echeanceId, String reference) {
    }

    /**
     * Annulation après un versement (retard du fournisseur, demande du client) : tout ce qui a été versé est rendu,
     * sans frais de dossier. Le remboursement s'inscrit dans la liste « Remboursements » de l'échéancier.
     */
    @Transactional
    public RetardsEcheancier.Remboursement annulerEtRembourser(String numero, String motif, String auteur) {
        verrouiller(numero);
        if (motif == null || motif.isBlank()) {
            throw new RegleMetierException("MOTIF_REQUIS", "Indiquez le motif de l'annulation.");
        }
        return retards.annulerEtRembourser(numero, motif.strip(), auteur, 0, "Sur commande : ");
    }

    // ------------------------------------------------------------------ actions du client (page de suivi)

    /**
     * « J'ai payé » : le client indique la référence de son paiement Wave ou Orange Money. L'annulation automatique est
     * suspendue et l'équipe prévenue ; elle enregistre le versement après vérification.
     */
    @Transactional
    public void declarerPaiement(Commande commande, String reference) {
        String ref = reference == null ? "" : reference.strip();
        if (ref.isEmpty() || ref.length() > 80) {
            throw new RegleMetierException("REFERENCE_REQUISE",
                    "Indiquez la référence de votre paiement (80 caractères au plus).");
        }
        Commande c = verrouiller(commande.getNumero());
        exigerEnAttente(c, EtapeSurCommande.ACOMPTE_DEMANDE);
        c.setPaiementDeclareReference(ref);
        suspendre(c, AUTEUR_CLIENT);
        alertes.signaler("Paiement déclaré par le client : commande " + c.getNumero(),
                "Le client de la commande %s dit avoir versé %s (référence %s). Vérifiez la réception, puis enregistrez le versement. "
                        .formatted(c.getNumero(), FormatFcfa.formater(premierVersement(c)), ref)
                        + "La commande ne sera pas annulée automatiquement.");
        journal.enregistrer("SUR_COMMANDE_PAIEMENT_DECLARE", "Commande", c.getNumero(), null, Map.of("reference", ref));
    }

    /** Après l'annonce d'une nouvelle date (retard du fournisseur) : le client demande l'annulation et le remboursement. */
    @Transactional
    public void demanderAnnulation(Commande commande) {
        Commande c = verrouiller(commande.getNumero());
        Optional<LocalDate> promise = datePromise(c);
        LocalDate prevue = livraisonPrevue.lire(c.getId()).map(LivraisonPrevueService.Livraison::date).orElse(null);
        if (!peutDemanderAnnulation(c, promise.orElse(null), prevue)) {
            throw new ConflitException("ANNULATION_NON_PROPOSEE",
                    "L'annulation en ligne n'est proposée qu'après un report de la date de livraison : contactez-nous.");
        }
        if (c.getAnnulationDemandeeLe() != null) {
            return;
        }
        c.setAnnulationDemandeeLe(horloge.instant());
        alertes.signaler("Demande d'annulation : commande " + c.getNumero(),
                "Après le report de la livraison au %s, le client de la commande %s demande l'annulation et le remboursement de %s. "
                        .formatted(prevue, c.getNumero(), FormatFcfa.formater(echeancier.verse(c.getId())))
                        + "Utilisez « Annuler et rembourser » sur la commande.");
        journal.enregistrer("SUR_COMMANDE_ANNULATION_DEMANDEE", "Commande", c.getNumero(), null, null);
    }

    // ------------------------------------------------------------------ règles

    /**
     * Date promise : jour (à Dakar) du premier versement plus le délai le plus long, en jours calendaires ; un jour sans
     * livraison passe au jour de livraison suivant. Vide avant le premier versement.
     */
    public Optional<LocalDate> datePromise(Commande c) {
        int delai = delaiJours(c);
        if (delai <= 0) {
            return Optional.empty();
        }
        return jdbc.sql("""
                        select min(h.date_creation) from historique_statut_commande h
                         where h.commande_id = :c and h.nouveau_statut = 'CONFIRMEE'
                        """)
                .param("c", c.getId()).query(OffsetDateTime.class).optional()
                .map(d -> disponibilites.livraisonEstimee(d.toInstant().atZone(DAKAR).toLocalDate().plusDays(delai), 0));
    }

    /** Proposée quand la livraison prévue est postérieure à la date promise et qu'un appareil n'est pas encore arrivé. */
    private static boolean peutDemanderAnnulation(Commande c, LocalDate promise, LocalDate prevue) {
        return c.getStatut() == StatutCommande.CONFIRMEE && c.getSurCommandeEtape() == EtapeSurCommande.ACOMPTE_RECU
                && c.stockAReserver() && promise != null && prevue != null && prevue.isAfter(promise);
    }

    private static int delaiJours(Commande c) {
        return c.lignesProduit().stream().filter(LigneCommande::isSurCommande)
                .mapToInt(LigneCommande::getDelaiSurCommandeJours).max().orElse(0);
    }

    long premierVersement(Commande c) {
        return jdbc.sql("select montant from echeance_commande where commande_id = :c and rang = 1")
                .param("c", c.getId()).query(Long.class).optional().orElse(c.getTotal());
    }

    /** Annulation automatique suspendue : seule l'équipe décidera. */
    private void suspendre(Commande c, String auteur) {
        if (c.getPaiementAVerifierLe() == null) {
            c.setPaiementAVerifierLe(horloge.instant());
            c.setPaiementAVerifierPar(auteur.length() > 120 ? auteur.substring(0, 120) : auteur);
        }
        c.setExpireLe(null);
    }

    private static void exigerEnAttente(Commande c, EtapeSurCommande etape) {
        if (c.getStatut() != StatutCommande.EN_ATTENTE_PAIEMENT || c.getSurCommandeEtape() != etape) {
            throw new ConflitException("ETAPE_INVALIDE", switch (etape) {
                case A_VERIFIER -> "Cette commande n'est plus en attente de vérification.";
                case ACOMPTE_DEMANDE -> "Cette commande n'attend pas de versement.";
                case ACOMPTE_RECU -> "Cette commande n'a pas encore reçu d'acompte.";
            });
        }
    }

    private Commande verrouiller(String numero) {
        return commandeDepot.findByNumeroPourMiseAJour(numero)
                .filter(Commande::estSurCommande)
                .orElseThrow(() -> new RessourceIntrouvableException("Commande sur commande", numero));
    }

    static OffsetDateTime enUtc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
