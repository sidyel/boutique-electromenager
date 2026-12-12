/** Relation client du back-office (6f-3) : miroirs des DTO du serveur (`RelationClient`). */

export interface PageApi<T> {
  elements: T[];
  page: number;
  taille: number;
  totalElements: number;
  totalPages: number;
}

// ------------------------------------------------------------------------------------------------ clients et blocages

export interface Blocage {
  id: number;
  telephone: string;
  motif: string;
  bloquePar: string;
  dateBlocage: string;
  leve: boolean;
  motifLevee: string | null;
  levePar: string | null;
  dateLevee: string | null;
}

export interface LigneClient {
  id: number;
  prenom: string;
  nom: string;
  email: string;
  telephone: string | null;
  dateInscription: string;
  actif: boolean;
  nombreCommandes: number;
  totalCommandes: number;
  consentementMarketing: boolean;
  paiementLivraisonBloque: boolean;
}

export interface FicheClient {
  id: number;
  prenom: string;
  nom: string;
  email: string;
  emailVerifie: boolean;
  telephone: string | null;
  dateInscription: string;
  actif: boolean;
  consentementMarketing: boolean;
  dateConsentement: string | null;
  sourceConsentement: string | null;
  historiqueConsentement: { consentement: boolean; source: string; date: string }[];
  nombreCommandes: number;
  totalCommandes: number;
  commandes: { numero: string; statut: string; total: number; modePaiement: string; dateCreation: string }[];
  avis: { id: number; produitNom: string; note: number; statut: string; dateCreation: string }[];
  sav: { id: number; commandeNumero: string; motif: MotifSav; statut: StatutSav; dateCreation: string }[];
  blocageActif: Blocage | null;
  historiqueBlocages: Blocage[];
}

// ------------------------------------------------------------------------------------------------ avis

export type StatutAvis = 'EN_ATTENTE' | 'APPROUVE' | 'REJETE';

export interface AvisAdmin {
  id: number;
  version: number;
  produitId: number;
  produitNom: string;
  produitSlug: string;
  clientId: number | null;
  signature: string;
  note: number;
  titre: string | null;
  commentaire: string | null;
  photos: string[];
  achatVerifie: boolean;
  statut: StatutAvis;
  motifRejet: string | null;
  reponseBoutique: string | null;
  dateReponse: string | null;
  dateCreation: string;
  dateModeration: string | null;
}

export const LIBELLES_STATUT_AVIS: Record<StatutAvis, string> = {
  EN_ATTENTE: 'À modérer',
  APPROUVE: 'Approuvé',
  REJETE: 'Rejeté',
};

// ------------------------------------------------------------------------------------------------ SAV

export type MotifSav = 'DEFECTUEUX' | 'NON_CONFORME' | 'RETRACTATION' | 'GARANTIE';
export type ObjetSav = 'APPAREIL' | 'INSTALLATION' | 'ENTRETIEN';
export type GarantieSav = 'FABRICANT' | 'INSTALLATION' | 'HORS_GARANTIE';
export type StatutSav = 'OUVERTE' | 'PLANIFIEE' | 'EN_COURS' | 'EN_ATTENTE_CLIENT' | 'RESOLUE' | 'REFUSEE';

export const LIBELLES_MOTIF_SAV: Record<MotifSav, string> = {
  DEFECTUEUX: 'Produit défectueux',
  NON_CONFORME: 'Produit non conforme',
  RETRACTATION: 'Rétractation',
  GARANTIE: 'Garantie',
};

export const LIBELLES_OBJET_SAV: Record<ObjetSav, string> = {
  APPAREIL: 'Appareil',
  INSTALLATION: 'Installation',
  ENTRETIEN: 'Entretien',
};

export const LIBELLES_GARANTIE_SAV: Record<GarantieSav, string> = {
  FABRICANT: 'Garantie fabricant',
  INSTALLATION: 'Garantie installation',
  HORS_GARANTIE: 'Hors garantie',
};

export const LIBELLES_STATUT_SAV: Record<StatutSav, string> = {
  OUVERTE: 'Reçue',
  PLANIFIEE: 'Planifiée',
  EN_COURS: 'En cours',
  EN_ATTENTE_CLIENT: 'Attente du client',
  RESOLUE: 'Résolue',
  REFUSEE: 'Refusée',
};

/** Commande proposée à la saisie d'une demande (recherche par numéro, téléphone ou nom). */
export interface CommandeSav {
  id: number;
  numero: string;
  statut: string;
  nomClient: string;
  telephone: string;
  dateCreation: string;
  eligible: boolean;
  lignes: { id: number; nomProduit: string; sku: string; quantite: number }[];
}

export interface LigneSav {
  id: number;
  commandeNumero: string;
  clientNom: string;
  motif: MotifSav;
  statut: StatutSav;
  nombreMessages: number;
  creeeParEquipe: boolean;
  dateCreation: string;
  dateModification: string;
  objet: ObjetSav;
  payante: boolean;
  garantie: GarantieSav | null;
}

export interface MessageSav {
  id: number;
  nomAuteur: string;
  deLaBoutique: boolean;
  noteInterne: boolean;
  contenu: string;
  date: string;
}

export interface DetailSav {
  id: number;
  version: number;
  commandeId: number;
  commandeNumero: string;
  commandeStatut: string;
  clientId: number | null;
  clientNom: string;
  clientEmail: string;
  clientTelephone: string;
  ligne: { id: number; nomProduit: string; sku: string; quantite: number } | null;
  motif: MotifSav;
  description: string;
  photos: string[];
  statut: StatutSav;
  creeeParEquipe: boolean;
  messages: MessageSav[];
  dateCreation: string;
  dateModification: string;
  objet: ObjetSav;
  garantie: GarantieSav | null;
  garantieJusquAu: string | null;
  payante: boolean;
  montantEstime: number;
  motifRefus: string | null;
  photosClient: string[];
  passage: { rendezVousId: number; date: string; creneau: string; technicienId: number | null; technicien: string | null; etape: string | null } | null;
}

// ------------------------------------------------------------------------------------------------ conversions

export interface LigneConversion {
  id: number;
  commandeNumero: string;
  plateforme: 'META' | 'GOOGLE_ADS';
  evenement: string;
  idEvenement: string;
  statut: 'EN_ATTENTE' | 'ENVOYEE' | 'ECHOUEE' | 'ABANDONNEE';
  nombreTentatives: number;
  prochaineTentative: string | null;
  reponse: string | null;
  dateCreation: string;
  dateModification: string;
}

export interface PageConversions extends PageApi<LigneConversion> {
  resume: { enAttente: number; envoyees: number; echouees: number; abandonnees: number };
}

export const LIBELLES_STATUT_CONVERSION: Record<LigneConversion['statut'], string> = {
  EN_ATTENTE: 'En attente',
  ENVOYEE: 'Envoyée',
  ECHOUEE: 'Échouée (reprise automatique)',
  ABANDONNEE: 'Abandonnée',
};
