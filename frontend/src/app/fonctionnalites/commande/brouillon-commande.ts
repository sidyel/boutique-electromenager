import { ModeLivraison, ModePaiement, Panier, ZoneLivraison } from '../../noyau/api/modeles';
import { ChoixCreneau } from '../../noyau/rendez-vous/modeles-rendez-vous';
import { normaliserTelephone } from '../../noyau/telephone-senegal';

/** Saisies du tunnel, conservées dans sessionStorage tant que la commande n'est pas passée. */
export interface BrouillonCommande {
  nom: string;
  telephone: string;
  email: string;
  modeLivraison: ModeLivraison;
  zoneId: number | null;
  ville: string;
  quartier: string;
  adresse: string;
  pointDeRepere: string;
  telephoneLivraison: string;
  modePaiement: ModePaiement | null;
  /** Paiement échelonné : nombre de versements choisi. */
  nombreEcheances: number | null;
  /** Créneau d'installation choisi ; null = « je choisirai plus tard ». */
  rendezVous: ChoixCreneau | null;
  /** Commande sur commande : tout payer après vérification au lieu de l'acompte. */
  paiementComplet: boolean;
}

export const CLE_BROUILLON = 'commande_brouillon';

export function brouillonVide(): BrouillonCommande {
  return {
    nom: '',
    telephone: '',
    email: '',
    modeLivraison: 'DOMICILE',
    zoneId: null,
    ville: 'Dakar',
    quartier: '',
    adresse: '',
    pointDeRepere: '',
    telephoneLivraison: '',
    modePaiement: null,
    nombreEcheances: null,
    rendezVous: null,
    paiementComplet: false,
  };
}

const MODES_LIVRAISON = new Set<string>(['DOMICILE', 'RETRAIT_MAGASIN']);
const MODES_PAIEMENT = new Set<string>(['MOBILE_MONEY', 'CARTE_BANCAIRE', 'A_LA_LIVRAISON', 'ACOMPTE_SOLDE', 'ECHELONNE']);

function lireChoix(v: unknown): ChoixCreneau | null {
  const c = v as Partial<ChoixCreneau> | null;
  return c && /^\d{4}-\d{2}-\d{2}$/.test(String(c.date)) && (c.creneau === 'MATIN' || c.creneau === 'APRES_MIDI')
    ? { date: c.date!, creneau: c.creneau }
    : null;
}

/**
 * Relit un brouillon enregistré. Le stockage peut contenir n'importe quoi (ancienne version, valeur modifiée à la
 * main) : chaque champ est vérifié, sinon la valeur par défaut est gardée.
 */
export function lireBrouillon(brut: string | null): BrouillonCommande {
  const base = brouillonVide();
  if (!brut) return base;
  try {
    const v = JSON.parse(brut) as Record<string, unknown>;
    if (v === null || typeof v !== 'object') return base;
    const texte = (cle: keyof BrouillonCommande, max: number): string =>
      typeof v[cle] === 'string' ? (v[cle] as string).slice(0, max) : (base[cle] as string);
    return {
      nom: texte('nom', 120),
      telephone: texte('telephone', 30),
      email: texte('email', 254),
      modeLivraison: MODES_LIVRAISON.has(String(v['modeLivraison'])) ? (v['modeLivraison'] as ModeLivraison) : base.modeLivraison,
      zoneId: Number.isInteger(v['zoneId']) && (v['zoneId'] as number) > 0 ? (v['zoneId'] as number) : null,
      ville: texte('ville', 80),
      quartier: texte('quartier', 80),
      adresse: texte('adresse', 255),
      pointDeRepere: texte('pointDeRepere', 255),
      telephoneLivraison: texte('telephoneLivraison', 30),
      modePaiement: MODES_PAIEMENT.has(String(v['modePaiement'])) ? (v['modePaiement'] as ModePaiement) : null,
      nombreEcheances: Number.isInteger(v['nombreEcheances']) && (v['nombreEcheances'] as number) >= 2 && (v['nombreEcheances'] as number) <= 4
        ? (v['nombreEcheances'] as number) : null,
      rendezVous: lireChoix(v['rendezVous']),
      paiementComplet: v['paiementComplet'] === true,
    };
  } catch {
    return base;
  }
}

