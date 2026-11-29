import { corpsRemise } from './remises';

describe('corpsRemise', () => {
  it('remet toujours le montant dû, sans espaces autour du nom', () => {
    expect(corpsRemise({ montant: 10000 }, { moyen: 'ESPECES', precision: 'ignorée', remisPar: '  Awa (caisse) ' })).toEqual({
      montant: 10000,
      moyen: 'ESPECES',
      moyenPrecision: null,
      remisPar: 'Awa (caisse)',
    });
  });

  it('transmet la précision seulement pour le moyen « autre »', () => {
    expect(corpsRemise({ montant: 8000 }, { moyen: 'AUTRE', precision: ' Virement ', remisPar: 'Moussa' })).toEqual({
      montant: 8000,
      moyen: 'AUTRE',
      moyenPrecision: 'Virement',
      remisPar: 'Moussa',
    });
  });
});
