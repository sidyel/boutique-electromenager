import { DOCUMENT } from '@angular/common';
import { Injectable, effect, inject, untracked } from '@angular/core';

import { AttributionCommande } from '../api/modeles';
import { ConsentementService } from '../consentement/consentement.service';
import { PlateformeService } from '../plateforme.service';

const NOM_COOKIE = 'em_attribution';
const DUREE_JOURS = 90;
/** Identifiants individuels de régies (gclid, fbclid) : cookie à part, déposé seulement avec le consentement publicitaire. */
const NOM_COOKIE_IDENTIFIANTS = 'em_identifiants';
/** Longueurs réduites : le cookie garde deux contacts et ne doit pas dépasser 4 Ko. */
const LONGUEUR_MAX = 100;

/** Identifiants individuels de régies publicitaires : jamais dans le cookie des contacts ci-dessus (voir `em_identifiants`). */
const PARAMETRES_IDENTIFIANTS = new Set(['gclid', 'fbclid', 'msclkid', 'wbraid', 'gbraid', 'dclid', 'ttclid']);
const MOTEURS_DE_RECHERCHE = /(^|\.)(google|bing|duckduckgo|yahoo|ecosia|qwant|yandex|baidu)\./;

/** Un contact avec le site : d'où vient le visiteur, sur quelle page il est arrivé. */
export interface Touche {
  source: string;
  medium: string;
  campagne: string | null;
  contenu: string | null;
  terme: string | null;
  page: string;
  referent: string | null;
  /** Visite sans UTM ni site référent : ne remplace jamais un contact connu. */
  direct: boolean;
}

interface Attribution {
  premier: Touche;
  dernier: Touche;
}

/**
 * Origine marketing du visiteur (UTM, page d'arrivée, référent), gardée 90 jours dans un cookie premier-partie
 * (`em_attribution`) et envoyée avec la commande, pour savoir quelle publicité a vendu.
 *
 * - **Premier contact** : le premier contact connu, gardé tel quel. **Dernier contact** : le dernier contact non direct.
 * - **Identifiants individuels** (gclid, fbclid) : retirés de l'URL gardée. Ils ne sont enregistrés (cookie
 *   `em_identifiants`, 90 jours, avec `fbc` construit à partir de fbclid) qu'avec le consentement publicitaire. S'il
 *   est donné après l'arrivée (le bandeau s'affiche sur la page d'atterrissage), ils attendent en mémoire. Un
 *   retrait du consentement les efface, ainsi que `_fbp` et `_fbc`. Le serveur ne les garde de toute façon qu'avec
 *   le cookie de consentement (`ConsentementService` Java).
 * - Aucun accès au navigateur pendant le rendu serveur.
 */
@Injectable({ providedIn: 'root' })
export class AttributionService {
  private readonly document = inject(DOCUMENT);
  private readonly navigateur = inject(PlateformeService).estNavigateur;
  private readonly consentement = inject(ConsentementService);
  /** Identifiants vus dans l'URL d'arrivée, gardés en mémoire seulement jusqu'au choix du visiteur. */
  private enAttente: IdentifiantsClic | null = null;

  constructor() {
    effect(() => {
      const publicite = this.consentement.publicite();
      if (!this.navigateur) return;
      untracked(() => (publicite ? this.enregistrerIdentifiants() : this.oublierIdentifiants()));
    });
  }

  /** À appeler une fois au démarrage dans le navigateur : enregistre le contact de cette visite. */
  capturer(): void {
    if (!this.navigateur) return;
    try {
      const location = this.document.location;
      this.enAttente = lireIdentifiants(location.href);
      if (this.consentement.publicite()) this.enregistrerIdentifiants();
      const touche = construireTouche(location.href, this.document.referrer, location.hostname);
      const existante = lireCookie(this.document);
      if (touche.direct && existante) return;
      const premier = existante?.premier ?? touche;
      const dernier = touche.direct ? (existante?.dernier ?? touche) : touche;
      ecrireCookie(this.document, { premier, dernier }, location.protocol === 'https:');
    } catch {
      // Cookies bloqués ou valeur illisible : pas d'attribution, la commande n'en dépend pas
    }
  }

