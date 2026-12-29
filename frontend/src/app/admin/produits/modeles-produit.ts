/** Types de l'API `/api/admin/produits` (miroir de `ProduitAdmin` côté serveur) et petites fonctions pures du formulaire. */

export type EtatProduit = 'NEUF' | 'RECONDITIONNE' | 'OCCASION';
export type TypeCaracteristique = 'TEXTE' | 'NOMBRE' | 'BOOLEEN' | 'LISTE';

export type ClasseLivraison = 'PETIT' | 'MOYEN' | 'VOLUMINEUX' | 'TRES_VOLUMINEUX';

export const LIBELLES_CLASSES_LIVRAISON: Record<ClasseLivraison, string> = {
  PETIT: 'Petit (mixeur, fer, ventilateur)',
  MOYEN: 'Moyen (micro-ondes, hotte)',
  VOLUMINEUX: 'Volumineux (split, cuisinière, lave-linge)',
  TRES_VOLUMINEUX: 'Très volumineux (grand réfrigérateur, armoire, chambre froide)',
};

export const LIBELLES_ETATS: Record<EtatProduit, string> = {
  NEUF: 'Neuf',
  RECONDITIONNE: 'Reconditionné',
  OCCASION: "D'occasion",
};

export interface VarianteDetail {
  id: number;
  sku: string;
  libelle: string;
  attributs: Record<string, string>;
  prix: number;
  prixBarre: number | null;
  stock: number;
  seuilAlerte: number;
  poidsGrammes: number | null;
  quantiteMax: number | null;
  gtin: string | null;
  mpn: string | null;
  actif: boolean;
  skuFige: boolean;
  raisonSkuFige: string | null;
  /** Valeurs propres à la variante (puissance, capacité…) : elles remplacent celles du produit. */
  caracteristiques: ValeurDetail[];
  classeLivraison: ClasseLivraison | null;
  /** Installation de cette variante (sa puissance) : celle du produit, une prestation propre, ou aucune. */
  installation?: InstallationVariante;
  /** Vendue sur commande quand le stock manque (si la vente sur commande est activée sur le site). */
  surCommande?: boolean;
  /** Délai d'approvisionnement en jours calendaires après l'acompte (1 à 90). */
  delaiSurCommandeJours?: number | null;
}

export interface InstallationVariante {
  mode: 'PRODUIT' | 'PRESTATION' | 'AUCUNE';
  prestationId: number | null;
  /** Une installation active est proposée en ligne pour cette variante. */
  active: boolean;
}

/** Prestation telle que listée par `/api/admin/prestations` (champs utiles à la fiche produit). */
export interface PrestationProposable {
  id: number;
  nom: string;
  prix: number;
  actif: boolean;
  puissanceCvMin: number | null;
  puissanceCvMax: number | null;
}

/** Valeur du choix d'installation d'une variante : « PRODUIT », « AUCUNE » ou l'identifiant d'une prestation. */
export function valeurInstallation(i: InstallationVariante | undefined): string {
  if (!i || i.mode === 'PRODUIT') return 'PRODUIT';
  if (i.mode === 'AUCUNE') return 'AUCUNE';
  return String(i.prestationId);
}

/** Corps `installation` de la modification d'une variante. */
export function corpsInstallation(valeur: string): { mode: string; prestationId?: number } {
  if (valeur === 'PRODUIT' || valeur === 'AUCUNE') return { mode: valeur };
  return { mode: 'PRESTATION', prestationId: Number(valeur) };
}

/**
 * Avertissement si la puissance de la variante (en CV, « 2,5 ») sort de la plage couverte par la prestation : un
 * 3 CV installé au tarif d'un 2,5 CV. Rien si l'une ou l'autre est inconnue.
 */
export function avertissementPuissance(puissance: string | undefined, prestation: PrestationProposable | undefined): string | null {
  if (!prestation || (prestation.puissanceCvMin === null && prestation.puissanceCvMax === null)) return null;
  const cv = Number((puissance ?? '').replace(',', '.').replace(/[^0-9.]/g, ''));
  if (!puissance || !Number.isFinite(cv) || cv <= 0) return null;
  const min = prestation.puissanceCvMin;
  const max = prestation.puissanceCvMax;
  if ((min === null || cv >= min) && (max === null || cv <= max)) return null;
  const f = (n: number) => String(n).replace('.', ',');
  const plage = min === null ? `jusqu'à ${f(max!)} CV` : max === null ? `à partir de ${f(min)} CV` : `de ${f(min)} à ${f(max)} CV`;
  return `« ${prestation.nom} » couvre ${plage}, mais cette variante fait ${f(cv)} CV : vérifiez la prestation.`;
}

/** Produit publié proposé comme remplaçant lors d'un retrait. */
export interface Remplacant {
  id: number;
  slug: string;
  nom: string;
  marque: string;
  prixMinimum: number | null;
  vignette: string | null;
}

