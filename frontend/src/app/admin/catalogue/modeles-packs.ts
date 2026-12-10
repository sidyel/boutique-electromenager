/** Modèles de `/api/admin/packs` et passage du formulaire à la requête. */
export interface LignePackAdmin {
  id: number;
  nom: string;
  slug: string;
  sku: string;
  prix: number;
  prixSepare: number;
  /** Nulle ou négative : le site n'affiche pas « Vous économisez ». */
  economie: number;
  stock: number;
  actif: boolean;
  visible: boolean;
  disponible: boolean;
  vendus: number;
}

export interface ElementPackAdmin {
  varianteId: number | null;
  prestationId: number | null;
  quantite: number;
  nom: string;
  sku: string;
  prixUnitaire: number;
  stock: number | null;
}

export interface ChoixPack {
  varianteId: number | null;
  prestationId: number | null;
  nom: string;
  sku: string;
  prix: number;
  stock: number | null;
}

export interface ApercuPack {
  lignes: { nom: string; quantite: number; prixSepare: number; prixVentile: number; total: number; prestation: boolean }[];
  prixSepare: number;
  economie: number;
  stock: number;
}

export interface DetailPack {
  id: number;
  version: number;
  nom: string;
  slug: string;
  sku: string;
  descriptionCourte: string | null;
  description: string | null;
  prix: number;
  actif: boolean;
  dateDebut: string | null;
  dateFin: string | null;
  dureeCreneaux: number;
  metaTitre: string | null;
  metaDescription: string | null;
  elements: ElementPackAdmin[];
  photos: { id: number; url: string; texteAlternatif: string | null }[];
  apercu: ApercuPack;
  commandes: number;
}

export interface FormulairePack {
  nom: string;
  slug: string;
  sku: string;
  descriptionCourte: string;
  description: string;
  prix: number;
  actif: boolean;
  /** Valeur d'un champ `datetime-local` (heure de Dakar = UTC), ou vide. */
  dateDebut: string;
  dateFin: string;
  dureeCreneaux: number;
  metaTitre: string;
  metaDescription: string;
  elements: ElementPackAdmin[];
}

export function formulaireVide(): FormulairePack {
  return {
    nom: '', slug: '', sku: '', descriptionCourte: '', description: '', prix: 0, actif: false,
    dateDebut: '', dateFin: '', dureeCreneaux: 1, metaTitre: '', metaDescription: '', elements: [],
  };
}

export function formulaireDe(d: DetailPack): FormulairePack {
  return {
    nom: d.nom,
    slug: d.slug,
    sku: d.sku,
    descriptionCourte: d.descriptionCourte ?? '',
    description: d.description ?? '',
    prix: d.prix,
    actif: d.actif,
    dateDebut: d.dateDebut?.slice(0, 16) ?? '',
    dateFin: d.dateFin?.slice(0, 16) ?? '',
    dureeCreneaux: d.dureeCreneaux,
    metaTitre: d.metaTitre ?? '',
    metaDescription: d.metaDescription ?? '',
    elements: d.elements.map((e) => ({ ...e })),
  };
}

export function referenceElement(e: { varianteId: number | null; prestationId: number | null }): string {
  return e.varianteId ? `v${e.varianteId}` : `p${e.prestationId}`;
}

export function corpsPack(f: FormulairePack, version: number | null) {
  const texte = (valeur: string) => valeur.trim() || null;
  const date = (valeur: string) => (valeur ? `${valeur}:00Z` : null);
  return {
    nom: f.nom.trim(),
    slug: texte(f.slug),
    sku: f.sku.trim().toUpperCase(),
    descriptionCourte: texte(f.descriptionCourte),
    description: texte(f.description),
    prix: f.prix,
    actif: f.actif,
    dateDebut: date(f.dateDebut),
    dateFin: date(f.dateFin),
    dureeCreneaux: f.dureeCreneaux,
    metaTitre: texte(f.metaTitre),
    metaDescription: texte(f.metaDescription),
    elements: f.elements.map((e) => ({ varianteId: e.varianteId, prestationId: e.prestationId, quantite: e.quantite })),
    version,
  };
}