  /** Attribution à joindre à la commande ; null si le visiteur n'a rien enregistré. */
  lire(): AttributionCommande | null {
    if (!this.navigateur) return null;
    const attribution = lireCookie(this.document);
    if (!attribution) return null;
    const { premier, dernier } = attribution;
    return {
      utmSource: dernier.source,
      utmMedium: dernier.medium,
      utmCampagne: dernier.campagne,
      utmContenu: dernier.contenu,
      utmTerme: dernier.terme,
      pageArrivee: dernier.page,
      referent: dernier.referent,
      premiereSource: premier.source,
      premierMedium: premier.medium,
      premiereCampagne: premier.campagne,
      premierePageArrivee: premier.page,
      ...this.identifiantsPublicitaires(),
    };
  }

  /** gclid, fbclid, `_fbp` et `_fbc` : uniquement avec le consentement publicitaire, sinon rien. */
  private identifiantsPublicitaires(): Pick<AttributionCommande, 'gclid' | 'gbraid' | 'wbraid' | 'fbclid' | 'fbp' | 'fbc'> {
    const aucun = { gclid: null, gbraid: null, wbraid: null, fbclid: null, fbp: null, fbc: null };
    if (!this.consentement.publicite()) return aucun;
    const ids = lireCookieIdentifiants(this.document) ?? this.enAttente;
    return {
      gclid: ids?.gclid ?? null,
      gbraid: ids?.gbraid ?? null,
      wbraid: ids?.wbraid ?? null,
      fbclid: ids?.fbclid ?? null,
      fbp: nettoyer(valeurCookie(this.document, '_fbp'), 100),
      // `_fbc` posé par le pixel d'abord ; sinon celui que le format de Meta permet de construire
      fbc: nettoyer(valeurCookie(this.document, '_fbc'), 300) ?? (ids?.fbclid ? `fb.1.${ids.date}.${ids.fbclid}` : null),
    };
  }

  /** Consentement publicitaire donné : les identifiants vus à l'arrivée sont gardés 90 jours. */
  private enregistrerIdentifiants(): void {
    const ids = this.enAttente;
    if (!ids || !porteUnIdentifiant(ids)) return;
    try {
      const securise = this.document.location.protocol === 'https:';
      this.document.cookie =
        `${NOM_COOKIE_IDENTIFIANTS}=${encodeURIComponent(JSON.stringify(ids))}; Max-Age=${DUREE_JOURS * 86_400}; Path=/; SameSite=Lax` +
        (securise ? '; Secure' : '');
    } catch {
      // Cookies bloqués : la commande n'en dépend pas
    }
  }

  /** Consentement refusé ou retiré : plus aucun identifiant publicitaire, ni ici ni dans les cookies de Meta. */
  private oublierIdentifiants(): void {
    this.enAttente = null;
    // Chaque écriture de cookie coûte : on n'efface que ce qui existe (cas courant à chaque page : rien)
    for (const nom of [NOM_COOKIE_IDENTIFIANTS, '_fbp', '_fbc']) {
      if (valeurCookie(this.document, nom) !== null) this.document.cookie = `${nom}=; Max-Age=0; Path=/`;
    }
  }
}

/** Identifiants de clic d'une arrivée : date en millisecondes, utilisée par le format `_fbc` de Meta. */
interface IdentifiantsClic {
  gclid: string | null;
  /** Clic Google depuis un appareil Apple, à la place du gclid. */
  gbraid: string | null;
  wbraid: string | null;
  fbclid: string | null;
  date: number;
}

function porteUnIdentifiant(ids: Partial<IdentifiantsClic>): boolean {
  return !!(ids.gclid || ids.gbraid || ids.wbraid || ids.fbclid);
}

/** Identifiants de clic de l'adresse ; null s'il n'y en a aucun (fonction pure, testée). */
export function lireIdentifiants(href: string, maintenant = Date.now()): IdentifiantsClic | null {
  const url = new URL(href);
  const gclid = nettoyer(url.searchParams.get('gclid'), 200);
  const gbraid = nettoyer(url.searchParams.get('gbraid'), 200);
  const wbraid = nettoyer(url.searchParams.get('wbraid'), 200);
  const fbclid = nettoyer(url.searchParams.get('fbclid'), 200);
  const ids = { gclid, gbraid, wbraid, fbclid, date: maintenant };
  return porteUnIdentifiant(ids) ? ids : null;
}

