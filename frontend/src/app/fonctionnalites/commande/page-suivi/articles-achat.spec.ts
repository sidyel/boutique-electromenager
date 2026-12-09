import { describe, expect, it } from 'vitest';
import { articlesDeSuivi } from './articles-achat';

const ligne = (sku: string, type: 'PRODUIT' | 'PRESTATION' | 'SUPPLEMENT' | 'FRAIS' | 'LIBRE') => ({
  sku,
  nomProduit: sku,
  libelleVariante: '',
  imageUrl: null,
  prixUnitaire: 1000,
  quantite: 1,
  totalLigne: 1000,
  marque: '',
  categorie: '',
  type,
});

describe('articlesDeSuivi', () => {
  it('ne garde que les produits : une prestation n’est jamais un article des flux', () => {
    const articles = articlesDeSuivi([ligne('CLIM-1', 'PRODUIT'), ligne('INST-SPLIT', 'PRESTATION'), ligne('DEPL', 'FRAIS')]);
    expect(articles.map((a) => a.sku)).toEqual(['CLIM-1']);
  });

  it('renvoie une liste vide quand la commande ne contient aucun produit', () => {
    expect(articlesDeSuivi([ligne('INST-SPLIT', 'PRESTATION')])).toEqual([]);
  });
});
