package sn.boutique.stock.dto;

import java.time.Instant;
import java.util.List;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import sn.boutique.stock.modele.TypeMouvementStock;

/** Stock dans le back-office (6d) : lignes, mouvements et requêtes. Tout passe par des mouvements journalisés. */
public final class StockAdmin {

    /** Plafond d'une saisie : une faute de frappe (« 1000000 ») ne doit pas fausser le stock. */
    public static final int QUANTITE_MAX = 100_000;

    private StockAdmin() {
    }

    /**
     * Une variante et son stock. {@code stock} : quantité vendable (déjà diminuée des réservations) ;
     * {@code reserve} : quantité des commandes en cours, pas encore expédiées (encore physiquement en entrepôt) ;
     * {@code physique} = stock + réserve, ce qu'on doit trouver en comptant les étagères.
     */
    public record Ligne(Long varianteId, Long produitId, String produit, String slug, String libelle, String sku, String gtin,
                        int stock, int reserve, int physique, int seuilAlerte, boolean actif, String etat) {
    }

    public record Page(List<Ligne> lignes, long total, int page, int taille, long enRupture, long stockFaible) {
    }

    public record Mouvement(Long id, Instant date, TypeMouvementStock type, int quantite, int stockApres, String motif,
                            String auteur, String commande) {
    }

    public record PageMouvements(List<Mouvement> mouvements, long total, int page, int taille) {
    }

    /** Entrée de marchandise : quantité positive ; la référence (bon de livraison…) est facultative. */
    public record ReceptionRequete(@NotNull @Min(1) @Max(QUANTITE_MAX) Integer quantite, @Size(max = 200) String reference) {
    }

    /** Correction : variation signée non nulle, motif obligatoire (casse, vol, erreur de saisie…). */
    public record AjustementRequete(@NotNull @Min(-QUANTITE_MAX) @Max(QUANTITE_MAX) Integer variation,
                                    @NotBlank @Size(min = 3, max = 200) String motif) {
    }

    /** Inventaire : la quantité comptée sur l'étagère ; le système calcule l'écart et l'enregistre. */
    public record InventaireRequete(@NotNull @Min(0) @Max(QUANTITE_MAX) Integer quantiteComptee,
                                    @Size(max = 200) String motif) {
    }

    public record SeuilRequete(@NotNull @Min(0) @Max(10_000) Integer seuilAlerte) {
    }

    /** Résultat d'une opération : la ligne mise à jour et l'écart appliqué (0 : rien d'enregistré). */
    public record Resultat(Ligne ligne, int variation, boolean enregistre, String message) {
    }
}
