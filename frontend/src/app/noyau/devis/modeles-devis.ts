import { AttributionCommande } from '../api/modeles';

export type TypeProjet = 'CHAMBRE_FROIDE' | 'CLIMATISATION' | 'EQUIPEMENT' | 'AUTRE';

export const TYPES_PROJET: { valeur: TypeProjet; libelle: string }[] = [
  { valeur: 'CHAMBRE_FROIDE', libelle: 'Chambre froide' },
  { valeur: 'CLIMATISATION', libelle: 'Climatisation d’un local' },
  { valeur: 'EQUIPEMENT', libelle: 'Équipement professionnel' },
  { valeur: 'AUTRE', libelle: 'Autre projet' },
];

export interface DemandeDevis {
  typeProjet: TypeProjet;
  produitId: number | null;
  longueurCm: number | null;
  largeurCm: number | null;
  hauteurCm: number | null;
  volumeM3: number | null;
  temperature: 'POSITIVE' | 'NEGATIVE' | null;
  temperatureDegres: number | null;
  usage: string | null;
  zoneId: number;
  ville: string | null;
  quartier: string | null;
  adresse: string | null;
  delaiSouhaite: string | null;
  message: string | null;
  nom: string;
  telephone: string;
  email: string | null;
  /** Origine publicitaire ; le serveur ne garde les identifiants qu'avec le cookie de consentement. */
  attribution: AttributionCommande | null;
  /** Champ piège. */
  siteWeb: string;
}

export interface DemandeRecue {
  reference: string;
  jetonPhotos: string | null;
}

export interface SignatureEnvoi {
  urlEnvoi: string;
  parametres: Record<string, string>;
}

export interface LigneDevis {
  rang: number;
  type: 'PRODUIT' | 'PRESTATION' | 'SUPPLEMENT' | 'FRAIS' | 'LIBRE';
  varianteId: number | null;
  prestationId: number | null;
  supplementId: number | null;
  code: string | null;
  designation: string;
  libelleVariante: string;
  prixUnitaire: number;
  quantite: number;
  total: number;
}

export type StatutDevis = 'BROUILLON' | 'ENVOYE' | 'ACCEPTE' | 'REFUSE' | 'EXPIRE';

export const LIBELLES_STATUT_DEVIS: Record<StatutDevis, string> = {
  BROUILLON: 'Brouillon',
  ENVOYE: 'Envoyé',
  ACCEPTE: 'Accepté',
  REFUSE: 'Refusé',
  EXPIRE: 'Expiré',
};

export interface DevisClient {
  numero: string;
  objet: string;
  nom: string;
  statut: StatutDevis;
  remplace: boolean;
  lignes: LigneDevis[];
  remise: number;
  total: number;
  acomptePourcent: number;
  acompte: number;
  valableJusqua: string;
  conditions: string | null;
  peutRepondre: boolean;
  signataire: string | null;
  commandeNumero: string | null;
}
