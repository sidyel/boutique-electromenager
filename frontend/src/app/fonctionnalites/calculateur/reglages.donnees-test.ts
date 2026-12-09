import { ReglagesCalculateur } from './calcul-puissance';

/** Mêmes valeurs que les réglages par défaut du serveur. */
export const REGLAGES: ReglagesCalculateur = {
  btuParM3: 200,
  expositionFaible: 0.9,
  expositionMoyenne: 1,
  expositionForte: 1.15,
  usageChambre: 1,
  usageSalonBureau: 1.1,
  usageCommerce: 1.2,
  toiture: 1.25,
  personnesIncluses: 2,
  btuParPersonne: 600,
  tolerancePourcent: 5,
  puissances: [
    { cv: '1', btu: 9000 },
    { cv: '1,5', btu: 12000 },
    { cv: '2', btu: 18000 },
    { cv: '2,5', btu: 24000 },
    { cv: '3', btu: 30000 },
    { cv: '4', btu: 36000 },
    { cv: '5', btu: 48000 },
    { cv: '6', btu: 60000 },
  ],
  articleGuide: 'choisir-la-puissance-de-son-climatiseur',
};
