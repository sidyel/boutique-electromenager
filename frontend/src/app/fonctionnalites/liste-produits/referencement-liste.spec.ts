import { CRITERES_VIDES, Criteres } from './criteres';
import { referencementListe } from './referencement-liste';

const avec = (changement: Partial<Criteres>): Criteres => ({ ...CRITERES_VIDES, ...changement });

describe('referencementListe', () => {
  it('page sans filtre : indexable, canonique vers elle-même', () => {
    expect(referencementListe('/categorie/splits-muraux', CRITERES_VIDES)).toEqual({
      canonique: '/categorie/splits-muraux',
      indexable: true,
    });
  });

  it('page 2 sans filtre : indexable, la pagination reste dans la canonique', () => {
    expect(referencementListe('/categorie/splits-muraux', avec({ page: 2 }))).toEqual({
      canonique: '/categorie/splits-muraux?page=2',
      indexable: true,
    });
  });

  it('page filtrée : noindex, canonique vers elle-même avec des paramètres normalisés', () => {
    const r = referencementListe('/categorie/splits-muraux', avec({ marques: ['sharp', 'haier'], page: 3 }));
    expect(r.indexable).toBe(false);
    expect(r.canonique).toBe('/categorie/splits-muraux?marque=haier&marque=sharp&page=3');
  });

  it('tri choisi : noindex ; le tri par défaut est retiré et reste indexable', () => {
    expect(referencementListe('/marque/sharp', avec({ tri: 'prix-croissant' }))).toEqual({
      canonique: '/marque/sharp?tri=prix-croissant',
      indexable: false,
    });
    expect(referencementListe('/marque/sharp', avec({ tri: 'recommande' }))).toEqual({
      canonique: '/marque/sharp',
      indexable: true,
    });
  });
});
