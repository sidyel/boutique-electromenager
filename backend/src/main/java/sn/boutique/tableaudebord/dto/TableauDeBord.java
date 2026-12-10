package sn.boutique.tableaudebord.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Réponses du tableau de bord d'administration (6g) : compteurs d'actions à faire et chiffres sur une période. */
public final class TableauDeBord {

    private TableauDeBord() {
    }

    /**
     * Un compteur d'action à faire.
     *
     * @param code            identifiant stable (COMMANDES_A_CONFIRMER, ECARTS, REMBOURSEMENTS_EN_LIGNE…)
     * @param montant         somme concernée en FCFA, quand elle a un sens (écarts, remboursements) ; sinon null
     * @param ancienneteJours ancienneté en jours du plus ancien élément à traiter ; null si rien à traiter
     * @param dont            sous-ensemble à signaler (ex. demandes SAV sans réponse) ; null si sans objet
     * @param lien            chemin de l'écran où traiter, côté Angular
     */
    public record Action(String code, String libelle, long nombre, Long montant, Long ancienneteJours, Long dont,
                         String libelleDont, String lien) {
    }

    public record Actions(Instant genereLe, List<Action> actions) {
    }

    // ------------------------------------------------------------------------------------------------ chiffres

    /** @param retenues commandes passées non annulées ni remboursées ; {@code valeurRetenues} : leur total TTC */
    public record Commandes(long passees, long annulees, long retenues, long valeurRetenues, long panierMoyen) {
    }

    /** Argent reçu sur la période, net des avoirs émis sur la même période. */
    public record Encaissements(long livraison, long enLigne, long avoirs, long net) {
    }

    public record VenteProduit(String sku, String nom, long quantite, long chiffreAffaires) {
    }

    /** Packs commandés (leurs composants comptent aussi dans les ventes par produit, au montant ventilé). */
    public record VentePack(String sku, String nom, long quantite, long chiffreAffaires) {
    }

    /** @param directOuInconnu vrai pour la ligne « direct ou inconnu » (aucune source exploitable) */
    public record VenteSource(String source, long commandes, long chiffreAffaires, boolean directOuInconnu) {
    }

    public record MotifCompte(String motif, String libelle, long nombre) {
    }

    /** Commandes payables à la livraison de la période, et ce qu'il en est advenu ({@code tauxBp} : annulées, en points de base). */
    public record AnnulationsLivraison(long commandes, long annulees, int tauxBp, List<MotifCompte> parMotif) {
    }

    /** Approximation : commandes ÷ paniers actifs sur la période (le vrai taux de conversion viendra avec GA4). */
    public record Paniers(long actifs, long commandes, int tauxBp) {
    }

    public record PointSerie(LocalDate debut, long commandes, long encaisseNet) {
    }

    /** @param pas JOUR, ou SEMAINE (lundi) quand la période dépasse 62 jours */
    public record Serie(String pas, List<PointSerie> points) {
    }

    public record Chiffres(LocalDate du, LocalDate au, Commandes commandes, Encaissements encaissements,
                           List<VenteProduit> meilleuresVentes, List<VenteSource> sources,
                           AnnulationsLivraison annulationsLivraison, Paniers paniers, Serie serie, List<VentePack> packs) {
    }
}
