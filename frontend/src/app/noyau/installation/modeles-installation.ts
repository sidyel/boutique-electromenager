export interface ServiceInstallation {
  slug: string;
  nom: string;
  description: string;
  inclus: string;
  prix: number;
  dureeCreneaux: number;
  garantieMois: number;
}

export interface ZoneInstallation {
  slug: string;
  nom: string;
  quartiers: string[];
  delaiInstallationJours: number;
  delaiLivraisonJours: number;
  deplacement: number;
}

export interface IndexInstallation {
  services: ServiceInstallation[];
  zones: ZoneInstallation[];
}

export interface LienInstallation {
  slug: string;
  nom: string;
}

export interface PageInstallationDonnees {
  service: ServiceInstallation;
  zone: ZoneInstallation;
  autresZones: LienInstallation[];
  autresServices: LienInstallation[];
}

export interface QuestionReponse {
  question: string;
  reponse: string;
}