/** Ce que le retrait donnera sur le site : 301 vers le remplaçant ou 410 (voir `ProduitAdmin.ApercuRetrait`). */
export interface ApercuRetrait {
  ancienneAdresse: string;
  autresAdresses: number;
  statutHttp: 301 | 410;
  adresseCible: string | null;
  remplacant: Remplacant | null;
  produitsRedirigesVersCeluiCi: number;
  explication: string;
}

export interface ValeurDetail {
  definitionId: number;
  valeur: string;
}

export interface ProduitDetail {
  id: number;
  version: number;
  slug: string;
  nom: string;
  actif: boolean;
  retire: boolean;
  dateRetrait: string | null;
  remplacantId: number | null;
  marqueId: number;
  categorieId: number;
  descriptionCourte: string | null;
  descriptionLongue: string | null;
  etat: EtatProduit;
  garantieMois: number;
  gtin: string | null;
  mpn: string | null;
  misEnAvant: boolean;
  metaTitre: string | null;
  metaDescription: string | null;
  prixMinimum: number | null;
  stockTotal: number | null;
  variantes: VarianteDetail[];
  caracteristiques: ValeurDetail[];
  nombreImages: number;
  manques: string[];
  dejaCommande: boolean;
  classeLivraison: ClasseLivraison | null;
  /** Prestation d'installation proposée avec ce produit (null = aucune). */
  prestationId: number | null;
  installationObligatoire: boolean;
  surDevis?: boolean;
}

export interface LigneProduit {
  id: number;
  version: number;
  slug: string;
  nom: string;
  marque: string;
  categorie: string;
  actif: boolean;
  retire: boolean;
  prixMinimum: number | null;
  stockTotal: number | null;
  nombreVariantes: number;
  vignette: string | null;
}

export interface PageProduits {
  elements: LigneProduit[];
  total: number;
  page: number;
  taille: number;
}

export interface DefinitionCaracteristique {
  id: number;
  cle: string;
  libelle: string;
  unite: string | null;
  type: TypeCaracteristique;
  groupe: string;
  options: string[] | null;
  herite: boolean;
  categorie: string;
  suggestions: string[];
}

export interface CategorieRef {
  id: number;
  nom: string;
  parentId: number | null;
  actif: boolean;
  chemin: string;
}

export interface MarqueRef {
  id: number;
  nom: string;
}

export interface Referentiel {
  categories: CategorieRef[];
  marques: MarqueRef[];
}

/** Statut d'un produit dans la liste : ce que voit le client. */
export function statutProduit(p: Pick<LigneProduit, 'actif' | 'retire'>): 'PUBLIE' | 'MASQUE' | 'RETIRE' | 'BROUILLON' {
  if (p.retire) return 'RETIRE';
  return p.actif ? 'PUBLIE' : 'MASQUE';
}

export const LIBELLES_STATUTS = { PUBLIE: 'Publié', MASQUE: 'Masqué', RETIRE: 'Retiré', BROUILLON: 'Brouillon' } as const;

// ------------------------------------------------------------------------------------------ publication groupée

/** Nombre maximal de produits par lot (même limite côté serveur). */
export const LOT_MAX = 200;

export type ActionGroupee = 'PUBLIER' | 'MASQUER';

export interface ElementGroupe {
  id: number;
  nom: string;
  slug: string;
}

/** `applique` faux : aperçu (rien n'a changé) ; vrai : résultat. */
export interface RapportGroupe {
  action: ActionGroupee;
  applique: boolean;
  traites: ElementGroupe[];
  dejaFaits: ElementGroupe[];
  refus: { id: number; nom: string; motifs: string[] }[];
  introuvables: number[];
}

// ------------------------------------------------------------------------------------------ aperçu Google

/** Longueurs conseillées (au-delà, Google coupe le texte) et maximales acceptées par le serveur. */
export const LONGUEURS_GOOGLE = {
  titre: { conseille: 60, max: 70 },
  description: { conseille: 155, max: 170 },
} as const;

export type EtatCompteur = 'ok' | 'long' | 'trop';

/** `ok` jusqu'à la longueur conseillée, `long` jusqu'au maximum (risque de coupure), `trop` au-delà (refusé). */
export function etatCompteur(longueur: number, conseille: number, max: number): EtatCompteur {
  if (longueur > max) return 'trop';
  return longueur > conseille ? 'long' : 'ok';
}

export interface ApercuGoogle {
  /** Titre tel qu'il apparaîtra : titre SEO (ou nom du produit) + nom du site. */
  titre: string;
  /** Adresse affichée sous le titre. */
  adresse: string;
  /** Description telle qu'elle apparaîtra (méta-description, sinon description courte). */
  description: string;
  longueurTitre: number;
  longueurDescription: number;
  etatTitre: EtatCompteur;
  etatDescription: EtatCompteur;
  /** Vrai si la description affichée vient de la description courte faute de méta-description. */
  descriptionDeSecours: boolean;
}

