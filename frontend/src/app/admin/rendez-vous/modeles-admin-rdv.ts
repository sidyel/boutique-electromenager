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

/** Technicien proposé (ou non) pour un rendez-vous. */
export interface Candidat {
  id: number;
  nom: string;
  couvreZone: boolean;
  interventionsDuJour: number;
  absent: boolean;
  occupePar: string | null;
  competencesManquantes: string[];
  propose: boolean;
}

export interface InterventionPlanning {
  rendezVousId: number;
  numero: string;
  date: string;
  creneau: Creneau;
  dureeCreneaux: number;
  zoneId: number;
  zone: string;
  client: string | null;
  quartier: string | null;
  prestations: string[];
  technicienId: number | null;
  technicien: string | null;
  etape: EtapeIntervention | null;
  confirmee: boolean;
  memeAdresse: string[];
  aReaffecter: 'ABSENT' | 'DESACTIVE' | null;
}

export interface VuePlanning {
  du: string;
  jours: string[];
  fermes: string[];
  techniciens: { id: number; nom: string; zoneIds: number[]; absences: string[] }[];
  interventions: InterventionPlanning[];
  surcharges: { date: string; creneau: Creneau; interventions: number; disponibles: number }[];
  aReaffecter: InterventionPlanning[];
}

export interface ProfilTechnicien {
  id: number;
  nom: string;
  actif: boolean;
  prestationIds: number[];
  zoneIds: number[];
  absences: { id: number; du: string; au: string; motif: 'CONGE' | 'MALADIE' | 'AUTRE' }[];
}

export interface EquipeTechnique {
  techniciens: ProfilTechnicien[];
  prestations: { id: number; nom: string }[];
  zones: { id: number; nom: string }[];
}

export interface FeuilleRoute {
  technicien: string;
  date: string;
  interventions: {
    numero: string;
    creneau: Creneau;
    dureeCreneaux: number;
    client: string | null;
    telephone: string | null;
    adresse: string | null;
    zone: string;
    appareils: { nom: string; variante: string | null; quantite: number }[];
    prestations: { nom: string; inclus: string | null; quantite: number }[];
    supplements: { nom: string; quantite: number; total: number }[];
    aEncaisser: number;
    surDevis: boolean;
    confirmee: boolean;
  }[];
  tarifSupplements: { id: number; nom: string; unite: string; prix: number }[];
}

/** Date ISO décalée de {@code n} jours, sans effet de fuseau. */
export function ajouterJours(date: string, n: number): string {
  const d = new Date(`${date}T00:00:00Z`);
  d.setUTCDate(d.getUTCDate() + n);
  return d.toISOString().slice(0, 10);
}