export type Erreurs = Partial<Record<'nom' | 'telephone' | 'email' | 'zone' | 'ville' | 'quartier' | 'adresse' | 'telephoneLivraison' | 'paiement', string>>;

const FORMAT_EMAIL = /^[^@\s]+@[^@\s]+\.[^@\s]+$/;

/** Étape 1 : nom et téléphone obligatoires, e-mail facultatif mais valide s'il est donné. */
export function erreursCoordonnees(b: BrouillonCommande): Erreurs {
  const e: Erreurs = {};
  if (!b.nom.trim()) e.nom = 'Indiquez votre nom.';
  if (!normaliserTelephone(b.telephone)) {
    e.telephone = 'Indiquez un numéro sénégalais valide, par exemple 77 123 45 67.';
  }
  if (b.email.trim() && !FORMAT_EMAIL.test(b.email.trim())) e.email = 'Cette adresse e-mail n’est pas valide.';
  return e;
}

/** Étape 2 : à domicile, une zone, une ville, un quartier, et l'adresse ou un point de repère. */
export function erreursLivraison(b: BrouillonCommande): Erreurs {
  const e: Erreurs = {};
  if (b.modeLivraison === 'RETRAIT_MAGASIN') return e;
  if (b.zoneId === null) e.zone = 'Choisissez votre zone de livraison.';
  if (!b.ville.trim()) e.ville = 'Indiquez la ville.';
  if (!b.quartier.trim()) e.quartier = 'Indiquez le quartier.';
  if (!b.adresse.trim() && !b.pointDeRepere.trim()) {
    e.adresse = 'Indiquez l’adresse, ou un point de repère connu (mosquée, boutique, école…).';
  }
  if (b.telephoneLivraison.trim() && !normaliserTelephone(b.telephoneLivraison)) {
    e.telephoneLivraison = 'Numéro invalide : laissez vide pour utiliser le vôtre.';
  }
  return e;
}

/** Étape 3 : un mode de paiement, disponible pour ce montant. */
export function erreursPaiement(b: BrouillonCommande, disponibles: readonly ModePaiement[]): Erreurs {
  if (!b.modePaiement || !disponibles.includes(b.modePaiement)) {
    return { paiement: 'Choisissez un mode de paiement.' };
  }
  return {};
}

export interface MontantsCommande {
  /** Frais de livraison : 0 en retrait ou si offerts, null tant qu'aucune zone n'est choisie. */
  frais: number | null;
  installation: number;
  /** Déplacement du technicien : une fois, à domicile, avec une installation. */
  deplacement: number;
  total: number;
}

/** Même calcul que le serveur, qui refuse la commande si le total affiché diffère du sien. */
export function montantsCommande(p: Panier, zone: ZoneLivraison | null, retrait: boolean): MontantsCommande {
  const frais = retrait || p.livraisonOfferte ? 0 : (zone?.tarif ?? null);
  const installation = p.installation;
  // L'installation d'un pack est comprise dans son prix (installation = 0), mais le technicien se déplace aussi
  const visite = installation > 0 || p.packs.some((k) => k.avecInstallation);
  const deplacement = !retrait && zone && visite ? zone.supplementDeplacement : 0;
  return { frais, installation, deplacement, total: Math.max(0, p.sousTotal - p.remise + installation + deplacement + (frais ?? 0)) };
}

/** Une installation est choisie sur une ligne, ou comprise dans un pack. */
export function comprendInstallation(p: Panier): boolean {
  return p.lignes.some((l) => l.installation?.choisie) || p.packs.some((k) => k.avecInstallation);
}

/** Pourquoi l'installation choisie au panier ne peut pas être faite avec cette livraison, ou null. */
export function blocageInstallation(p: Panier, zone: ZoneLivraison | null, retrait: boolean): string | null {
  if (!comprendInstallation(p)) return null;
  if (retrait) return 'L’installation se fait chez vous : choisissez la livraison à domicile, ou retirez l’installation de votre panier.';
  if (zone && !zone.installationDisponible) {
    return 'L’installation n’est pas encore proposée dans cette zone : retirez-la de votre panier, ou contactez-nous.';
  }
  return null;
}

export function aDesErreurs(erreurs: Erreurs): boolean {
  return Object.keys(erreurs).length > 0;
}
