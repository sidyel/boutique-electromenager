import { describe, expect, it } from 'vitest';

import { Piece, calculerPuissance, nombreSaisi } from './calcul-puissance';
import { REGLAGES } from './reglages.donnees-test';

const CHAMBRE: Piece = { surface: 20, hauteur: 2.7, exposition: 'moyenne', usage: 'chambre', personnes: 2, sousToiture: false };
const calcul = (modifications: Partial<Piece>) => calculerPuissance({ ...CHAMBRE, ...modifications }, REGLAGES);

describe('calculerPuissance', () => {
  it('conseille 1,5 CV pour une chambre de 20 m² (exemple de l’ADR 0015)', () => {
    expect(calcul({})).toEqual({ besoinBtu: 10800, palier: { cv: '1,5', btu: 12000 } });
  });

  it('ajoute la toiture, l’exposition, l’usage et les personnes au-delà de deux', () => {
    expect(calcul({ sousToiture: true })).toEqual({ besoinBtu: 13500, palier: { cv: '2', btu: 18000 } });
    expect(calcul({ exposition: 'forte' })?.besoinBtu).toBe(12400);
    expect(calcul({ exposition: 'faible' })?.besoinBtu).toBe(9700);
    expect(calcul({ usage: 'salon' })?.besoinBtu).toBe(11900);
    expect(calcul({ usage: 'bureau' })?.besoinBtu).toBe(11900);
    expect(calcul({ usage: 'commerce' })?.besoinBtu).toBe(13000);
    expect(calcul({ personnes: 5 })?.besoinBtu).toBe(12600);
    expect(calcul({ personnes: 0 })?.besoinBtu).toBe(10800);
  });

  it('garde le palier inférieur tant que le dépassement reste dans la tolérance de 5 %', () => {
    // 17,5 m² × 2,7 × 200 = 9450 BTU : exactement 9000 + 5 %
    expect(calcul({ surface: 17.5 })?.palier?.cv).toBe('1');
    expect(calcul({ surface: 17.6 })?.palier?.cv).toBe('1,5');
  });

  it('au-delà du plus gros appareil, ne conseille aucun palier', () => {
    expect(calcul({ surface: 200, hauteur: 3 })).toEqual({ besoinBtu: 120000, palier: null });
  });

  it('ne calcule rien sur une saisie vide ou hors bornes', () => {
    expect(calcul({ surface: nombreSaisi('') })).toBeNull();
    expect(calcul({ surface: 2 })).toBeNull();
    expect(calcul({ hauteur: 20 })).toBeNull();
    expect(calcul({ personnes: -1 })).toBeNull();
  });

  it('lit la virgule décimale', () => {
    expect(nombreSaisi(' 2,7 ')).toBe(2.7);
    expect(nombreSaisi('abc')).toBeNaN();
  });
});
