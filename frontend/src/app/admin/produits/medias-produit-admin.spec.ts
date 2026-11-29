import { reordonner } from './medias-produit-admin';

describe('reordonner', () => {
  it('déplace un élément vers le haut ou le bas', () => {
    expect(reordonner([1, 2, 3, 4], 2, 0)).toEqual([3, 1, 2, 4]);
    expect(reordonner([1, 2, 3, 4], 0, 1)).toEqual([2, 1, 3, 4]);
  });

  it('ignore les positions hors limites sans modifier la liste', () => {
    const ids = [1, 2];
    expect(reordonner(ids, 0, 5)).toBe(ids);
    expect(reordonner(ids, -1, 0)).toBe(ids);
  });
});
