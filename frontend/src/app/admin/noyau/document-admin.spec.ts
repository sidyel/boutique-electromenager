import { documentOuvertHorsAdmin } from './document-admin';

const fenetre = (adresse?: string) =>
  ({ performance: { getEntriesByType: () => (adresse ? [{ name: adresse }] : []) } }) as unknown as Window;

describe('documentOuvertHorsAdmin', () => {
  it('demande un rechargement après la connexion publique seulement', () => {
    expect(documentOuvertHorsAdmin(fenetre('https://boutique.sn/compte/connexion'))).toBe(true);
    expect(documentOuvertHorsAdmin(fenetre('https://boutique.sn/'))).toBe(true);
    expect(documentOuvertHorsAdmin(fenetre('https://boutique.sn/administration'))).toBe(true);
  });

  it('ne recharge jamais un document déjà ouvert sous /admin (pas de boucle)', () => {
    expect(documentOuvertHorsAdmin(fenetre('https://boutique.sn/admin'))).toBe(false);
    expect(documentOuvertHorsAdmin(fenetre('https://boutique.sn/admin/stock?x=1'))).toBe(false);
    expect(documentOuvertHorsAdmin(fenetre())).toBe(false);
    expect(documentOuvertHorsAdmin(null)).toBe(false);
  });
});
