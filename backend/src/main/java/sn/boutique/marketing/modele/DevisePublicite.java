package sn.boutique.marketing.modele;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Devise des montants envoyés aux régies publicitaires. La boutique compte en FCFA ; l'euro n'est qu'un secours si
 * une régie refusait le XOF. La parité est fixe (1 € = 655,957 XOF) : la conversion est exacte, arrondie au centime
 * le plus proche, et calculée de la même façon dans le navigateur ({@code regies.ts}).
 */
public enum DevisePublicite {
    XOF,
    EUR;

    public static final BigDecimal FRANCS_PAR_EURO = new BigDecimal("655.957");

    /** Montant en FCFA exprimé dans cette devise : entier en XOF, deux décimales en EUR. */
    public Number convertir(long francs) {
        if (this == XOF) {
            return francs;
        }
        return BigDecimal.valueOf(francs).divide(FRANCS_PAR_EURO, 2, RoundingMode.HALF_UP);
    }
}
