import { Creneau } from '../noyau/rendez-vous/modeles-rendez-vous';

/** Miroir de `InterventionDto` côté serveur. */
export type Etape = 'EN_ROUTE' | 'SUR_PLACE' | 'TERMINEE' | 'IMPOSSIBLE';
export type TypeAction = 'EN_ROUTE' | 'ARRIVE' | 'TERMINER' | 'IMPOSSIBLE';
export type Moment = 'AVANT' | 'APRES';
/** Sur place : espèces, ou paiement mobile sur un numéro de la boutique. */
export type Moyen = 'ESPECES' | 'WAVE_LIVREUR' | 'ORANGE_MONEY_LIVREUR';
export type MotifEcart = 'MONNAIE_MANQUANTE' | 'ARTICLE_CONTESTE' | 'REMISE_ACCORDEE' | 'AUTRE';

export interface Intervention {
  id: number;
  numero: string;
  date: string;
  creneau: Creneau;
  dureeCreneaux: number;
  client: string;
  telephone: string;
  adresse: string | null;
  zone: string;
  appareils: { nom: string; variante: string | null; quantite: number }[];
  prestations: { nom: string; inclus: string | null; quantite: number }[];
  /** Montant de la commande à encaisser sur place (paiement à la livraison), 0 sinon. */
  aEncaisser: number;
  confirmee: boolean;
  etape: Etape | null;
  signataire: string | null;
  motif: string | null;
  supplements: { nom: string; unite: string; quantite: number; prixUnitaire: number; total: number }[];
  photos: { cle: string; moment: Moment; url: string }[];
  /** Les suppléments listés sont prévus au devis, déjà comptés dans son total. */
  surDevis?: boolean;
}

export interface SupplementCatalogue {
  id: number;
  nom: string;
  unite: string;
  prix: number;
}

export interface Tournee {
  genereLe: string;
  interventions: Intervention[];
  supplements: SupplementCatalogue[];
  marchands: Marchands;
}

/** Numéros marchands de la boutique ; null : moyen non proposé sur place. */
export interface Marchands {
  wave: string | null;
  orangeMoney: string | null;
}

export interface ActionEnvoyee {
  cle: string;
  type: TypeAction;
  faiteLe: string;
  signataire?: string;
  atteste?: boolean;
  supplements?: { supplementId: number; quantite: number }[];
  montantCommande?: number;
  montantSupplements?: number;
  moyen?: Moyen;
  motifEcart?: MotifEcart;
  motifEcartPrecision?: string;
  motif?: string;
}

export const LIBELLES_ETAPE: Record<Etape, string> = {
  EN_ROUTE: 'En route',
  SUR_PLACE: 'Sur place',
  TERMINEE: 'Terminée',
  IMPOSSIBLE: 'Impossible',
};

export const LIBELLES_ACTION: Record<TypeAction, string> = {
  EN_ROUTE: 'En route',
  ARRIVE: 'Arrivé',
  TERMINER: 'Terminé',
  IMPOSSIBLE: 'Intervention impossible',
};

const ETAPE_APRES: Record<TypeAction, Etape> = {
  EN_ROUTE: 'EN_ROUTE',
  ARRIVE: 'SUR_PLACE',
  TERMINER: 'TERMINEE',
  IMPOSSIBLE: 'IMPOSSIBLE',
};

/** Étape à afficher : celle du serveur, avancée par les actions encore en attente (les refusées ne comptent pas). */
export function etapeAffichee(etape: Etape | null, enAttente: { type: TypeAction; echec?: string }[]): Etape | null {
  return enAttente.filter((a) => !a.echec).reduce<Etape | null>((_, a) => ETAPE_APRES[a.type], etape);
}

/** Identifiant unique d'une action ou d'une photo (`randomUUID` n'existe que sur une page sécurisée). */
export function nouvelleCle(): string {
  if (typeof crypto.randomUUID === 'function') return crypto.randomUUID();
  const o = crypto.getRandomValues(new Uint8Array(16));
  o[6] = (o[6] & 0x0f) | 0x40;
  o[8] = (o[8] & 0x3f) | 0x80;
  const h = Array.from(o, (x) => x.toString(16).padStart(2, '0')).join('');
  return `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20)}`;
}
