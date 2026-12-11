/** Réponses de /api/admin/tableau-de-bord (6g). */
export interface ActionAFaire {
  code: string;
  libelle: string;
  nombre: number;
  montant: number | null;
  ancienneteJours: number | null;
  dont: number | null;
  libelleDont: string | null;
  /** Chemin Angular, éventuellement suivi de « ?filtre=… ». */
  lien: string;
}

export interface ActionsAFaire {
  genereLe: string;
  actions: ActionAFaire[];
}

export interface ChiffresCommandes {
  passees: number;
  annulees: number;
  retenues: number;
  valeurRetenues: number;
  panierMoyen: number;
}

export interface ChiffresEncaissements {
  livraison: number;
  enLigne: number;
  avoirs: number;
  net: number;
}

export interface VenteProduit {
  sku: string;
  nom: string;
  quantite: number;
  chiffreAffaires: number;
}

export interface VenteSource {
  source: string;
  commandes: number;
  chiffreAffaires: number;
  directOuInconnu: boolean;
}

export interface MotifCompte {
  motif: string;
  libelle: string;
  nombre: number;
}

export interface AnnulationsLivraison {
  commandes: number;
  annulees: number;
  tauxBp: number;
  parMotif: MotifCompte[];
}

export interface PaniersCommandes {
  actifs: number;
  commandes: number;
  tauxBp: number;
}

export interface PointSerie {
  debut: string;
  commandes: number;
  encaisseNet: number;
}

export interface SerieChiffres {
  pas: 'JOUR' | 'SEMAINE';
  points: PointSerie[];
}

export interface Chiffres {
  du: string;
  au: string;
  commandes: ChiffresCommandes;
  encaissements: ChiffresEncaissements;
  meilleuresVentes: VenteProduit[];
  /** Packs vendus (leurs produits comptent aussi dans les meilleures ventes, au prix ventilé). */
  packs?: { sku: string; nom: string; quantite: number; chiffreAffaires: number }[];
  sources: VenteSource[];
  annulationsLivraison: AnnulationsLivraison;
  paniers: PaniersCommandes;
  serie: SerieChiffres;
}

export type ChoixPeriode = '7' | '30' | 'mois' | 'mois-precedent' | 'perso';

/** AAAA-MM-JJ en UTC (le Sénégal est à UTC+0, comme le serveur). */
export function formatIso(date: Date): string {
  return date.toISOString().slice(0, 10);
}

/** Bornes (incluses) d'une période prédéfinie, calculées à partir de la date du jour. */
export function bornesPeriode(choix: Exclude<ChoixPeriode, 'perso'>, aujourdhui: Date): { du: string; au: string } {
  const jour = new Date(Date.UTC(aujourdhui.getUTCFullYear(), aujourdhui.getUTCMonth(), aujourdhui.getUTCDate()));
  const decaler = (d: Date, n: number) => new Date(d.getTime() + n * 86_400_000);
  switch (choix) {
    case '7':
      return { du: formatIso(decaler(jour, -6)), au: formatIso(jour) };
    case '30':
      return { du: formatIso(decaler(jour, -29)), au: formatIso(jour) };
    case 'mois':
      return { du: formatIso(new Date(Date.UTC(jour.getUTCFullYear(), jour.getUTCMonth(), 1))), au: formatIso(jour) };
    case 'mois-precedent':
      return {
        du: formatIso(new Date(Date.UTC(jour.getUTCFullYear(), jour.getUTCMonth() - 1, 1))),
        au: formatIso(new Date(Date.UTC(jour.getUTCFullYear(), jour.getUTCMonth(), 0))),
      };
  }
}

/** 4286 points de base → « 42,9 % ». */
export function formaterTaux(pointsDeBase: number): string {
  return `${(pointsDeBase / 100).toFixed(1).replace('.', ',')} %`;
}
