/** Pages et articles du back-office (6f-2) : miroirs des DTO du serveur (`ContenuAdmin`). */

export interface LignePage {
  id: number;
  slug: string;
  titre: string;
  publiee: boolean;
  aRelire: boolean;
  etat: 'PUBLIEE' | 'BROUILLON';
  dateModification: string;
}

export interface DetailPage {
  id: number;
  version: number;
  slug: string;
  titre: string;
  contenu: string;
  metaTitre: string | null;
  metaDescription: string | null;
  publiee: boolean;
  aRelire: boolean;
  etat: 'PUBLIEE' | 'BROUILLON';
  dateModification: string;
}

export interface ModelePage {
  slug: string;
  titre: string;
  existe: boolean;
}

export interface LigneArticle {
  id: number;
  slug: string;
  titre: string;
  publie: boolean;
  datePublication: string | null;
  nomAuteur: string;
  categorieNom: string | null;
  etat: 'PUBLIE' | 'BROUILLON';
  dateModification: string;
}

export interface ProduitLie {
  id: number;
  slug: string;
  nom: string;
}

export interface DetailArticle {
  id: number;
  version: number;
  slug: string;
  titre: string;
  extrait: string | null;
  contenu: string | null;
  imageCouverture: string | null;
  imageCouvertureIdPublic: string | null;
  categorieId: number | null;
  categorieNom: string | null;
  produits: ProduitLie[];
  nomAuteur: string;
  publie: boolean;
  datePublication: string | null;
  metaTitre: string | null;
  metaDescription: string | null;
  etat: 'PUBLIE' | 'BROUILLON';
  dateModification: string;
}

export interface ImageArticle {
  idPublic: string;
  url: string;
  largeur: number;
  hauteur: number;
}

export interface Apercu {
  html: string;
  caracteres: number;
}

/** Longueurs au-delà desquelles Google tronque l'affichage (environ). */
export const LONGUEUR_TITRE_GOOGLE = 60;
export const LONGUEUR_DESCRIPTION_GOOGLE = 160;

/** Adresse proposée à partir d'un titre : minuscules, sans accents, tirets. */
export function slugDepuis(titre: string): string {
  return titre
    .normalize('NFD')
    .replace(/[̀-ͯ]/g, '')
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/^-+|-+$/g, '')
    .slice(0, 100);
}
