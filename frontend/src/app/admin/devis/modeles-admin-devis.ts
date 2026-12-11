import { LigneDevis, StatutDevis, TYPES_PROJET } from '../../noyau/devis/modeles-devis';

export const LIBELLES_STATUT_DEMANDE: Record<string, string> = {
  NOUVELLE: 'Nouvelle',
  VISITE_PLANIFIEE: 'Visite planifiée',
  DEVIS_ENVOYE: 'Devis envoyé',
  ACCEPTEE: 'Acceptée',
  REFUSEE: 'Refusée',
  EXPIREE: 'Expirée',
  CLOSE: 'Close',
};

export function libelleProjet(valeur: string): string {
  return TYPES_PROJET.find((t) => t.valeur === valeur)?.libelle ?? valeur;
}

export interface ResumeDemande {
  id: number;
  reference: string;
  statut: string;
  typeProjet: string;
  nom: string;
  telephone: string;
  zone: string | null;
  date: string;
  photos: number;
}

export interface FicheDemande {
  id: number;
  reference: string;
  statut: string;
  typeProjet: string;
  produit: string | null;
  longueurCm: number | null;
  largeurCm: number | null;
  hauteurCm: number | null;
  volumeM3: number | null;
  temperature: string | null;
  temperatureDegres: number | null;
  usage: string | null;
  zoneId: number | null;
  zone: string | null;
  ville: string | null;
  quartier: string | null;
  adresse: string | null;
  delaiSouhaite: string | null;
  message: string | null;
  nom: string;
  telephone: string;
  email: string | null;
  date: string;
  photos: { cle: string; url: string }[];
}

export interface Visite {
  id: number;
  demandeId: number;
  reference: string;
  statut: 'PREVUE' | 'FAITE' | 'ANNULEE';
  date: string;
  creneau: 'MATIN' | 'APRES_MIDI';
  technicienId: number | null;
  technicien: string | null;
  zone: string;
  nom: string;
  telephone: string;
  adresse: string;
  prix: number;
  deductible: boolean;
  regleLe: string | null;
  compteRendu: string | null;
}

export interface ResumeDevis {
  id: number;
  numero: string;
  statut: StatutDevis;
  remplace: boolean;
  nom: string;
  objet: string;
  total: number;
  valableJusqua: string | null;
  date: string;
}

export interface Demande {
  demande: FicheDemande;
  visites: Visite[];
  devis: ResumeDevis[];
}

export interface Statistiques {
  envoyes: number;
  acceptes: number;
  tauxAcceptation: number | null;
  montantMoyen: number;
  delaiReponseHeures: number | null;
}

export interface Reglages {
  validiteJours: number;
  acomptePourcent: number;
  visitePrix: number;
  visiteDeductible: boolean;
  conditions: string;
  version: number;
}

export interface VueDevis {
  id: number;
  numero: string;
  demandeId: number | null;
  statut: StatutDevis;
  remplace: boolean;
  nom: string;
  telephone: string;
  email: string | null;
  zoneId: number;
  quartier: string;
  ville: string;
  adresse: string | null;
  objet: string;
  remise: number;
  total: number;
  acomptePourcent: number;
  acompte: number;
  validiteJours: number;
  conditions: string | null;
  dureeCreneaux: number;
  valableJusqua: string | null;
  signataire: string | null;
  motifRefus: string | null;
  commandeNumero: string | null;
  lien: string | null;
  lignes: LigneDevis[];
  versions: { id: number; numero: string; statut: StatutDevis; remplace: boolean; total: number }[];
}

export interface ChoixLigne {
  type: 'PRODUIT' | 'PRESTATION' | 'SUPPLEMENT';
  id: number;
  nom: string;
  code: string;
  prix: number;
  stock: number | null;
}

export interface LigneEditee {
  type: LigneDevis['type'];
  varianteId: number | null;
  prestationId: number | null;
  supplementId: number | null;
  designation: string;
  prixUnitaire: number;
  quantite: number;
}

export interface FormulaireDevis {
  demandeId: number | null;
  nom: string;
  telephone: string;
  email: string;
  zoneId: number | null;
  ville: string;
  quartier: string;
  adresse: string;
  objet: string;
  remise: number;
  acomptePourcent: number | null;
  validiteJours: number | null;
  conditions: string;
  dureeCreneaux: number;
  lignes: LigneEditee[];
}

export function formulaireVide(): FormulaireDevis {
  return {
    demandeId: null,
    nom: '',
    telephone: '',
    email: '',
    zoneId: null,
    ville: 'Dakar',
    quartier: '',
    adresse: '',
    objet: '',
    remise: 0,
    acomptePourcent: null,
    validiteJours: null,
    conditions: '',
    dureeCreneaux: 1,
    lignes: [],
  };
}

export function formulaireDepuisDemande(d: FicheDemande): FormulaireDevis {
  return {
    ...formulaireVide(),
    demandeId: d.id,
    nom: d.nom,
    telephone: d.telephone,
    email: d.email ?? '',
    zoneId: d.zoneId,
    ville: d.ville ?? d.zone ?? 'Dakar',
    quartier: d.quartier ?? '',
    adresse: d.adresse ?? '',
    objet: libelleProjet(d.typeProjet),
  };
}

export function formulaireDepuisDevis(v: VueDevis): FormulaireDevis {
  return {
    demandeId: v.demandeId,
    nom: v.nom,
    telephone: v.telephone,
    email: v.email ?? '',
    zoneId: v.zoneId,
    ville: v.ville,
    quartier: v.quartier,
    adresse: v.adresse ?? '',
    objet: v.objet,
    remise: v.remise,
    acomptePourcent: v.acomptePourcent,
    validiteJours: v.validiteJours,
    conditions: v.conditions ?? '',
    dureeCreneaux: v.dureeCreneaux,
    lignes: v.lignes.map((l) => ({
      type: l.type,
      varianteId: l.varianteId,
      prestationId: l.prestationId,
      supplementId: l.supplementId,
      designation: [l.designation, l.libelleVariante].filter(Boolean).join(' – '),
      prixUnitaire: l.prixUnitaire,
      quantite: l.quantite,
    })),
  };
}

export function corpsDevis(f: FormulaireDevis): Record<string, unknown> {
  const vide = (v: string) => v.trim() || null;
  return {
    ...f,
    email: vide(f.email),
    adresse: vide(f.adresse),
    conditions: vide(f.conditions),
    // Les lignes du catalogue gardent le libellé du catalogue : seules les lignes saisies à la main envoient le leur
    lignes: f.lignes.map((l) => ({
      ...l,
      designation: l.type === 'LIBRE' || l.type === 'FRAIS' ? l.designation : null,
    })),
  };
}

export function totalLignes(f: FormulaireDevis): number {
  return f.lignes.reduce((somme, l) => somme + (l.prixUnitaire || 0) * (l.quantite || 0), 0) - (f.remise || 0);
}
