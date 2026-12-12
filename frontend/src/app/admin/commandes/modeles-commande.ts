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
  lignes: { nom: string; variante: string; sku: string; quantite: number; prixUnitaire: number; total: number; pack?: string | null }[];
  historique: { date: string; ancienStatut: StatutCommande | null; nouveauStatut: StatutCommande; auteur: string; commentaire: string | null }[];
  client: HistoriqueClient;
  contact: { telephone: string; lienAppel: string; lienWhatsapp: string; messageWhatsapp: string };
  facture: FactureFiche | null;
  avoirs: { numero: string; date: string; motif: string; totalTtc: number }[];
  /** `montant` : écart d'encaissement restant à régulariser (0 : rien). */
  ecart: { montant: number; regulariseLe: string | null; perteMontant: number | null; perteMotif: string | null; perteLe: string | null };
  paiements: { id: number; fournisseur: string; statut: string; montant: number; montantARembourser: number | null }[];
  remises: { id: number; avoir: string; montant: number; statut: string }[];
  /** Factures complémentaires (suppléments sur place), chacune avec ses avoirs. */
  /** Devis avec acompte : seul le versement confirme la commande. */
  acompteAttendu?: boolean;
  complementaires?: { facture: FactureFiche; avoirs: { numero: string; date: string; motif: string; totalTtc: number }[] }[];
}

/** Écart clôturé en perte : consultable, repris dans l'export comptable. */
export interface EcartCloture {
  numero: string;
  nomClient: string | null;
  total: number;
  montantRecu: number;
  perte: number;
  motif: string;
  cloturePar: string;
  clotureLe: string;
}

/** Argent à remettre (ou déjà remis) au client en main propre. */
export interface RemiseClient {
  id: number;
  numeroCommande: string;
  nomClient: string | null;
  avoir: string;
  montant: number;
  statut: 'A_REMETTRE' | 'REMIS';
  dateCreation: string;
  montantRemis: number | null;
  moyen: string | null;
  moyenPrecision: string | null;
  remisPar: string | null;
  dateRemise: string | null;
}

export const LIBELLES_MOYENS_REMISE: Record<string, string> = {
  ESPECES: 'Espèces',
  WAVE: 'Wave',
  ORANGE_MONEY: 'Orange Money',
  AUTRE: 'Autre',
};

/** Ligne de facture avec ce qui a déjà été crédité (la livraison est une ligne de type `LIVRAISON`, sans stock). */
export interface LigneFacture {
  rang: number;
  type: 'ARTICLE' | 'LIVRAISON' | 'PRESTATION' | 'SUPPLEMENT' | 'FRAIS' | 'LIBRE';
  designation: string;
  sku: string | null;
  quantite: number;
  deja: number;
  restante: number;
  prixUnitaireTtc: number;
  totalTtc: number;
}

export interface FactureFiche {
  numero: string;
  totalTtc: number;
  lignes: LigneFacture[];
}

/** Réponse d'un retour client (`POST …/retour-client`). */
export interface ResultatRetour {
  avoir: { numero: string; totalTtc: number };
  remisEnStock: boolean;
  argentARendre: number;
  remboursement: 'AUCUN' | 'PAIEMENT_A_REMBOURSER' | 'A_REMETTRE_AU_CLIENT';
  paiementId: number | null;
  ecartRestant: number;
}

export interface ResultatRegularisation {
  numero: string;
  ecartRestant: number;
  regularise: boolean;
  avoir: { numero: string; totalTtc: number } | null;
  surplusARendre: number;
}

export interface LigneRetour {
  rang: number;
  quantite: number;
}

/**
 * Corps d'un retour : seules les lignes dont la quantité est positive sont envoyées ; `total` crédite tout le restant.
 * Fonction pure, testée : c'est elle qui décide de ce qui part au serveur.
 */
export function corpsRetour(
  motif: string,
  quantites: Record<number, number>,
  remettreEnStock: boolean | null,
  toutCrediter = false,
): { motif: string; total?: boolean; lignes?: LigneRetour[]; remettreEnStock?: boolean } {
  const corps: { motif: string; total?: boolean; lignes?: LigneRetour[]; remettreEnStock?: boolean } = { motif: motif.trim() };
  if (toutCrediter) {
    corps.total = true;
  } else {
    corps.lignes = Object.entries(quantites)
      .map(([rang, quantite]) => ({ rang: Number(rang), quantite }))
      .filter((l) => l.quantite > 0);
  }
  if (remettreEnStock !== null) corps.remettreEnStock = remettreEnStock;
  return corps;
}

/** Un numéro déjà annulé pour « injoignable » ou « faux numéro » mérite d'être signalé avant de confirmer. */
export function niveauAlerte(h: HistoriqueClient): 'aucun' | 'prudence' | 'risque' {
  if (h.faussesAdresses > 0 || h.injoignables >= 2) return 'risque';
  if (h.injoignables > 0 || h.annulees > h.livrees) return 'prudence';
  return 'aucun';
}

/** Pièce de la liste des factures et avoirs (les avoirs sont en négatif). */
export interface PieceComptable {
  type: 'FACTURE' | 'AVOIR';
  numero: string;
  dateEmission: string;
  numeroCommande: string;
  factureOrigine: string | null;
  client: string;
  totalTtc: number;
  totalHt: number;
  totalTva: number;
  modePaiement: string;
}

export interface PagePieces {
  elements: PieceComptable[];
  page: number;
  taille: number;
  totalElements: number;
  totalPages: number;
  totalFactures: number;
  totalAvoirs: number;
}

export interface EcartAFaire {
  numero: string;
  nomClient: string | null;
  total: number;
  montantRecu: number;
  ecart: number;
  motif: string | null;
  motifPrecision: string | null;
  encaissePar: string | null;
  dateEncaissement: string | null;
}

export const LIBELLES_MOTIFS_ECART: Record<string, string> = {
  MONNAIE_MANQUANTE: 'Monnaie manquante',
  ARTICLE_CONTESTE: 'Article contesté',
  REMISE_ACCORDEE: 'Remise accordée',
  AUTRE: 'Autre',
};
