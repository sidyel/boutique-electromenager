import { convertirChargeMeta, convertirEcommerce, convertirMontant } from './regies';

/** Mêmes valeurs que `DevisePubliciteTest` côté serveur : le pixel et l'API Conversions doivent envoyer la même somme. */
describe('Devise de secours des régies', () => {
  it('laisse le XOF tel quel et convertit l’euro à la parité fixe, au centime le plus proche', () => {
    expect(convertirMontant(389_000, 'XOF')).toBe(389_000);
    expect(convertirMontant(655_957, 'EUR')).toBe(1000);
    expect(convertirMontant(389_000, 'EUR')).toBe(593.03);
    expect(convertirMontant(12_000, 'EUR')).toBe(18.29);
    expect(convertirMontant(1_300_000, 'EUR')).toBe(1981.84);
    expect(convertirMontant(0, 'EUR')).toBe(0);
  });

  it('convertit un événement GA4 (montant, livraison, articles) sans toucher aux événements sans montant', () => {
    const achat = { currency: 'XOF', value: 12_000, shipping: 2_000, items: [{ item_id: 'A', price: 10_000, quantity: 1 }] };
    convertirEcommerce(achat, 'EUR');
    expect(achat).toEqual({ currency: 'EUR', value: 18.29, shipping: 3.05, items: [{ item_id: 'A', price: 15.24, quantity: 1 }] });
    const promotion: Record<string, unknown> = { promotion_id: '1', items: [] };
    convertirEcommerce(promotion, 'EUR');
    expect(promotion).toEqual({ promotion_id: '1', items: [] });
  });

  it('convertit la charge d’un événement Meta sans modifier l’objet d’origine', () => {
    const charge = { currency: 'XOF', value: 12_000, contents: [{ id: 'A', quantity: 1, item_price: 10_000 }] };
    expect(convertirChargeMeta(charge, 'EUR')).toEqual({ currency: 'EUR', value: 18.29, contents: [{ id: 'A', quantity: 1, item_price: 15.24 }] });
    expect(charge.value).toBe(12_000);
    expect(convertirChargeMeta(charge, 'XOF')).toBe(charge);
  });
});
