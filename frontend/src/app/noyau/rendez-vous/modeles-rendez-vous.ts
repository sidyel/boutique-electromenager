/** Rendez-vous d'installation : demi-journées à l'heure de Dakar. */
export type Creneau = 'MATIN' | 'APRES_MIDI';

export interface ChoixCreneau {
  date: string;
  creneau: Creneau;
}

/** « disponible » ou « complet » : le nombre de places n'est jamais transmis au client. */
export interface JourCreneaux {
  date: string;
  /** `mention` : précision affichée à l'équipe seulement (places prises, délai). */
  creneaux: { creneau: Creneau; disponible: boolean; mention?: string }[];
}

export interface CreneauxPanier {
  dureeCreneaux: number;
  jours: JourCreneaux[];
}

export interface RendezVous {
  statut: 'A_FIXER' | 'PREVU' | 'ANNULE';
  date: string | null;
  creneau: Creneau | null;
  dureeCreneaux: number;
  peutChoisir: boolean;
  peutAnnuler: boolean;
  reportsRestants: number;
  /** Pourquoi le client ne peut plus agir en ligne (il doit appeler), sinon null. */
  blocage: string | null;
  message: string | null;
}

export interface FicheRendezVous {
  rendezVous: RendezVous;
  creneaux: JourCreneaux[];
}

export function libelleCreneau(creneau: Creneau, duree: number): string {
  if (duree > 1) return 'Journée · 8 h – 18 h';
  return creneau === 'MATIN' ? 'Matin · 8 h – 13 h' : 'Après-midi · 14 h – 18 h';
}

/** `2026-12-14` → « lundi 14 décembre » (la date est un jour, sans heure ni fuseau). */
export function libelleDate(date: string): string {
  return new Date(`${date}T12:00:00Z`).toLocaleDateString('fr-FR', {
    weekday: 'long',
    day: 'numeric',
    month: 'long',
    timeZone: 'UTC',
  });
}

/** « samedi 12 décembre, après-midi (14 h – 18 h) » */
export function libelleRendezVous(choix: ChoixCreneau, duree: number): string {
  const [moment, heures] = libelleCreneau(choix.creneau, duree).split(' · ');
  return `${libelleDate(choix.date)}, ${moment.toLowerCase()} (${heures})`;
}
