package sn.boutique.echeancier;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import sn.boutique.noyau.erreur.RegleMetierException;

/**
 * Calcul d'un échéancier : fonction pure, sans base ni horloge. La somme des versements est <strong>toujours égale au
 * total</strong> : l'arrondi (le reste de la division) est reporté sur le dernier versement.
 */
public final class PlanEcheancier {

    public enum Nature {
        ACOMPTE, SOLDE, VERSEMENT
    }

    /** @param date jour d'échéance ; {@code null} : le solde est dû à la livraison ou à l'installation */
    public record Versement(int rang, Nature nature, String libelle, long montant, LocalDate date) {
    }

    private PlanEcheancier() {
    }

    /** Acompte à la commande, solde à la livraison ou à l'installation. */
    public static List<Versement> acompteSolde(long total, int pourcent, LocalDate jour) {
        if (total < 2 || pourcent < 1 || pourcent > 99) {
            throw new RegleMetierException("ECHEANCIER_INVALIDE", "Acompte impossible pour ce montant.");
        }
        long acompte = Math.min(total - 1, Math.max(1, (total * pourcent + 50) / 100));
        return List.of(new Versement(1, Nature.ACOMPTE, "Acompte (%d %%)".formatted(pourcent), acompte, jour),
                new Versement(2, Nature.SOLDE, "Solde à la livraison", total - acompte, null));
    }

    /**
     * {@code nombre} versements égaux (le dernier absorbe l'arrondi), le premier à la commande puis un tous les
     * {@code intervalleJours}.
     */
    public static List<Versement> echelonne(long total, int nombre, int intervalleJours, LocalDate jour) {
        if (nombre < 2 || total < nombre) {
            throw new RegleMetierException("ECHEANCIER_INVALIDE", "Paiement en plusieurs fois impossible pour ce montant.");
        }
        long base = total / nombre;
        List<Versement> versements = new ArrayList<>();
        for (int i = 0; i < nombre; i++) {
            long montant = i == nombre - 1 ? total - base * (nombre - 1) : base;
            versements.add(new Versement(i + 1, Nature.VERSEMENT, "Versement %d sur %d".formatted(i + 1, nombre), montant,
                    jour.plusDays((long) i * intervalleJours)));
        }
        return List.copyOf(versements);
    }
}
