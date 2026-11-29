/** Types de l'API `/api/admin/stock` (voir `StockAdmin.java`). */

export type EtatStock = 'NORMAL' | 'FAIBLE' | 'RUPTURE';

export interface LigneStock {
  varianteId: number;
  produitId: number;
  produit: string;
  slug: string;
  libelle: string;
  sku: string;
  gtin: string | null;
  /** Quantité vendable (déjà diminuée des réservations). */
  stock: number;
  /** Quantité des commandes en cours, pas encore expédiées. */
  reserve: number;
  /** stock + réserve : ce qu'on doit trouver en comptant les étagères. */
  physique: number;
  seuilAlerte: number;
  actif: boolean;
  etat: EtatStock;
}

export interface PageStock {
  lignes: LigneStock[];
  total: number;
  page: number;
  taille: number;
  enRupture: number;
  stockFaible: number;
}

export type TypeMouvement = 'ENTREE' | 'SORTIE_VENTE' | 'AJUSTEMENT' | 'RETOUR' | 'ANNULATION';

export interface MouvementStock {
  id: number;
  date: string;
  type: TypeMouvement;
  quantite: number;
  stockApres: number;
  motif: string | null;
  auteur: string;
  commande: string | null;
}

export interface PageMouvements {
  mouvements: MouvementStock[];
  total: number;
  page: number;
  taille: number;
}

export interface ResultatStock {
  ligne: LigneStock;
  variation: number;
  enregistre: boolean;
  message: string;
}

export type FiltreStock = 'tous' | 'faible' | 'rupture';
export type ModeStock = 'reception' | 'inventaire' | 'ajustement';

export const LIBELLES_MOUVEMENTS: Record<TypeMouvement, string> = {
  ENTREE: 'Réception',
  SORTIE_VENTE: 'Vente',
  AJUSTEMENT: 'Ajustement',
  RETOUR: 'Retour client',
  ANNULATION: 'Commande annulée',
};

/** Motifs d'ajustement proposés d'un toucher (l'auteur peut les compléter). */
export const MOTIFS_AJUSTEMENT = ['Casse', 'Perte', 'Vol', 'Erreur de saisie', 'Retrouvé en rayon'];
