package sn.boutique.commande.facture;

import java.time.Instant;
import java.util.List;

import sn.boutique.contenu.modele.RegimeTva;

/**
 * Tout ce qu'une facture ou un avoir imprime, déjà figé : le rendu PDF ne lit ni la base ni les paramètres du site.
 * Une même structure sert aux deux pièces ; pour un avoir, {@code factureOrigine} et {@code motif} sont renseignés.
 *
 * @param titre          « Facture » ou « Avoir »
 * @param numero         {@code FAC-2026-000001} ou {@code AV-2026-000001}
 * @param factureOrigine numéro de la facture d'origine (avoir seulement)
 * @param motif          motif de l'avoir (avoir seulement)
 * @param modePaiement   libellé lisible : « Wave, Orange Money… (en ligne) », « À la livraison »
 */
public record PieceImprimable(
        String titre,
        String numero,
        Instant dateEmission,
        String numeroCommande,
        String factureOrigine,
        String motif,
        Vendeur vendeur,
        Client client,
        String modePaiement,
        RegimeTva regimeTva,
        int tauxTvaBp,
        String mentionTva,
        List<Ligne> lignes,
        long totalTtc,
        long totalHt,
        long totalTva,
        Offre offre,
        Reglements reglements) {

    /** Ce qu'un devis ajoute à une pièce : validité, acompte, conditions. Absent des factures et des avoirs. */
    public record Offre(String objet, java.time.LocalDate valableJusqua, int acomptePourcent, long acompte, long remise, String conditions) {

        public String validite() {
            return valableJusqua.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"));
        }
    }

    /**
     * Ce qu'une facture finale rappelle d'une commande payée en plusieurs fois : chaque versement déjà reçu avec son
     * numéro de reçu, le total versé et le reste dû. Absent des autres pièces.
     */
    public record Reglements(List<Versement> versements, long verse, long resteDu) {
    }

    /** @param date jour du versement (jj/mm/aaaa) ; @param recu numéro du reçu délivré */
    public record Versement(String libelle, String date, String moyen, String recu, long montant) {
    }

    public PieceImprimable(String titre, String numero, Instant dateEmission, String numeroCommande, String factureOrigine,
                           String motif, Vendeur vendeur, Client client, String modePaiement, RegimeTva regimeTva,
                           int tauxTvaBp, String mentionTva, List<Ligne> lignes, long totalTtc, long totalHt, long totalTva,
                           Offre offre) {
        this(titre, numero, dateEmission, numeroCommande, factureOrigine, motif, vendeur, client, modePaiement, regimeTva,
                tauxTvaBp, mentionTva, lignes, totalTtc, totalHt, totalTva, offre, null);
    }

    public PieceImprimable(String titre, String numero, Instant dateEmission, String numeroCommande, String factureOrigine,
                           String motif, Vendeur vendeur, Client client, String modePaiement, RegimeTva regimeTva,
                           int tauxTvaBp, String mentionTva, List<Ligne> lignes, long totalTtc, long totalHt, long totalTva) {
        this(titre, numero, dateEmission, numeroCommande, factureOrigine, motif, vendeur, client, modePaiement, regimeTva,
                tauxTvaBp, mentionTva, lignes, totalTtc, totalHt, totalTva, null, null);
    }

    public record Vendeur(String raisonSociale, String ninea, String rccm, String adresse) {
    }

    public record Client(String nom, String telephone, String email, String adresse) {
    }

    /** Une ligne : un article, ou la livraison (référence vide). Montants en FCFA, TTC sauf mention contraire. */
    public record Ligne(String reference, String designation, int quantite, long prixUnitaireTtc, long remiseTtc,
                        long totalTtc, long totalHt, long montantTva, String groupe) {

        public Ligne(String reference, String designation, int quantite, long prixUnitaireTtc, long remiseTtc,
                     long totalTtc, long totalHt, long montantTva) {
            this(reference, designation, quantite, prixUnitaireTtc, remiseTtc, totalTtc, totalHt, montantTva, null);
        }
    }

    /** La ligne de rang {@code i} est la première d'un groupe (pack) : son en-tête s'imprime avant elle. */
    public boolean ouvreGroupe(int i) {
        String groupe = lignes.get(i).groupe();
        return groupe != null && (i == 0 || !groupe.equals(lignes.get(i - 1).groupe()));
    }

    public boolean assujetti() {
        return regimeTva == RegimeTva.ASSUJETTI;
    }

    public boolean estAvoir() {
        return factureOrigine != null;
    }
}
