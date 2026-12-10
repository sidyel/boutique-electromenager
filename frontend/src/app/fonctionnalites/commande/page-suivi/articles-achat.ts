import type { SuiviCommande } from '../../../noyau/api/modeles';
import type { ArticleSuivi } from '../../../noyau/suivi/suivi.service';

/**
 * Articles envoyés dans les événements d'achat : seulement les lignes de PRODUIT, dont le SKU est l'identifiant des
 * flux produits. Les prestations et suppléments comptent dans la valeur de la commande, jamais comme articles.
 */
export function articlesDeSuivi(lignes: SuiviCommande['lignes']): ArticleSuivi[] {
  return lignes
    .filter((l) => l.type === 'PRODUIT')
    .map((l) => ({
      sku: l.sku,
      nom: l.nomProduit,
      marque: l.marque,
      categorie: l.categorie,
      variante: l.libelleVariante,
      prix: l.prixUnitaire,
      quantite: l.quantite,
    }));
}
