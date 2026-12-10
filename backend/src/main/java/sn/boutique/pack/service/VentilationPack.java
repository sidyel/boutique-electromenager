package sn.boutique.pack.service;

import java.util.ArrayList;
import java.util.List;

/**
 * Répartition du prix d'un pack sur ses éléments, au prorata des prix unitaires courants (docs/decisions/0018 §2).
 * Fonction pure : le panier, la commande et l'aperçu de l'administration donnent le même résultat.
 */
public final class VentilationPack {

    private VentilationPack() {
    }

    /** Élément d'<strong>un</strong> pack : prix unitaire acheté séparément et quantité. */
    public record Element(long prixUnitaire, int quantite) {
    }

    /**
     * Une ligne à créer.
     *
     * @param element rang de l'élément dans la liste reçue
     */
    public record Part(int element, long prixUnitaire, int quantite) {
    }

    /**
     * La somme des {@code prixUnitaire × quantite} rendus vaut exactement {@code prixPack × nombrePacks}. L'arrondi va
     * sur le dernier élément ; s'il ne se divise pas par sa quantité, une unité de chaque pack porte la différence.
     */
    public static List<Part> ventiler(long prixPack, List<Element> elements, int nombrePacks) {
        if (elements.isEmpty() || prixPack <= 0 || nombrePacks < 1) {
            throw new IllegalArgumentException("Ventilation d'un pack vide, gratuit ou en quantité nulle");
        }
        long separe = prixSepare(elements);
        List<Part> parts = new ArrayList<>();
        long attribue = 0;
        for (int i = 0; i < elements.size() - 1; i++) {
            Element e = elements.get(i);
            long unitaire = separe == 0 ? 0 : Math.floorDiv(Math.multiplyExact(prixPack, e.prixUnitaire()), separe);
            attribue += unitaire * e.quantite();
            parts.add(new Part(i, unitaire, Math.multiplyExact(e.quantite(), nombrePacks)));
        }
        int dernier = elements.size() - 1;
        int quantite = elements.get(dernier).quantite();
        long reste = prixPack - attribue;
        long base = reste / quantite;
        long surplus = reste % quantite;
        if (surplus == 0) {
            parts.add(new Part(dernier, base, Math.multiplyExact(quantite, nombrePacks)));
        } else {
            // surplus < quantite, donc quantite >= 2 : les autres unités restent au prix de base
            parts.add(new Part(dernier, base, Math.multiplyExact(quantite - 1, nombrePacks)));
            parts.add(new Part(dernier, base + surplus, nombrePacks));
        }
        return parts;
    }

    public static long prixSepare(List<Element> elements) {
        return elements.stream().mapToLong(e -> Math.multiplyExact(e.prixUnitaire(), (long) e.quantite())).sum();
    }
}
