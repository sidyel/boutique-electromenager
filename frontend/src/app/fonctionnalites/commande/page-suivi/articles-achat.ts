import type { SuiviCommande } from '../../../noyau/api/modeles';
import { articlePack } from '../../../noyau/panier/articles-suivis';
import type { ArticleSuivi } from '../../../noyau/suivi/suivi.service';

/**
 * Articles envoyés dans les événements d'achat : les lignes de PRODUIT hors pack, puis un article par pack (sa
 * référence, à la place de ses composants) ; ce sont les identifiants des flux produits. Les prestations et
 * suppléments comptent dans la valeur de la commande, jamais comme articles.
 */
export function articlesDeSuivi(lignes: SuiviCommande['lignes'], packs: SuiviCommande['packs'] = []): ArticleSuivi[] {
  const seules = lignes
    .filter((l) => l.type === 'PRODUIT' && !l.pack)
    .map((l) => ({
      sku: l.sku,
      nom: l.nomProduit,
      marque: l.marque,
      categorie: l.categorie,
      variante: l.libelleVariante,
      prix: l.prixUnitaire,
      quantite: l.quantite,
    }));
  return [...seules, ...packs.map((p) => articlePack(p, p.prixUnitaire, p.quantite))];
}
