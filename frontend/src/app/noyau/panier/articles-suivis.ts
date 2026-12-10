import { Panier } from '../api/modeles';
import { ArticleSuivi } from '../suivi/suivi.service';

/** Lignes commandables du panier au format des événements de suivi (SKU, prix recalculés par le serveur). */
export function articlesSuivis(panier: Panier): ArticleSuivi[] {
  const lignes = panier.lignes
    .filter((ligne) => ligne.probleme !== 'INDISPONIBLE')
    .map((ligne) => ({
      sku: ligne.sku,
      nom: ligne.nomProduit,
      marque: ligne.marque,
      categorie: ligne.categorie,
      variante: ligne.libelleVariante,
      prix: ligne.prixUnitaire,
      quantite: ligne.quantite,
    }));
  const packs = panier.packs
    .filter((pack) => pack.probleme !== 'INDISPONIBLE')
    .map((pack) => articlePack(pack, pack.prixUnitaire, pack.quantite));
  return [...lignes, ...packs];
}

/** Un pack est un seul article, sous sa propre référence (celle des flux). */
export function articlePack(pack: { sku: string; nom: string }, prix: number, quantite: number): ArticleSuivi {
  return { sku: pack.sku, nom: pack.nom, marque: '', categorie: 'Packs', variante: '', prix, quantite };
}

export function panierVide(panier: Panier): boolean {
  return panier.lignes.length === 0 && panier.packs.length === 0;
}

/** Valeur d'un événement de panier : sous-total moins la remise, hors livraison. */
export function valeurSuivie(panier: Panier): number {
  return Math.max(0, panier.sousTotal - panier.remise);
}
