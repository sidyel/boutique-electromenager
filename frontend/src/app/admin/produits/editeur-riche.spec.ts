import { lienAutorise } from './editeur-riche';

describe('lienAutorise', () => {
  it('accepte le web, mailto et tel', () => {
    expect(lienAutorise(' https://exemple.sn/x ')).toBe('https://exemple.sn/x');
    expect(lienAutorise('mailto:a@exemple.sn')).toBe('mailto:a@exemple.sn');
    expect(lienAutorise('tel:+221771234567')).toBe('tel:+221771234567');
  });

  it('refuse javascript:, data: et les adresses sans schéma', () => {
    expect(lienAutorise('javascript:alert(1)')).toBeNull();
    expect(lienAutorise('JaVaScRiPt:alert(1)')).toBeNull();
    expect(lienAutorise('data:text/html,<script>')).toBeNull();
    expect(lienAutorise('exemple.sn')).toBeNull();
  });
});