function valeurCookie(document: Document, nom: string): string | null {
  const paire = document.cookie.split('; ').find((c) => c.startsWith(`${nom}=`));
  if (!paire) return null;
  try {
    return decodeURIComponent(paire.slice(nom.length + 1));
  } catch {
    return null;
  }
}

function lireCookieIdentifiants(document: Document): IdentifiantsClic | null {
  const brut = valeurCookie(document, NOM_COOKIE_IDENTIFIANTS);
  if (!brut) return null;
  try {
    const valeur = JSON.parse(brut) as Partial<IdentifiantsClic>;
    return valeur && porteUnIdentifiant(valeur)
      ? {
          gclid: valeur.gclid ?? null,
          gbraid: valeur.gbraid ?? null,
          wbraid: valeur.wbraid ?? null,
          fbclid: valeur.fbclid ?? null,
          date: Number(valeur.date) || Date.now(),
        }
      : null;
  } catch {
    return null;
  }
}

/** Contact correspondant à une arrivée sur `href` depuis `referrer` (fonction pure, testée). */
export function construireTouche(href: string, referrer: string, hoteDuSite: string): Touche {
  const url = new URL(href);
  const utm = (nom: string) => nettoyer(url.searchParams.get(nom));
  const source = utm('utm_source');
  const page = pageSansIdentifiants(url);
  const referent = referrer ? nettoyer(referrer, 200) : null;
  if (source) {
    return {
      source,
      medium: utm('utm_medium') ?? '(none)',
      campagne: utm('utm_campaign'),
      contenu: utm('utm_content'),
      terme: utm('utm_term'),
      page,
      referent,
      direct: false,
    };
  }
  const hoteReferent = hoteDe(referrer);
  if (hoteReferent && hoteReferent !== hoteDuSite.toLowerCase()) {
    return {
      source: hoteReferent,
      medium: MOTEURS_DE_RECHERCHE.test(hoteReferent) ? 'organic' : 'referral',
      campagne: null,
      contenu: null,
      terme: null,
      page,
      referent,
      direct: false,
    };
  }
  return { source: '(direct)', medium: '(none)', campagne: null, contenu: null, terme: null, page, referent: null, direct: true };
}

/** Chemin et paramètres de la page d'arrivée, sans identifiant individuel de régie. */
function pageSansIdentifiants(url: URL): string {
  const parametres = new URLSearchParams();
  url.searchParams.forEach((valeur, nom) => {
    if (!PARAMETRES_IDENTIFIANTS.has(nom.toLowerCase())) parametres.append(nom, valeur);
  });
  const requete = parametres.toString();
  return (url.pathname + (requete ? `?${requete}` : '')).slice(0, 300);
}

function hoteDe(adresse: string): string | null {
  try {
    return adresse ? new URL(adresse).hostname.toLowerCase() : null;
  } catch {
    return null;
  }
}

function nettoyer(valeur: string | null, longueurMax = LONGUEUR_MAX): string | null {
  if (!valeur) return null;
  // Sans caractères de contrôle, tronqué
  const propre = valeur.replace(/[\u0000-\u001f\u007f]/g, ' ').trim();
  return propre ? propre.slice(0, longueurMax) : null;
}

function lireCookie(document: Document): Attribution | null {
  const paire = document.cookie.split('; ').find((c) => c.startsWith(`${NOM_COOKIE}=`));
  if (!paire) return null;
  try {
    const valeur = JSON.parse(decodeURIComponent(paire.slice(NOM_COOKIE.length + 1))) as Partial<Attribution>;
    return valeur?.premier && valeur?.dernier ? (valeur as Attribution) : null;
  } catch {
    return null;
  }
}

function ecrireCookie(document: Document, attribution: Attribution, securise: boolean): void {
  const valeur = encodeURIComponent(JSON.stringify(attribution));
  document.cookie =
    `${NOM_COOKIE}=${valeur}; Max-Age=${DUREE_JOURS * 86_400}; Path=/; SameSite=Lax${securise ? '; Secure' : ''}`;
}
