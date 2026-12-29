import { acompteSurCommande } from './page-commande';

describe('acompte d’une commande sur commande', () => {
  it('arrondit au franc supérieur, sans jamais dépasser le total (même règle que le serveur)', () => {
    expect(acompteSurCommande(1, 50)).toBe(1);
    expect(acompteSurCommande(3, 50)).toBe(2);
    expect(acompteSurCommande(452_001, 50)).toBe(226_001);
    expect(acompteSurCommande(450_000, 50)).toBe(225_000);
    expect(acompteSurCommande(450_000, 100)).toBe(450_000);
    expect(acompteSurCommande(0, 50)).toBe(0);
  });
});
