import { describe, expect, it } from 'vitest';

import { corpsDevis, formulaireVide, totalLignes } from './modeles-admin-devis';

describe('Éditeur de devis', () => {
  const formulaire = {
    ...formulaireVide(),
    remise: 20_000,
    lignes: [
      { type: 'PRODUIT' as const, varianteId: 3, prestationId: null, supplementId: null, designation: 'Groupe froid', prixUnitaire: 900_000, quantite: 1 },
      { type: 'LIBRE' as const, varianteId: null, prestationId: null, supplementId: null, designation: 'Fournitures', prixUnitaire: 25_000, quantite: 2 },
    ],
  };

  it('calcule le total des lignes, remise déduite', () => {
    expect(totalLignes(formulaire)).toBe(930_000);
  });

  it('laisse au serveur le libellé des lignes du catalogue et vide les champs non remplis', () => {
    const corps = corpsDevis(formulaire) as { email: unknown; lignes: { designation: unknown }[] };

    expect(corps.email).toBeNull();
    expect(corps.lignes.map((l) => l.designation)).toEqual([null, 'Fournitures']);
  });
});
