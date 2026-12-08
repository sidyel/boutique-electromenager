import { contraste, formaterContraste } from '../../partage/outils/contraste';
import { COULEURS, PAIRES } from './couleurs';

describe('contrastes des couleurs du site', () => {
  it('calcule le contraste WCAG', () => {
    expect(contraste('#000000', '#FFFFFF')).toBeCloseTo(21, 5);
    expect(formaterContraste(contraste(COULEURS.surface, COULEURS.accent))).toBe('4,85:1');
  });

  for (const paire of PAIRES) {
    it(`${paire.usage} : au moins ${paire.minimum}`, () => {
      expect(contraste(COULEURS[paire.texte], COULEURS[paire.fond])).toBeGreaterThanOrEqual(paire.minimum);
    });
  }

  it("n'autorise pas l'accent clair en texte sur son fond léger (d'où l'accent foncé à cet endroit)", () => {
    expect(contraste(COULEURS.accent, COULEURS.accentLeger)).toBeLessThan(4.5);
  });
});
