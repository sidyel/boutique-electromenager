package sn.boutique.echeancier;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.commande.depot.CommandeDepot;
import sn.boutique.commande.modele.Commande;
import sn.boutique.commande.modele.ModePaiement;
import sn.boutique.commande.modele.StatutCommande;
import sn.boutique.commande.paiement.PaiementService;
import sn.boutique.commande.service.GestionCommandeService;
import sn.boutique.contenu.depot.ParametresSiteDepot;
import sn.boutique.contenu.modele.ParametresSite;
import sn.boutique.echeancier.PlanEcheancier.Versement;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/**
 * Les versements d'une commande : l'échéancier décidé à la commande (acompte + solde, plusieurs fois) et les versements
 * libres d'un devis. Un seul mécanisme : la table {@code echeance_commande}.
 * <p>
 * Un versement n'est jamais confirmé par le navigateur : il est enregistré par l'équipe (virement, mobile money sur le
 * numéro marchand, espèces) ou par la vérification serveur à serveur du prestataire de paiement.
 */
@Service
@RequiredArgsConstructor
public class EcheancierService {

    static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");
    public static final String AUTEUR_SYSTEME = "SYSTEME";

    public enum Moyen {
        ESPECES, VIREMENT, WAVE, ORANGE_MONEY, PAYDUNYA
    }

    /** Un versement tel que le client ou l'équipe le voit. {@code recu} : numéro du reçu, une fois le versement reçu. */
    public record Ligne(long id, int rang, String nature, String libelle, long montant, LocalDate date, String statut,
                        Instant datePaiement, String moyen, String reference, String recu, boolean enRetard) {
    }

    /** Ce que le client doit encore, et où verser quand l'encaissement se fait à la main. */
    public record Etat(String numero, String mode, long total, long verse, long resteDu, List<Ligne> versements, Long prochainId,
                       boolean retardATraiter, String numeroWave, String numeroOrangeMoney, long fraisDossier) {
    }

    /** Un mode proposé au tunnel, avec le détail de chaque versement avant de commander. */
    public record Offre(String mode, int nombre, long total, List<LignePrevue> versements, long fraisDossier) {
    }

    public record LignePrevue(int rang, String libelle, long montant, LocalDate date) {
    }

    /** @param creditPrevu interface seulement : le crédit après livraison n'est pas disponible (juriste, partenaire) */
    public record Propositions(boolean acompteObligatoire, boolean paiementManuel, String numeroWave,
                               String numeroOrangeMoney, List<Offre> offres, boolean creditPrevu) {
    }

    private final JdbcClient jdbc;
    private final CommandeDepot commandeDepot;
    private final ReglageEcheancierService reglages;
    private final ParametresSiteDepot parametresDepot;
    private final PaiementService paiementService;
    private final JournalAdministration journal;
    private final ApplicationEventPublisher evenements;
    private final Clock horloge;

    // ------------------------------------------------------------------ ce qui est proposé

    /**
     * Les modes proposés pour ce montant et ces produits. Sans prestataire de paiement ni numéro marchand, rien : il n'y
     * aurait aucun moyen d'encaisser le premier versement.
     */
    @Transactional(readOnly = true)
    public Propositions proposer(long total, Collection<Long> produitIds) {
        ReglageEcheancierService.Reglages r = reglages.lire();
        ParametresSite site = site();
        boolean enLigne = paiementService.enLigneDisponible();
        boolean manuel = marchand(site) != null;
        if ((!enLigne && !manuel) || !tousEligibles(produitIds)) {
            return new Propositions(false, manuel && !enLigne, null, null, List.of(), false);
        }
        LocalDate aujourdhui = aujourdhui();
        List<Offre> offres = new java.util.ArrayList<>();
        if (r.acompteActif() && total >= 2) {
            offres.add(offre(ModePaiement.ACOMPTE_SOLDE, total, PlanEcheancier.acompteSolde(total, r.acomptePourcent(),
                    aujourdhui), r.fraisDossier()));
        }
        if (r.echelonneActif() && total >= r.echelonneDes()) {
            for (int n = 2; n <= r.echeancesMax(); n++) {
                if ((long) (n - 1) * r.intervalleJours() <= r.delaiMaxJours() && total >= n) {
                    offres.add(offre(ModePaiement.ECHELONNE, total, PlanEcheancier.echelonne(total, n, r.intervalleJours(),
                            aujourdhui), r.fraisDossier()));
                }
            }
        }
        boolean obligatoire = r.acompteActif() && total >= r.acompteObligatoireDes();
        return new Propositions(obligatoire, manuel && !enLigne, enLigne ? null : site.getNumeroMarchandWave(),
                enLigne ? null : site.getNumeroMarchandOrangeMoney(), offres, r.creditPrevu());
    }

