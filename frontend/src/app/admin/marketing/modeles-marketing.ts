export type TypeCodePromo = 'POURCENTAGE' | 'MONTANT_FIXE' | 'LIVRAISON_OFFERTE';
export type EtatCodePromo = 'ACTIF' | 'PROGRAMME' | 'EXPIRE' | 'EPUISE' | 'INACTIF';

export const LIBELLES_TYPE: Record<TypeCodePromo, string> = {
  POURCENTAGE: 'Pourcentage',
  MONTANT_FIXE: 'Montant fixe (FCFA)',
  LIVRAISON_OFFERTE: 'Livraison offerte',
};

export const LIBELLES_ETAT_CODE: Record<EtatCodePromo, string> = {
  ACTIF: 'Actif',
  PROGRAMME: 'Programmé',
  EXPIRE: 'Expiré',
  EPUISE: 'Épuisé',
  INACTIF: 'Désactivé',
};

export interface LigneCodePromo {
  id: number;
  code: string;
  type: TypeCodePromo;
  valeur: number;
  dateDebut: string | null;
  dateFin: string | null;
  utilisationsMax: number | null;
  nombreUtilisations: number;
  actif: boolean;
  etat: EtatCodePromo;
}

export interface StatistiquesCodePromo {
  commandes: number;
  remiseTotale: number;
  chiffreAffaires: number;
}

export interface DetailCodePromo extends LigneCodePromo {
  autorisePacks: boolean;
  version: number;
  montantMinimum: number;
  utilisationsParClient: number | null;
  categories: { id: number; nom: string }[];
  statistiques: StatistiquesCodePromo;
}

export type EmplacementBanniere = 'ACCUEIL_CARROUSEL' | 'ACCUEIL_PROMO' | 'ENTETE_CATEGORIE' | 'TUNNEL_CONFIANCE' | 'PIED_DE_PAGE';
export type EtatBanniere = 'ACTIVE' | 'PROGRAMMEE' | 'TERMINEE' | 'INACTIVE';

export const LIBELLES_EMPLACEMENT: Record<EmplacementBanniere, string> = {
  ACCUEIL_CARROUSEL: 'Accueil — carrousel',
  ACCUEIL_PROMO: 'Accueil — bandeau promo',
  ENTETE_CATEGORIE: 'En-tête de catégorie',
  TUNNEL_CONFIANCE: 'Tunnel de commande',
  PIED_DE_PAGE: 'Pied de page',
};

export const LIBELLES_ETAT_BANNIERE: Record<EtatBanniere, string> = {
  ACTIVE: 'Affichée',
  PROGRAMMEE: 'Programmée',
  TERMINEE: 'Terminée',
  INACTIVE: 'Désactivée',
};

export interface LigneBanniere {
  id: number;
  emplacement: EmplacementBanniere;
  categorieId: number | null;
  categorieNom: string | null;
  imageOrdinateurUrl: string;
  imageMobileUrl: string;
  titre: string | null;
  position: number;
  actif: boolean;
  dateDebut: string | null;
  dateFin: string | null;
  etat: EtatBanniere;
}

export interface DetailBanniere extends LigneBanniere {
  version: number;
  imageOrdinateurIdPublic: string | null;
  imageMobileIdPublic: string | null;
  texteAlternatif: string;
  sousTitre: string | null;
  texteBouton: string | null;
  lien: string | null;
}

export interface ImageBanniere {
  idPublic: string;
  url: string;
  largeur: number;
  hauteur: number;
  format: 'ORDINATEUR' | 'MOBILE';
  formatConseille: string;
  avertissements: string[];
}

/** « 2026-12-01T09:00:00Z » → valeur d'un champ datetime-local (l'heure de Dakar est l'heure UTC). */
export function versChampDate(iso: string | null): string {
  return iso ? iso.slice(0, 16) : '';
}

/** Valeur d'un champ datetime-local → instant ISO (heure de Dakar = UTC). */
export function depuisChampDate(valeur: string): string | null {
  return valeur ? `${valeur}:00Z` : null;
}
