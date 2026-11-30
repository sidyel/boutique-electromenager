package sn.boutique.support;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Numéros de commande pour les tests qui insèrent des commandes directement en base. Chaque appel renvoie un numéro jamais
 * vu dans la JVM (compteur partagé par toutes les classes de test, point de départ aléatoire) et très au-dessus de la
 * séquence réelle (000001, 000002…) : aucune collision possible, quel que soit l'ordre d'exécution (règle 11).
 */
public final class NumerosCommandeDeTest {

    private static final AtomicLong SUIVANT = new AtomicLong(1_000_000_000L + System.nanoTime() % 900_000_000L);

    private NumerosCommandeDeTest() {
    }

    /** « CMD-2026-1234567890 » : conforme à la contrainte {@code ^CMD-[0-9]{4}-[0-9]{6,}$}. */
    public static String suivant() {
        return "CMD-2026-" + SUIVANT.incrementAndGet();
    }

    /** Empreinte de jeton de suivi de 64 chiffres, propre au numéro (colonne unique). */
    public static String empreinte(String numero) {
        return "%064d".formatted(Long.parseLong(numero.substring("CMD-2026-".length())));
    }
}
