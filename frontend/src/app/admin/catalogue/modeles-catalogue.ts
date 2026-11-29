/** Types des API d'administration de la structure du catalogue (6d) : catégories, marques, caractéristiques, collections. */

// ---------------------------------------------------------------------------------------------- catégories

export interface NoeudCategorie {
  id: number;
  version: number;
  nom: string;
  slug: string;
  parentId: number | null;
  actif: boolean;
  position: number;
  produits: number;
  produitsPublies: number;
}

export interface DetailCategorie {
  id: number;
  version: number;
  nom: string;
  slug: string;
  parentId: number | null;
  description: string | null;
  imageUrl: string | null;
  banniereUrl: string | null;
  actif: boolean;
  position: number;
  metaTitre: string | null;
  metaDescription: string | null;
  texteSeo: string | null;
  categorieGoogle: string | null;
  produits: number;
  sousCategories: number;
  definitions: number;
  /** Où redirigera (301) l'adresse si on désactive la catégorie ; null : 410 (aucune parente active). */
  adresseSiDesactivee: string | null;
}

/** Une catégorie de l'arbre, avec sa profondeur (pour l'indentation). */
export interface LigneArbre {
  noeud: NoeudCategorie;
  profondeur: number;
  /** Frères (même parent) dans l'ordre d'affichage : sert aux boutons monter/descendre. */
  freres: number[];
}

/** Aplatit les catégories en arbre ordonné (parents avant enfants, frères par position). */
export function construireArbre(noeuds: NoeudCategorie[]): LigneArbre[] {
  const enfants = new Map<number | null, NoeudCategorie[]>();
  for (const n of noeuds) {
    const liste = enfants.get(n.parentId) ?? [];
    liste.push(n);
    enfants.set(n.parentId, liste);
  }
  for (const liste of enfants.values()) liste.sort((a, b) => a.position - b.position || a.nom.localeCompare(b.nom, 'fr'));
  const lignes: LigneArbre[] = [];
  const visiter = (parent: number | null, profondeur: number): void => {
    const freres = enfants.get(parent) ?? [];
    const ids = freres.map((f) => f.id);
    for (const n of freres) {
      lignes.push({ noeud: n, profondeur, freres: ids });
      visiter(n.id, profondeur + 1);
    }
  };
  visiter(null, 0);
  return lignes;
}

// ---------------------------------------------------------------------------------------------- marques

export interface LigneMarque {
  id: number;
  version: number;
  nom: string;
  slug: string;
  logoUrl: string | null;
  produits: number;
}

export interface DetailMarque {
  id: number;
  version: number;
  nom: string;
  slug: string;
  logoUrl: string | null;
  description: string | null;
  metaTitre: string | null;
  metaDescription: string | null;
  produits: number;
}

// ---------------------------------------------------------------------------------------------- caractéristiques

export type TypeCaracteristique = 'TEXTE' | 'NOMBRE' | 'BOOLEEN' | 'LISTE';

export const LIBELLES_TYPES: Record<TypeCaracteristique, string> = {
  TEXTE: 'Texte',
  NOMBRE: 'Nombre',
  BOOLEEN: 'Oui / non',
  LISTE: 'Liste de choix',
};

export interface LigneDefinition {
  id: number;
  version: number;
  categorieId: number;
  categorie: string;
  herite: boolean;
  cle: string;
  libelle: string;
  unite: string | null;
  type: TypeCaracteristique;
  groupe: string;
  filtrable: boolean;
  cleRecherche: boolean;
  ordre: number;
  ordreCarte: number | null;
  libelleCourt: string | null;
  options: string[] | null;
  /** Valeurs saisies sur les produits. */
  valeurs: number;
  produits: number;
}

// ---------------------------------------------------------------------------------------------- collections

export type EtatCollection = 'ACTIVE' | 'PROGRAMMEE' | 'TERMINEE' | 'INACTIVE';

export const LIBELLES_ETATS: Record<EtatCollection, string> = {
  ACTIVE: 'En ligne',
  PROGRAMMEE: 'Programmée',
  TERMINEE: 'Terminée',
  INACTIVE: 'Désactivée',
};

export interface LigneCollection {
  id: number;
  titre: string;
  slug: string;
  actif: boolean;
  indexable: boolean;
  dateDebut: string | null;
  dateFin: string | null;
  etat: EtatCollection;
  produits: number;
}

export interface ProduitCollection {
  id: number;
  slug: string;
  nom: string;
  marque: string;
  prixMinimum: number | null;
  actif: boolean;
  enStock: boolean;
}

export interface DetailCollection {
  id: number;
  version: number;
  titre: string;
  slug: string;
  description: string | null;
  actif: boolean;
  indexable: boolean;
  dateDebut: string | null;
  dateFin: string | null;
  metaTitre: string | null;
  metaDescription: string | null;
  etat: EtatCollection;
  produits: ProduitCollection[];
}

export interface ProduitRecherche {
  id: number;
  slug: string;
  nom: string;
  marque: string;
  prixMinimum: number | null;
  enStock: boolean;
}

/** `datetime-local` (heure locale du navigateur) ↔ instant ISO envoyé au serveur. */
export function versChampDate(iso: string | null): string {
  if (!iso) return '';
  const d = new Date(iso);
  const deux = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${deux(d.getMonth() + 1)}-${deux(d.getDate())}T${deux(d.getHours())}:${deux(d.getMinutes())}`;
}

export function depuisChampDate(valeur: string): string | null {
  return valeur ? new Date(valeur).toISOString() : null;
}