    private static Offre offre(ModePaiement mode, long total, List<Versement> versements, long frais) {
        return new Offre(mode.name(), versements.size(), total, versements.stream()
                .map(v -> new LignePrevue(v.rang(), v.libelle(), v.montant(), v.date())).toList(), frais);
    }

    /** Aucun des produits ni de leurs catégories (ni des catégories parentes) n'est exclu du paiement en plusieurs fois. */
    @Transactional(readOnly = true)
    public boolean tousEligibles(Collection<Long> produitIds) {
        if (produitIds.isEmpty()) {
            return false;
        }
        return jdbc.sql("""
                        with recursive ascendance (produit_id, categorie_id, autorise) as (
                            select p.id, c.id, p.paiement_fractionne and c.paiement_fractionne
                              from produit p join categorie c on c.id = p.categorie_id
                             where p.id in (:ids)
                            union all
                            select a.produit_id, parent.id, a.autorise and parent.paiement_fractionne
                              from ascendance a
                              join categorie enfant on enfant.id = a.categorie_id
                              join categorie parent on parent.id = enfant.parent_id
                        )
                        select count(*) from ascendance where not autorise
                        """)
                .param("ids", produitIds).query(Long.class).single() == 0;
    }

    /** Produits d'une commande : les lignes de produit et celles d'un pack. */
    @Transactional(readOnly = true)
    public List<Long> produitsDeLaCommande(long commandeId) {
        return jdbc.sql("""
                        -- type-ligne: tous
                        select distinct v.produit_id from ligne_commande l join variante_produit v on v.id = l.variante_id
                         where l.commande_id = :c and l.variante_id is not null
                        """).param("c", commandeId).query(Long.class).list();
    }

    // ------------------------------------------------------------------ création du plan

    /**
     * Enregistre l'échéancier d'une commande qui vient d'être créée (même transaction). Contrôle les règles : mode actif,
     * produits éligibles, seuils, délai maximal.
     *
     * @param nombre nombre de versements demandés (ignoré pour acompte + solde)
     */
    @Transactional
    public List<Versement> creerPlan(Commande commande, Integer nombre, Collection<Long> produitIds) {
        ModePaiement mode = commande.getModePaiement();
        ReglageEcheancierService.Reglages r = reglages.lire();
        long total = commande.getTotal();
        boolean actif = mode == ModePaiement.ACOMPTE_SOLDE ? r.acompteActif() : r.echelonneActif();
        if (!actif || !tousEligibles(produitIds) || (!paiementService.enLigneDisponible() && marchand(site()) == null)) {
            throw new RegleMetierException("MODE_PAIEMENT_INDISPONIBLE", "Ce mode de paiement n'est pas proposé.");
        }
        List<Versement> plan;
        if (mode == ModePaiement.ACOMPTE_SOLDE) {
            plan = PlanEcheancier.acompteSolde(total, r.acomptePourcent(), aujourdhui());
        } else {
            int n = nombre == null ? 0 : nombre;
            if (total < r.echelonneDes() || n < 2 || n > r.echeancesMax()
                    || (long) (n - 1) * r.intervalleJours() > r.delaiMaxJours()) {
                throw new RegleMetierException("ECHEANCIER_INVALIDE",
                        "Choisissez un nombre de versements proposé (de 2 à %d).".formatted(r.echeancesMax()));
            }
            plan = PlanEcheancier.echelonne(total, n, r.intervalleJours(), aujourdhui());
        }
        for (Versement v : plan) {
            jdbc.sql("""
                            insert into echeance_commande (commande_id, rang, nature, libelle, montant, date_echeance, statut)
                            values (:c, :r, :n, :l, :m, :d, 'A_PAYER')
                            """)
                    .param("c", commande.getId()).param("r", v.rang()).param("n", v.nature().name())
                    .param("l", v.libelle()).param("m", v.montant()).param("d", v.date()).update();
        }
        return plan;
    }

