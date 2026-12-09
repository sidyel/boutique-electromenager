import { Creneau, JourCreneaux, RendezVous } from '../../noyau/rendez-vous/modeles-rendez-vous';

export interface JourEquipe {
  date: string;
  creneaux: { creneau: Creneau; prises: number; capacite: number; complet: boolean; delaiCourt: boolean }[];
}

export interface FicheEquipe {
  rendezVous: RendezVous;
  /** Date de livraison qui borne l'installation : fixée par l'équipe, sinon estimée. */
  livraison: string;
  livraisonFixee: boolean;
  creneaux: JourEquipe[];
  technicienId: number | null;
  etape: EtapeIntervention | null;
}

export type EtapeIntervention = 'EN_ROUTE' | 'SUR_PLACE' | 'TERMINEE' | 'IMPOSSIBLE';

export const LIBELLES_INTERVENTION: Record<EtapeIntervention, string> = {
  EN_ROUTE: 'Technicien en route',
  SUR_PLACE: 'Technicien sur place',
  TERMINEE: 'Installation terminée',
  IMPOSSIBLE: 'Intervention impossible',
};

/** L'équipe peut tout choisir : complet et délai court sont signalés, puis confirmés au moment d'enregistrer. */
export function joursEquipe(jours: JourEquipe[]): JourCreneaux[] {
  return jours.map((j) => ({
    date: j.date,
    creneaux: j.creneaux.map((c) => ({
      creneau: c.creneau,
      disponible: true,
      mention: [`${c.complet ? 'Complet ' : ''}${c.prises} / ${c.capacite}`, c.delaiCourt ? 'délai court' : '']
        .filter(Boolean)
        .join(' · '),
    })),
  }));
}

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
  aAppeler: 'RAPPEL' | 'SANS_RENDEZ_VOUS' | 'LIVRAISON_APRES' | 'IMPOSSIBLE' | null;
  technicienId: number | null;
  technicien: string | null;
  etape: EtapeIntervention | null;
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
