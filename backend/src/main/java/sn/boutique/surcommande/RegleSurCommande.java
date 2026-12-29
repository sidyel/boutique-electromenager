package sn.boutique.surcommande;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import sn.boutique.catalogue.modele.VarianteProduit;
import sn.boutique.commande.paiement.PaiementService;
import sn.boutique.contenu.depot.ParametresSiteDepot;
import sn.boutique.contenu.modele.ParametresSite;

/**
 * Règles communes de la vente sur commande (fiche, panier, commande). Interrupteur du site coupé : rien ne change, un
 * produit sans stock reste en rupture même si sa variante est cochée. Allumé sans moyen d'encaisser l'acompte (ni
 * paiement en ligne ni numéro Wave ou Orange Money) : le produit propose « Demander un devis » au lieu du panier.
 */
@Component
@RequiredArgsConstructor
public class RegleSurCommande {

    private final ParametresSiteDepot parametresDepot;
    private final PaiementService paiementService;

    /**
     * @param active               interrupteur du site
     * @param encaissementPossible paiement en ligne configuré, ou un numéro marchand Wave ou Orange Money
     */
    public record Reglage(boolean active, boolean encaissementPossible, int acomptePourcent, int quantiteMax,
                          int delaiVerificationHeures, int delaiAcompteHeures, int delaiAnnulationHeures,
                          boolean paiementManuel, String numeroWave, String numeroOrangeMoney, boolean paiementEnLigne) {

        /** La variante se vend sur commande quand son stock ne suffit pas. */
        public boolean vendable(VarianteProduit variante) {
            return active && encaissementPossible && cochee(variante);
        }

        /** Sans moyen d'encaisser l'acompte : « Demander un devis » au lieu du panier. */
        public boolean surDevis(VarianteProduit variante) {
            return active && !encaissementPossible && cochee(variante);
        }

        private static boolean cochee(VarianteProduit variante) {
            return variante.isSurCommande() && variante.getDelaiSurCommandeJours() != null;
        }
    }

    /**
     * Lecture différée : les paramètres ne sont lus qu'au premier appel, et une seule fois. Une fiche ou une liste sans
     * variante cochée « sur commande » ne fait ainsi aucune requête de plus.
     */
    public java.util.function.Supplier<Reglage> paresseux() {
        return new java.util.function.Supplier<>() {
            private Reglage reglage;

            @Override
            public Reglage get() {
                if (reglage == null) {
                    reglage = lire();
                }
                return reglage;
            }
        };
    }

    /** Variante cochée « sur commande » (avec son délai) : la seule qui demande de lire le réglage du site. */
    public static boolean cochee(VarianteProduit variante) {
        return Reglage.cochee(variante);
    }

    public Reglage lire() {
        ParametresSite site = parametresDepot.findById(ParametresSite.ID_UNIQUE)
                .orElseThrow(() -> new IllegalStateException("Paramètres du site absents"));
        boolean manuel = rempli(site.getNumeroMarchandWave()) || rempli(site.getNumeroMarchandOrangeMoney());
        boolean enLigne = paiementService.enLigneDisponible();
        return new Reglage(site.isVenteSurCommandeActive(), manuel || enLigne,
                site.getSurCommandeAcomptePourcent(), site.getSurCommandeQuantiteMax(),
                site.getSurCommandeDelaiVerificationHeures(), site.getSurCommandeDelaiAcompteHeures(),
                site.getSurCommandeDelaiAnnulationHeures(), manuel,
                rempli(site.getNumeroMarchandWave()) ? site.getNumeroMarchandWave().strip() : null,
                rempli(site.getNumeroMarchandOrangeMoney()) ? site.getNumeroMarchandOrangeMoney().strip() : null, enLigne);
    }

    /**
     * Acompte : {@code pourcent} du total (livraison et installation comprises), <strong>arrondi au franc
     * supérieur</strong>, jamais plus que le total. Le solde est exactement le reste ({@code total - acompte}).
     */
    public static long acompte(long total, int pourcent) {
        if (total <= 0) {
            return 0;
        }
        long arrondi = Math.ceilDiv(Math.multiplyExact(total, (long) pourcent), 100L);
        return Math.clamp(arrondi, 1, total);
    }

    private static boolean rempli(String texte) {
        return texte != null && !texte.isBlank();
    }
}
