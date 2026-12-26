package sn.boutique.catalogue.dto;

import java.util.List;

/**
 * Produit retrouvé par une référence exacte (SKU d'une de ses variantes ou slug), pour l'envoi des photos par script.
 *
 * @param trouvePar {@code SKU} ou {@code SLUG}
 */
public record ReferenceProduitAdmin(Long id, String slug, String nom, boolean actif, List<String> skus, String trouvePar) {
}
