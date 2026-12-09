import { Creneau } from '../../noyau/rendez-vous/modeles-rendez-vous';

export interface LigneRdv {
  numero: string;
  statut: 'A_FIXER' | 'PREVU';
  date: string | null;
  creneau: Creneau | null;
  dureeCreneaux: number;
  zoneId: number;
  zone: string;
  client: string | null;
  telephone: string | null;
  adresse: string | null;
  statutCommande: string;
  /** Appareil pas encore livré, livraison prévue ce jour-là : une seule visite. */
  livraisonMemeJour: boolean;
  aAppeler: 'RAPPEL' | 'SANS_RENDEZ_VOUS' | null;
}

/** Places prises sur la capacité d'un créneau (équipe seulement). */
export interface Occupation {
  date: string;
  zoneId: number;
  zone: string;
  creneau: Creneau;
  prises: number;
  capacite: number;
}

export interface Planning {
  occupations: Occupation[];
  rendezVous: LigneRdv[];
}