    /**
     * Échéancier d'une commande sur commande (même transaction que sa création) : l'acompte (pourcentage du site,
     * arrondi au franc supérieur) puis le solde exact, ou un seul paiement complet si le client l'a choisi. Pas de date
     * tant que l'équipe n'a pas vérifié chez le fournisseur : la date limite est fixée à la demande d'acompte. Les
     * réglages de l'acompte ordinaire (activation, pourcentage, produits exclus) ne s'appliquent pas ici.
     */
    @Transactional
    public List<Versement> creerPlanSurCommande(Commande commande, int pourcent, boolean paiementComplet) {
        long total = commande.getTotal();
        long acompte = paiementComplet ? total : sn.boutique.surcommande.RegleSurCommande.acompte(total, pourcent);
        List<Versement> plan = new java.util.ArrayList<>();
        plan.add(new Versement(1, PlanEcheancier.Nature.ACOMPTE,
                acompte == total ? "Paiement complet" : "Acompte (%d %%)".formatted(pourcent), acompte, null));
        if (total - acompte > 0) {
            plan.add(new Versement(2, PlanEcheancier.Nature.SOLDE, "Solde à la livraison", total - acompte, null));
        }
        for (Versement v : plan) {
            jdbc.sql("""
                            insert into echeance_commande (commande_id, rang, nature, libelle, montant, date_echeance, statut)
                            values (:c, :r, :n, :l, :m, null, 'A_PAYER')
                            """)
                    .param("c", commande.getId()).param("r", v.rang()).param("n", v.nature().name())
                    .param("l", v.libelle()).param("m", v.montant()).update();
        }
        return List.copyOf(plan);
    }

    // ------------------------------------------------------------------ lecture

    @Transactional(readOnly = true)
    public Etat etat(String numero) {
        Commande commande = commandeDepot.findByNumero(numero)
                .orElseThrow(() -> new RessourceIntrouvableException("Commande", numero));
        return etat(commande);
    }

    @Transactional(readOnly = true)
    public Etat etat(Commande commande) {
        long grace = reglages.lire().joursDeGrace();
        LocalDate aujourdhui = aujourdhui();
        List<Ligne> lignes = jdbc.sql("""
                        select id, rang, nature, libelle, montant, date_echeance, statut, date_paiement, moyen, reference,
                               recu_numero
                          from echeance_commande where commande_id = :c and statut <> 'ANNULEE' order by rang
                        """)
                .param("c", commande.getId())
                .query((rs, i) -> {
                    OffsetDateTime paye = rs.getObject(8, OffsetDateTime.class);
                    java.sql.Date date = rs.getDate(6);
                    LocalDate jour = date == null ? null : date.toLocalDate();
                    boolean retard = "A_PAYER".equals(rs.getString(7)) && jour != null && jour.isBefore(aujourdhui);
                    return new Ligne(rs.getLong(1), rs.getInt(2), rs.getString(3), rs.getString(4), rs.getLong(5), jour,
                            rs.getString(7), paye == null ? null : paye.toInstant(), rs.getString(9), rs.getString(10),
                            rs.getString(11), retard);
                }).list();
        long surPlace = jdbc.sql("""
                        select coalesce(sum(montant), 0) from encaissement_technicien where commande_id = :c and nature = 'COMMANDE'
                        """).param("c", commande.getId()).query(Long.class).single();
        long verse = lignes.stream().filter(l -> "PAYEE".equals(l.statut())).mapToLong(Ligne::montant).sum() + surPlace;
        if (verse >= commande.getTotal()) {
            // le solde a été encaissé sur place par le technicien : il n'y a plus rien à payer en ligne
            lignes = lignes.stream().map(l -> "A_PAYER".equals(l.statut())
                    ? new Ligne(l.id(), l.rang(), l.nature(), l.libelle(), l.montant(), l.date(), "REGLEE_SUR_PLACE",
                            l.datePaiement(), l.moyen(), l.reference(), l.recu(), false) : l).toList();
        }
        Long prochain = lignes.stream().filter(l -> "A_PAYER".equals(l.statut())).map(Ligne::id).findFirst().orElse(null);
        List<Ligne> versements = lignes;
        ParametresSite site = site();
        boolean enLigne = paiementService.enLigneDisponible();
        boolean retard = commande.getRetardDepuis() != null;
        return new Etat(commande.getNumero(), commande.getModePaiement().name(), commande.getTotal(), verse,
                Math.max(0, commande.getTotal() - verse), versements, prochain, retard,
                enLigne ? null : site.getNumeroMarchandWave(), enLigne ? null : site.getNumeroMarchandOrangeMoney(),
                reglages.lire().fraisDossier());
    }

