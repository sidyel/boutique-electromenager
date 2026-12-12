import { describe, expect, it } from 'vitest';

import { OffreEcheancier, libelleEcheance, sommeVersements, titreOffre } from './modeles-echeancier';

describe('modèles de l’échéancier', () => {
  const offre: OffreEcheancier = {
    mode: 'ECHELONNE',
    nombre: 3,
    total: 302_000,
    fraisDossier: 0,
    versements: [
      { rang: 1, libelle: 'Versement 1 sur 3', montant: 100_666, date: '2026-12-14' },
      { rang: 2, libelle: 'Versement 2 sur 3', montant: 100_666, date: '2026-12-29' },
      { rang: 3, libelle: 'Versement 3 sur 3', montant: 100_668, date: '2027-01-13' },
    ],
  };

  it('la somme des versements est le total', () => {
    expect(sommeVersements(offre)).toBe(offre.total);
  });

  it('dit « aujourd’hui », « à la livraison » ou la date en français', () => {
    const maintenant = new Date('2026-12-14T09:00:00Z');
    expect(libelleEcheance('2026-12-14', maintenant)).toBe('aujourd’hui');
    expect(libelleEcheance(null, maintenant)).toBe('à la livraison');
    expect(libelleEcheance('2026-12-29', maintenant)).toMatch(/^29 décembre 2026$/);
  });

  it('titre des offres', () => {
    expect(titreOffre(offre)).toBe('En 3 fois');
    expect(titreOffre({ mode: 'ACOMPTE_SOLDE', nombre: 2 })).toBe('Acompte puis solde à la livraison');
  });
});
