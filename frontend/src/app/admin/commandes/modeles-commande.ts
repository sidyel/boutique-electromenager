/** Miroirs des réponses de `/api/admin/commandes` (6b). */

export type StatutCommande =
  | 'EN_ATTENTE_PAIEMENT'
  | 'EN_ATTENTE_CONFIRMATION'
  | 'CONFIRMEE'
  | 'PAYEE'
  | 'EN_PREPARATION'
  | 'EXPEDIEE'
  | 'LIVREE'
  | 'ANNULEE'
  | 'REMBOURSEE';

export const LIBELLES_STATUTS: Record<StatutCommande, string> = {
  EN_ATTENTE_PAIEMENT: 'En attente de paiement',
  EN_ATTENTE_CONFIRMATION: 'À confirmer',
  CONFIRMEE: 'Confirmée',
  PAYEE: 'Payée',
  EN_PREPARATION: 'En préparation',
  EXPEDIEE: 'Expédiée',
  LIVREE: 'Livrée',
  ANNULEE: 'Annulée',
  REMBOURSEE: 'Remboursée',
};

export type MotifAnnulation = 'CLIENT_INJOIGNABLE' | 'FAUX_NUMERO' | 'CLIENT_A_ANNULE' | 'RUPTURE' | 'AUTRE';

/** Motifs proposés au service client (le motif « délai dépassé » est réservé à l'annulation automatique). */
export const MOTIFS_ANNULATION: { code: MotifAnnulation; libelle: string }[] = [
  { code: 'CLIENT_INJOIGNABLE', libelle: 'Client injoignable' },
  { code: 'FAUX_NUMERO', libelle: 'Faux numéro' },
  { code: 'CLIENT_A_ANNULE', libelle: 'Le client a annulé' },
  { code: 'RUPTURE', libelle: 'Rupture de stock' },
  { code: 'AUTRE', libelle: 'Autre (à préciser)' },
];

export interface ResumeCommande {
  numero: string;
  dateCreation: string;
  expireLe: string | null;
  statut: StatutCommande;
  nomClient: string | null;
  telephone: string;
  email: string | null;
  modeLivraison: string;
  modePaiement: string;
  total: number;
}

export interface PageCommandes {
  elements: ResumeCommande[];
  page: number;
  taille: number;
  totalElements: number;
  totalPages: number;
}

export interface AutreCommande {
  numero: string;
  date: string;
  statut: StatutCommande;
  total: number;
  motifAnnulation: string | null;
}

export interface HistoriqueClient {
  autres: number;
  livrees: number;
  annulees: number;
  injoignables: number;
  faussesAdresses: number;
  enCours: number;
  recentes: AutreCommande[];
}

export interface DetailCommande {
  numero: string;
  dateCreation: string;
  expireLe: string | null;
  statut: StatutCommande;
  nomClient: string | null;
  emailClient: string | null;
  modeLivraison: string;
  modePaiement: string;
  adresse: string | null;
  sousTotal: number;
  fraisLivraison: number;
  remise: number;
  total: number;
  codePromo: string | null;
  motifAnnulation: string | null;
  precisionAnnulation: string | null;
  lignes: { nom: string; variante: string; sku: string; quantite: number; prixUnitaire: number; total: number }[];
  historique: { date: string; ancienStatut: StatutCommande | null; nouveauStatut: StatutCommande; auteur: string; commentaire: string | null }[];
  client: HistoriqueClient;
  contact: { telephone: string; lienAppel: string; lienWhatsapp: string; messageWhatsapp: string };
}

/** Un numéro déjà annulé pour « injoignable » ou « faux numéro » mérite d'être signalé avant de confirmer. */
export function niveauAlerte(h: HistoriqueClient): 'aucun' | 'prudence' | 'risque' {
  if (h.faussesAdresses > 0 || h.injoignables >= 2) return 'risque';
  if (h.injoignables > 0 || h.annulees > h.livrees) return 'prudence';
  return 'aucun';
}