    /** Ce que le client doit encore : le total moins les versements reçus et ce que le technicien a encaissé sur place. */
    @Transactional(readOnly = true)
    public long resteDu(Commande commande) {
        long surPlace = jdbc.sql("select coalesce(sum(montant), 0) from encaissement_technicien where commande_id = :c and nature = 'COMMANDE'")
                .param("c", commande.getId()).query(Long.class).single();
        return Math.max(0, commande.getTotal() - verse(commande.getId()) - surPlace);
    }

    /** Somme des versements reçus pour cette commande. */
    @Transactional(readOnly = true)
    public long verse(long commandeId) {
        return jdbc.sql("select coalesce(sum(montant), 0) from echeance_commande where commande_id = :c and statut = 'PAYEE'")
                .param("c", commandeId).query(Long.class).single();
    }

    // ------------------------------------------------------------------ enregistrement d'un versement

    public record Saisie(long echeanceId, Moyen moyen, String reference) {
    }

    /**
     * Versement d'une échéance prévue, constaté par l'équipe. Le premier versement confirme la commande (achat
     * publicitaire, une seule fois) ; un retard en cours est levé.
     */
    @Transactional
    public Etat enregistrer(String numero, Saisie saisie, Long auteurId, String auteur) {
        Commande commande = verrouiller(numero);
        String reference = saisie.reference() == null || saisie.reference().isBlank() ? null : saisie.reference().strip();
        if (saisie.moyen() != Moyen.ESPECES && reference == null) {
            throw new RegleMetierException("REFERENCE_REQUISE", "Indiquez la référence de la transaction ou du virement.");
        }
        if (saisie.moyen() == Moyen.PAYDUNYA) {
            throw new RegleMetierException("MOYEN_INVALIDE", "Un paiement en ligne se confirme avec le prestataire.");
        }
        long montant = marquerPayee(commande, saisie.echeanceId(), saisie.moyen(), reference, auteurId, auteur);
        journal.enregistrer("VERSEMENT_ECHEANCE", "Commande", numero, null,
                Map.of("echeance", saisie.echeanceId(), "montant", montant, "moyen", saisie.moyen().name()));
        commandeDepot.flush();
        return etat(commande);
    }

    /**
     * Versement d'une échéance confirmé par le prestataire de paiement (vérification serveur à serveur). Appelé avec la
     * commande déjà verrouillée. Idempotent : une échéance déjà payée n'est pas payée deux fois.
     *
     * @return faux si l'échéance était déjà payée
     */
    @Transactional
    public boolean enregistrerEnLigne(Commande commande, long echeanceId, String reference) {
        Boolean deja = jdbc.sql("select statut = 'PAYEE' from echeance_commande where id = :e and commande_id = :c")
                .param("e", echeanceId).param("c", commande.getId()).query(Boolean.class).optional().orElse(null);
        if (deja == null) {
            throw new RessourceIntrouvableException("Échéance", echeanceId);
        }
        if (deja) {
            return false;
        }
        marquerPayee(commande, echeanceId, Moyen.PAYDUNYA, reference, null, "PAIEMENT");
        return true;
    }

    private long marquerPayee(Commande commande, long echeanceId, Moyen moyen, String reference, Long auteurId,
                              String auteur) {
        if (commande.getStatut() == StatutCommande.ANNULEE || commande.getStatut() == StatutCommande.REMBOURSEE) {
            throw new ConflitException("STATUT_INVALIDE", "Cette commande est annulée.");
        }
        Long montant = jdbc.sql("select montant from echeance_commande where id = :e and commande_id = :c and statut = 'A_PAYER'")
                .param("e", echeanceId).param("c", commande.getId()).query(Long.class).optional().orElse(null);
        if (montant == null) {
            throw new ConflitException("ECHEANCE_DEJA_PAYEE", "Cette échéance n'est plus à payer.");
        }
        if (reference != null && jdbc.sql("select count(*) from echeance_commande where commande_id = :c and reference = :r")
                .param("c", commande.getId()).param("r", reference).query(Long.class).single() > 0) {
            throw new ConflitException("REFERENCE_DEJA_SAISIE", "Cette référence est déjà enregistrée sur la commande.");
        }
        Instant maintenant = horloge.instant();
        jdbc.sql("""
                        update echeance_commande set statut = 'PAYEE', date_paiement = :d, moyen = :moyen, reference = :ref,
                               auteur_id = :a, auteur_nom = :nom, recu_numero = :recu
                         where id = :e
                        """)
                .param("d", OffsetDateTime.ofInstant(maintenant, ZoneOffset.UTC)).param("moyen", moyen.name())
                .param("ref", reference).param("a", auteurId).param("nom", auteur).param("recu", nouveauRecu(maintenant))
                .param("e", echeanceId).update();
        apresVersement(commande, auteur, montant);
        return montant;
    }

