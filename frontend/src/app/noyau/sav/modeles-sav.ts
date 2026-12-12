export type ObjetSav = 'APPAREIL' | 'INSTALLATION' | 'ENTRETIEN';
export type StatutSav = 'OUVERTE' | 'PLANIFIEE' | 'EN_COURS' | 'EN_ATTENTE_CLIENT' | 'RESOLUE' | 'REFUSEE';

export const LIBELLES_OBJET: Record<ObjetSav, string> = {
  APPAREIL: 'L’appareil ne fonctionne pas bien',
  INSTALLATION: 'Un problème avec l’installation',
  ENTRETIEN: 'Je veux un entretien',
};

export const LIBELLES_STATUT: Record<StatutSav, string> = {
  OUVERTE: 'Reçue',
  PLANIFIEE: 'Intervention planifiée',
  EN_COURS: 'En cours',
  EN_ATTENTE_CLIENT: 'Nous attendons votre retour',
  RESOLUE: 'Résolue',
  REFUSEE: 'Refusée',
};

export interface AppareilSav {
  ligneId: number;
  nom: string;
  variante: string | null;
}

export interface CommandeSavEligible {
  numero: string;
  date: string;
  appareils: AppareilSav[];
  avecInstallation: boolean;
}

/** Ce que le client voit avant d'envoyer : couvert par une garantie, ou payant (avec le déplacement annoncé). */
export interface CouvertureSav {
  objet: ObjetSav;
  garantie: 'FABRICANT' | 'INSTALLATION' | 'HORS_GARANTIE';
  couverte: boolean;
  jusquAu: string | null;
  payante: boolean;
  montantEstime: number;
  message: string;
}

export interface LigneSav {
  id: number;
  commande: string;
  appareil: string;
  objet: ObjetSav;
  statut: StatutSav;
  payante: boolean;
  dateCreation: string;
  dateModification: string;
}

export interface DetailSav {
  id: number;
  commande: string;
  appareil: string | null;
  objet: ObjetSav;
  statut: StatutSav;
  description: string;
  garantie: CouvertureSav['garantie'] | null;
  garantieJusquAu: string | null;
  payante: boolean;
  montantEstime: number;
  motifRefus: string | null;
  passage: { date: string; creneau: string } | null;
  messages: { auteur: string; deLaBoutique: boolean; contenu: string; date: string }[];
  photos: string[];
  dateCreation: string;
}

export interface SignatureEnvoi {
  urlEnvoi: string;
  parametres: Record<string, string>;
}
