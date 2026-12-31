/** Paramètres du site tels que renvoyés par `GET /api/admin/parametres/site` (une section par bloc). */
export interface ParametresSiteAdmin {
  version: number;
  dateModification: string;
  identite: { nomSite: string; logoUrl: string | null; logoSombreUrl: string | null; faviconUrl: string | null; imagePartageUrl: string | null };
  coordonnees: { telephone: string | null; whatsapp: string | null; email: string | null; adresse: string | null; horaires: string | null; reseauxSociaux: Record<string, string> };
  boutiquePhysique: {
    active: boolean;
    rue: string | null;
    ville: string | null;
    region: string | null;
    codePostal: string | null;
    latitude: number | null;
    longitude: number | null;
    horaires: HoraireOuverture[];
  };
  retours: { acceptes: boolean; delaiJours: number | null; frais: 'GRATUIT' | 'A_LA_CHARGE_DU_CLIENT'; enBoutique: boolean; parLivreur: boolean };
  livraison: { delaiAffiche: string | null };
  paiementLivraison: { actif: boolean; montantMax: number; maxNonConfirmees: number; delaiAnnulationHeures: number; delaiPaiementMobileMinutes: number };
  promesses: { messageBarreSuperieure: string | null; elementsConfiance: ElementConfiance[] };
  ficheProduit: { boutonPrincipal: 'PANIER' | 'WHATSAPP'; quantiteMaxParLigne: number; avisReservesAuxAcheteurs: boolean; seuilMeilleuresVentes: number | null; seuilParDefaut: number };
  suivi: {
    idGoogleTagManager: string | null;
    idGa4: string | null;
    idGoogleAds: string | null;
    libelleConversionAchat: string | null;
    nomConversionHorsLigne: string | null;
    idPixelMeta: string | null;
    codeVerificationGoogle: string | null;
    codeVerificationMeta: string | null;
    deviseMeta: 'XOF' | 'EUR';
    deviseGoogle: 'XOF' | 'EUR';
    delaiAlerteConversionsHeures: number;
  };
  surCommande: SurCommandeParametres;
  modesPaiement: { mobileMoney: boolean; carte: boolean; livraison: boolean };
  preparation: PointPreparation[];
}

/** Vente sur commande. `acompteEncaissable` est en lecture seule (paiement en ligne ou numéro Wave/Orange Money). */
export interface SurCommandeParametres {
  active: boolean;
  acomptePourcent: number;
  quantiteMax: number;
  delaiVerificationHeures: number;
  delaiAcompteHeures: number;
  delaiAnnulationHeures: number;
  acompteEncaissable: boolean;
}

export interface HoraireOuverture {
  jours: Jour[];
  ouverture: string;
  fermeture: string;
}

export type Jour = 'MONDAY' | 'TUESDAY' | 'WEDNESDAY' | 'THURSDAY' | 'FRIDAY' | 'SATURDAY' | 'SUNDAY';

export const JOURS: { cle: Jour; libelle: string }[] = [
  { cle: 'MONDAY', libelle: 'Lun.' },
  { cle: 'TUESDAY', libelle: 'Mar.' },
  { cle: 'WEDNESDAY', libelle: 'Mer.' },
  { cle: 'THURSDAY', libelle: 'Jeu.' },
  { cle: 'FRIDAY', libelle: 'Ven.' },
  { cle: 'SATURDAY', libelle: 'Sam.' },
  { cle: 'SUNDAY', libelle: 'Dim.' },
];

export type IconeConfiance = 'LIVRAISON' | 'GARANTIE' | 'PAIEMENT' | 'SAV' | 'RETOUR' | 'BOUTIQUE';

export const ICONES: { cle: IconeConfiance; libelle: string }[] = [
  { cle: 'LIVRAISON', libelle: 'Livraison' },
  { cle: 'GARANTIE', libelle: 'Garantie' },
  { cle: 'PAIEMENT', libelle: 'Paiement' },
  { cle: 'SAV', libelle: 'Service après-vente' },
  { cle: 'RETOUR', libelle: 'Retour' },
  { cle: 'BOUTIQUE', libelle: 'Boutique' },
];

export interface ElementConfiance {
  icone: IconeConfiance | null;
  titre: string | null;
  texte: string | null;
}

export interface PointPreparation {
  code: string;
  section: string;
  gravite: 'BLOQUANT' | 'RECOMMANDE' | 'INFO';
  message: string;
}

export interface MentionsFacture {
  raisonSociale: string | null;
  ninea: string | null;
  rccm: string | null;
  adresseSiege: string | null;
  regimeTva: 'ASSUJETTI' | 'NON_APPLICABLE';
  tauxTvaBp: number;
  mentionTva: string;
  manquantes: string[];
}

export interface ApercuFacture {
  marque: string;
  numero: string;
  raisonSociale: string | null;
  ninea: string | null;
  rccm: string | null;
  adresseSiege: string | null;
  regimeTva: 'ASSUJETTI' | 'NON_APPLICABLE';
  tauxTvaBp: number;
  mentionTva: string;
  libelleArticle: string;
  totalTtc: number;
  totalHt: number;
  totalTva: number;
  manquantes: string[];
}

export interface ZoneLivraison {
  id: number;
  nom: string;
  villesQuartiers: string[];
  tarif: number;
  delaiJours: number;
  installationDisponible: boolean;
  delaiInstallationJours: number;
  capaciteCreneau: number;
  supplementDeplacement: number;
  actif: boolean;
  commandes: number;
  version: number;
}

export interface ReglagesMessages {
  version: number;
  messageWhatsappConfirmation: string;
  emailsNouvellesCommandes: string[];
}

/** Une demande d'enregistrement émise par une section vers la page, qui porte la version et les avertissements. */
export interface DemandeSauvegarde {
  /** Dernier segment de la route `PUT /api/admin/parametres/site/{section}`. */
  section: string;
  corps: unknown;
}

export const SECTIONS: { cle: string; libelle: string }[] = [
  { cle: 'identite', libelle: 'Identité' },
  { cle: 'coordonnees', libelle: 'Coordonnées' },
  { cle: 'boutique-physique', libelle: 'Boutique physique' },
  { cle: 'facturation', libelle: 'Facturation et TVA' },
  { cle: 'retours', libelle: 'Politique de retour' },
  { cle: 'livraison', libelle: 'Livraison (délai affiché)' },
  { cle: 'zones', libelle: 'Zones et tarifs' },
  { cle: 'paiement-livraison', libelle: 'Paiement à la livraison' },
  { cle: 'sur-commande', libelle: 'Vente sur commande' },
  { cle: 'promesses', libelle: 'Promesses et confiance' },
  { cle: 'fiche-produit', libelle: 'Fiche produit' },
  { cle: 'calculateur', libelle: 'Calculateur de puissance' },
  { cle: 'interventions', libelle: 'Interventions' },
  { cle: 'messages', libelle: 'Messages de l\'équipe' },
  { cle: 'suivi', libelle: 'Suivi publicitaire' },
];