    /** Ce que change un versement sur la commande : confirmation au premier, fin du retard. */
    private void apresVersement(Commande commande, String auteur, long montant) {
        if (commande.getRetardDepuis() != null) {
            commande.setRetardDepuis(null);
        }
        if (commande.estSurCommande() && commande.getSurCommandeEtape() != sn.boutique.commande.modele.EtapeSurCommande.ACOMPTE_RECU) {
            // Sur commande : la commande au fournisseur peut partir ; la date promise court à partir d'aujourd'hui
            commande.setSurCommandeEtape(sn.boutique.commande.modele.EtapeSurCommande.ACOMPTE_RECU);
        }
        if (commande.getStatut() == StatutCommande.EN_ATTENTE_PAIEMENT
                || commande.getStatut() == StatutCommande.EN_ATTENTE_CONFIRMATION) {
            commande.changerStatut(StatutCommande.CONFIRMEE, auteur, "Premier versement reçu : %d FCFA".formatted(montant));
            commande.setExpireLe(null);
            evenements.publishEvent(new GestionCommandeService.CommandeConfirmee(commande.getId()));
        }
        evenements.publishEvent(new VersementRecu(commande.getId(), montant));
    }

    /** Un versement vient d'être reçu (après le commit : reçu au client, e-mail). */
    public record VersementRecu(long commandeId, long montant) {
    }

    /**
     * Versement libre (devis) : une ligne payée ajoutée à la suite des autres, pour un acompte ou un solde saisi par
     * l'équipe sans échéance prévue.
     */
    @Transactional
    public void ajouterVersementLibre(Commande commande, String nature, long montant, Moyen moyen, String reference,
                                      Long auteurId, String auteur) {
        Instant maintenant = horloge.instant();
        jdbc.sql("""
                        insert into echeance_commande (commande_id, rang, nature, libelle, montant, date_echeance, statut,
                            date_paiement, moyen, reference, auteur_id, auteur_nom, recu_numero)
                        values (:c, coalesce((select max(rang) from echeance_commande where commande_id = :c), 0) + 1,
                                :n, :l, :m, :j, 'PAYEE', :d, :moyen, :ref, :a, :nom, :recu)
                        """)
                .param("c", commande.getId()).param("n", nature).param("l", "ACOMPTE".equals(nature) ? "Acompte" : "Solde")
                .param("m", montant).param("j", maintenant.atZone(DAKAR).toLocalDate())
                .param("d", OffsetDateTime.ofInstant(maintenant, ZoneOffset.UTC)).param("moyen", moyen.name())
                .param("ref", reference).param("a", auteurId).param("nom", auteur).param("recu", nouveauRecu(maintenant))
                .update();
    }

    private String nouveauRecu(Instant maintenant) {
        long valeur = jdbc.sql("select nextval('seq_recu_paiement')").query(Long.class).single();
        return "REC-%d-%06d".formatted(maintenant.atZone(DAKAR).getYear(), valeur);
    }

    // ------------------------------------------------------------------ utilitaires

    private Commande verrouiller(String numero) {
        Commande commande = commandeDepot.findByNumeroPourMiseAJour(numero)
                .orElseThrow(() -> new RessourceIntrouvableException("Commande", numero));
        if (!commande.getModePaiement().avecEcheancier()) {
            throw new ConflitException("COMMANDE_SANS_ECHEANCIER", "Cette commande n'a pas d'échéancier.");
        }
        return commande;
    }

    ParametresSite site() {
        return parametresDepot.findById(ParametresSite.ID_UNIQUE)
                .orElseThrow(() -> new IllegalStateException("Paramètres du site absents"));
    }

    private static String marchand(ParametresSite site) {
        String wave = site.getNumeroMarchandWave();
        String orange = site.getNumeroMarchandOrangeMoney();
        return wave != null && !wave.isBlank() ? wave : orange != null && !orange.isBlank() ? orange : null;
    }

    LocalDate aujourdhui() {
        return horloge.instant().atZone(DAKAR).toLocalDate();
    }
}
