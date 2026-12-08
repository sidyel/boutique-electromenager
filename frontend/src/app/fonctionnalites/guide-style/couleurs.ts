/**
 * Valeurs des jetons de couleur (copie de `styles/_jetons.scss`) et paires texte / fond du site, pour afficher les
 * contrastes calculés sur `/guide-style` et les vérifier par un test.
 */
export const COULEURS = {
  fond: '#F6F7F8',
  surface: '#FFFFFF',
  surfaceAlt: '#EEF0F2',
  bordure: '#E4E7EB',
  bordureChamp: '#6B7480',
  texteSecondaire: '#5B6573',
  texte: '#1C2128',
  sombre: '#0E1116',
  accentLeger: '#EAF2FD',
  accentDecor: '#3B82F6',
  accent: '#1E6FD9',
  accentSurvol: '#1F5FBF',
  succes: '#15803D',
  succesFond: '#ECF8F0',
  alerte: '#806000',
  alerteFond: '#FEF7D6',
  promo: '#DC2626',
  promoFonce: '#B91C1C',
  promoFond: '#FDEEEE',
  info: '#475569',
  infoFond: '#F1F5F9',
  reconditionne: '#86198F',
  reconditionneFond: '#FBEFFC',
} as const;

export type Couleur = keyof typeof COULEURS;

export interface Paire {
  usage: string;
  texte: Couleur;
  fond: Couleur;
  /** 4,5 pour du texte, 3 pour un élément d'interface (contour, anneau de focus, icône porteuse de sens). */
  minimum: 4.5 | 3;
}

export const PAIRES: Paire[] = [
  { usage: 'Texte blanc sur un bouton principal', texte: 'surface', fond: 'accent', minimum: 4.5 },
  { usage: 'Texte blanc sur un bouton survolé ou appuyé', texte: 'surface', fond: 'accentSurvol', minimum: 4.5 },
  { usage: 'Lien sur une carte blanche', texte: 'accent', fond: 'surface', minimum: 4.5 },
  { usage: 'Lien sur le fond de page', texte: 'accent', fond: 'fond', minimum: 4.5 },
  { usage: 'Texte d’accent sur un encadré ou une sélection', texte: 'accentSurvol', fond: 'accentLeger', minimum: 4.5 },
  { usage: 'Texte d’accent sur une surface grise', texte: 'accentSurvol', fond: 'surfaceAlt', minimum: 4.5 },
  { usage: 'Texte courant sur un encadré d’accent', texte: 'texte', fond: 'accentLeger', minimum: 4.5 },
  { usage: 'Anneau de focus sur le fond de page', texte: 'accent', fond: 'fond', minimum: 3 },
  { usage: 'Anneau de focus sur un fond sombre', texte: 'accent', fond: 'sombre', minimum: 3 },
  { usage: 'Décor (icône, puce) sur blanc', texte: 'accentDecor', fond: 'surface', minimum: 3 },
  { usage: 'Information', texte: 'info', fond: 'infoFond', minimum: 4.5 },
  { usage: 'Reconditionné', texte: 'reconditionne', fond: 'reconditionneFond', minimum: 4.5 },
  { usage: 'En stock', texte: 'succes', fond: 'succesFond', minimum: 4.5 },
  { usage: 'Stock faible', texte: 'alerte', fond: 'alerteFond', minimum: 4.5 },
  { usage: 'Badge de réduction', texte: 'surface', fond: 'promo', minimum: 4.5 },
  { usage: 'Rupture', texte: 'promoFonce', fond: 'promoFond', minimum: 4.5 },
];
