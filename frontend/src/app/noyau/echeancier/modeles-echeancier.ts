export type ModeFractionne = 'ACOMPTE_SOLDE' | 'ECHELONNE';

export type StatutVersement = 'A_PAYER' | 'PAYEE' | 'REGLEE_SUR_PLACE' | 'ANNULEE';

/** Un versement d'une commande en plusieurs fois, tel que le client le voit. */
export interface LigneEcheance {
  id: number;
  rang: number;
  nature: 'ACOMPTE' | 'SOLDE' | 'VERSEMENT';
  libelle: string;
  montant: number;
  /** Jour d'échéance (AAAA-MM-JJ) ; `null` : le solde est dû à la livraison. */
  date: string | null;
  statut: StatutVersement;
  datePaiement: string | null;
  moyen: string | null;
  reference: string | null;
  /** Numéro du reçu, une fois le versement reçu. */
  recu: string | null;
  enRetard: boolean;
}

export interface EtatEcheancier {
  numero: string;
  mode: string;
  total: number;
  verse: number;
  resteDu: number;
  versements: LigneEcheance[];
  prochainId: number | null;
  retardATraiter: boolean;
  /** Numéros marchands : présents seulement quand le paiement en ligne n'est pas disponible (encaissement à la main). */
  numeroWave: string | null;
  numeroOrangeMoney: string | null;
  fraisDossier: number;
}

export interface VersementPrevu {
  rang: number;
  libelle: string;
  montant: number;
  date: string | null;
}

export interface OffreEcheancier {
  mode: ModeFractionne;
  nombre: number;
  total: number;
  versements: VersementPrevu[];
  fraisDossier: number;
}

export interface PropositionsEcheancier {
  acompteObligatoire: boolean;
  /** Pas de paiement en ligne : le client verse sur un numéro marchand et l'équipe enregistre le versement. */
  paiementManuel: boolean;
  numeroWave: string | null;
  numeroOrangeMoney: string | null;
  offres: OffreEcheancier[];
  /** Le crédit après livraison est annoncé mais pas disponible. */
  creditPrevu: boolean;
}

export function estFractionne(mode: string | null | undefined): mode is ModeFractionne {
  return mode === 'ACOMPTE_SOLDE' || mode === 'ECHELONNE';
}

const FORMAT_JOUR = new Intl.DateTimeFormat('fr-FR', {
  day: 'numeric',
  month: 'long',
  year: 'numeric',
  timeZone: 'Africa/Dakar',
});

const FORMAT_JOUR_ISO = new Intl.DateTimeFormat('en-CA', { timeZone: 'Africa/Dakar' });

/** « 27 décembre 2026 » ; « à la livraison » sans date ; « aujourd'hui » pour le jour même (heure de Dakar). */
export function libelleEcheance(jourIso: string | null, maintenant: Date = new Date()): string {
  if (!jourIso) return 'à la livraison';
  if (jourIso === FORMAT_JOUR_ISO.format(maintenant)) return 'aujourd’hui';
  const [a, m, j] = jourIso.split('-').map(Number);
  return FORMAT_JOUR.format(new Date(Date.UTC(a, m - 1, j, 12)));
}

/** Titre d'une offre : « Acompte puis solde à la livraison », « En 3 fois ». */
export function titreOffre(o: Pick<OffreEcheancier, 'mode' | 'nombre'>): string {
  return o.mode === 'ACOMPTE_SOLDE' ? 'Acompte puis solde à la livraison' : `En ${o.nombre} fois`;
}

/** Les versements doivent faire exactement le total : le serveur le garantit, l'écran le vérifie. */
export function sommeVersements(o: Pick<OffreEcheancier, 'versements'>): number {
  return o.versements.reduce((s, v) => s + v.montant, 0);
}
