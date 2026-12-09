/** Coefficients servis par `/api/calculateur-climatisation` (ADR 0015), réglables dans l'admin. */
export interface ReglagesCalculateur {
  btuParM3: number;
  expositionFaible: number;
  expositionMoyenne: number;
  expositionForte: number;
  usageChambre: number;
  usageSalonBureau: number;
  usageCommerce: number;
  toiture: number;
  personnesIncluses: number;
  btuParPersonne: number;
  tolerancePourcent: number;
  puissances: { cv: string; btu: number }[];
  articleGuide: string;
}

export type Exposition = 'faible' | 'moyenne' | 'forte';
export type Usage = 'chambre' | 'salon' | 'bureau' | 'commerce';

export interface Piece {
  surface: number;
  hauteur: number;
  exposition: Exposition;
  usage: Usage;
  personnes: number;
  sousToiture: boolean;
}

export interface Conseil {
  /** Besoin estimé en BTU par heure, arrondi à la centaine. */
  besoinBtu: number;
  /** Palier conseillé ; `null` : au-delà du plus gros appareil, il faut une étude. */
  palier: { cv: string; btu: number } | null;
}

const BORNES = { surface: [4, 500], hauteur: [2, 8], personnes: [0, 500] } as const;

const dans = (n: number, [min, max]: readonly [number, number]) => Number.isFinite(n) && n >= min && n <= max;

/** `null` tant que la saisie est incomplète ou hors bornes : aucun résultat n'est affiché. */
export function calculerPuissance(piece: Piece, r: ReglagesCalculateur): Conseil | null {
  if (!dans(piece.surface, BORNES.surface) || !dans(piece.hauteur, BORNES.hauteur) || !dans(piece.personnes, BORNES.personnes)) {
    return null;
  }
  const exposition = { faible: r.expositionFaible, moyenne: r.expositionMoyenne, forte: r.expositionForte }[piece.exposition];
  const usage = {
    chambre: r.usageChambre,
    salon: r.usageSalonBureau,
    bureau: r.usageSalonBureau,
    commerce: r.usageCommerce,
  }[piece.usage];
  const volume = piece.surface * piece.hauteur * r.btuParM3 * exposition * usage * (piece.sousToiture ? r.toiture : 1);
  const besoin = volume + r.btuParPersonne * Math.max(0, piece.personnes - r.personnesIncluses);
  // Un appareil convient si le besoin ne le dépasse que de la tolérance (arrondi : 9450,000001 reste 9450)
  const palier = r.puissances.find((p) => Math.round(besoin) <= Math.round(p.btu * (1 + r.tolerancePourcent / 100))) ?? null;
  return { besoinBtu: Math.round(besoin / 100) * 100, palier };
}

/** « 2,7 » ou « 2.7 » ; chaîne vide ou illisible : `NaN`. */
export function nombreSaisi(texte: string): number {
  const net = texte.trim().replace(',', '.');
  return net ? Number(net) : Number.NaN;
}