/** Construit l'aperçu de résultat Google, avec les mêmes règles que `SeoService` : « titre | nom du site ». */
export function apercuGoogle(
  saisie: { nom: string; slug: string; metaTitre: string; metaDescription: string; descriptionCourte: string },
  nomSite: string,
  urlSite: string,
): ApercuGoogle {
  const base = saisie.metaTitre.trim() || saisie.nom.trim();
  const titre = base ? `${base} | ${nomSite}` : nomSite;
  const meta = saisie.metaDescription.trim();
  const description = meta || saisie.descriptionCourte.trim();
  const hote = urlSite.replace(/^https?:\/\//, '').replace(/\/+$/, '');
  const longueurTitre = titre.length;
  return {
    titre,
    adresse: `${hote || 'votre-site.sn'} › produit › ${saisie.slug || '…'}`,
    description,
    longueurTitre,
    longueurDescription: description.length,
    // Le serveur limite le titre SEO à 70 caractères, mais Google coupe le titre complet (avec le nom du site) vers 60.
    etatTitre: etatCompteur(longueurTitre, LONGUEURS_GOOGLE.titre.conseille, LONGUEURS_GOOGLE.titre.max + nomSite.length + 3),
    etatDescription: etatCompteur(description.length, LONGUEURS_GOOGLE.description.conseille, LONGUEURS_GOOGLE.description.max),
    descriptionDeSecours: !meta && !!description,
  };
}

// ------------------------------------------------------------------------------------------ caractéristiques

/** Valeurs saisies dont la définition ne s'applique plus à la catégorie choisie (à signaler avant l'enregistrement). */
export function valeursInapplicables(
  valeurs: Record<number, string | undefined>,
  applicables: Pick<DefinitionCaracteristique, 'id'>[],
): number[] {
  const ids = new Set(applicables.map((d) => d.id));
  return Object.entries(valeurs)
    .filter(([id, valeur]) => (valeur ?? '').trim() !== '' && !ids.has(Number(id)))
    .map(([id]) => Number(id));
}

/** Pour l'envoi : toutes les valeurs applicables saisies (les vides sont omises, donc retirées côté serveur). */
export function valeursPourEnvoi(
  valeurs: Record<number, string | undefined>,
  applicables: Pick<DefinitionCaracteristique, 'id'>[],
): { definitionId: number; valeur: string }[] {
  return applicables
    .filter((d) => (valeurs[d.id] ?? '').trim() !== '')
    .map((d) => ({ definitionId: d.id, valeur: (valeurs[d.id] ?? '').trim() }));
}

/** Regroupe les définitions par groupe (« Puissance », « Confort »…) en gardant l'ordre reçu. */
export function grouper(definitions: DefinitionCaracteristique[]): { groupe: string; definitions: DefinitionCaracteristique[] }[] {
  const groupes = new Map<string, DefinitionCaracteristique[]>();
  for (const d of definitions) groupes.set(d.groupe, [...(groupes.get(d.groupe) ?? []), d]);
  return [...groupes].map(([groupe, defs]) => ({ groupe, definitions: defs }));
}

/** Slug conseillé depuis un nom : minuscules, sans accents, tirets (même règle que le serveur). */
export function slugDepuis(nom: string): string {
  return nom
    .normalize('NFD')
    .replace(/\p{M}+/gu, '')
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/^-+|-+$/g, '')
    .slice(0, 220);
}

// ------------------------------------------------------------------------------------------ import CSV

export interface ChangementImport {
  champ: string;
  avant: string | null;
  apres: string | null;
}

export interface LigneImport {
  ligne: number;
  sku: string;
  produit: string;
  statut: 'CREE' | 'MODIFIE' | 'INCHANGE' | 'ERREUR';
  changements: ChangementImport[];
  code: string | null;
  erreur: string | null;
}

export interface RapportImport {
  applique: boolean;
  empreinte: string;
  lignes: number;
  creees: number;
  modifiees: number;
  inchangees: number;
  erreurs: number;
  avertissements: string[];
  details: LigneImport[];
}

export const LIBELLES_STATUTS_IMPORT: Record<LigneImport['statut'], string> = {
  CREE: 'Création',
  MODIFIE: 'Modification',
  INCHANGE: 'Inchangé',
  ERREUR: 'Erreur',
};

/** Phrase de synthèse d'un rapport d'import. */
export function resumeImport(r: Pick<RapportImport, 'creees' | 'modifiees' | 'inchangees' | 'erreurs'>): string {
  const parties = [
    `${r.creees} à créer`,
    `${r.modifiees} à modifier`,
    `${r.inchangees} inchangée${r.inchangees > 1 ? 's' : ''}`,
    `${r.erreurs} en erreur`,
  ];
  return parties.join(' · ');
}

/** Réserve d'espace côté navigateur : l'import refuse au-delà (la limite réelle est celle du serveur et de nginx). */
export const TAILLE_MAX_IMPORT_OCTETS = 5 * 1024 * 1024;
