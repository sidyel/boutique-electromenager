import { DeviseSuivi } from '../api/modeles';
import { ChoixConsentement } from '../consentement/consentement.service';
import type { ArticleSuivi } from './suivi.service';

/**
 * Amorçage des régies publicitaires dans la page. Réservé à `SuiviService` : aucun composant n'appelle
 * `gtag` ou `fbq` directement (CLAUDE.md). Ne fait rien qui charge un script : seulement la file d'attente
 * (`dataLayer`, `fbq`) qui reçoit le consentement AVANT le chargement de Google Tag Manager et du pixel.
 */

/** Ce que les scripts des régies posent sur `window`. */
export interface FenetreRegies {
  dataLayer?: unknown[];
  gtag?: (...arguments_: unknown[]) => void;
  fbq?: FbqFile;
  _fbq?: FbqFile;
}

export interface FbqFile {
  (...arguments_: unknown[]): void;
  callMethod?: (...arguments_: unknown[]) => void;
  queue?: unknown[];
  push?: unknown;
  loaded?: boolean;
  version?: string;
}

/** Valeurs du Consent Mode v2 de Google. */
export interface ConsentModeGoogle {
  ad_storage: 'granted' | 'denied';
  analytics_storage: 'granted' | 'denied';
  ad_user_data: 'granted' | 'denied';
  ad_personalization: 'granted' | 'denied';
}

/** Tout refusé : valeur par défaut tant que le visiteur n'a rien choisi. */
export const CONSENT_MODE_REFUSE: ConsentModeGoogle = {
  ad_storage: 'denied',
  analytics_storage: 'denied',
  ad_user_data: 'denied',
  ad_personalization: 'denied',
};

/** Correspondance entre les deux catégories du bandeau et les quatre signaux de Google. */
export function consentModePour(choix: ChoixConsentement | null): ConsentModeGoogle {
  if (!choix) return { ...CONSENT_MODE_REFUSE };
  const publicite = choix.publicite ? 'granted' : 'denied';
  return {
    ad_storage: publicite,
    analytics_storage: choix.audience ? 'granted' : 'denied',
    ad_user_data: publicite,
    ad_personalization: publicite,
  };
}

/** `window.dataLayer` et `gtag()` : la file existe avant que le script de Google soit chargé. */
export function preparerDataLayer(fenetre: FenetreRegies): unknown[] {
  const dataLayer = (fenetre.dataLayer ??= []);
  // `gtag` doit pousser l'objet `arguments` lui-même (et non un tableau) : c'est ce que reconnaît GTM
  fenetre.gtag ??= function gtag(): void {
    // eslint-disable-next-line prefer-rest-params
    dataLayer.push(arguments);
  };
  return dataLayer;
}

/** File d'attente `fbq` : les appels faits avant le chargement de `fbevents.js` sont rejoués par le pixel. */
export function preparerFbq(fenetre: FenetreRegies): FbqFile {
  if (fenetre.fbq) return fenetre.fbq;
  const fbq: FbqFile = function (...arguments_: unknown[]): void {
    if (fbq.callMethod) fbq.callMethod(...arguments_);
    else fbq.queue?.push(arguments_);
  };
  fenetre.fbq = fbq;
  fenetre._fbq ??= fbq;
  fbq.push = fbq;
  fbq.loaded = true;
  fbq.version = '2.0';
  fbq.queue = [];
  return fbq;
}

/** Devise de la boutique, et par défaut de tous les événements : le franc CFA, sans décimales. */
export const DEVISE: DeviseSuivi = 'XOF';

/**
 * Montant en FCFA exprimé dans la devise demandée. Euro (secours) : parité fixe 1 € = 655,957 XOF, arrondi au
 * centime le plus proche, calculé en entiers pour donner exactement le résultat du serveur (`DevisePublicite`).
 */
export function convertirMontant(francs: number, devise: DeviseSuivi): number {
  if (devise === 'XOF') return francs;
  // centimes = francs × 100 000 / 655 957, arrondi au plus proche (le diviseur est impair : jamais à mi-chemin)
  return Math.floor((francs * 200_000 + 655_957) / (2 * 655_957)) / 100;
}

/** Convertit sur place un objet `ecommerce` GA4 écrit en FCFA (montant, livraison, prix des articles). */
export function convertirEcommerce(ecommerce: Record<string, unknown>, devise: DeviseSuivi): void {
  if (devise === 'XOF') return;
  const articles = ecommerce['items'] as Record<string, unknown>[] | undefined;
  const avecMontant = ecommerce['value'] !== undefined || articles?.some((a) => a['price'] !== undefined);
  if (!avecMontant) return;
  ecommerce['currency'] = devise;
  for (const cle of ['value', 'shipping']) {
    if (typeof ecommerce[cle] === 'number') ecommerce[cle] = convertirMontant(ecommerce[cle] as number, devise);
  }
  for (const article of articles ?? []) {
    if (typeof article['price'] === 'number') article['price'] = convertirMontant(article['price'] as number, devise);
  }
}

/** Paramètres d'un événement Meta écrits en FCFA, exprimés dans la devise demandée. */
export function convertirChargeMeta(donnees: Record<string, unknown>, devise: DeviseSuivi): Record<string, unknown> {
  if (devise === 'XOF' || typeof donnees['value'] !== 'number') return donnees;
  const contenus = donnees['contents'] as { item_price: number }[] | undefined;
  return {
    ...donnees,
    currency: devise,
    value: convertirMontant(donnees['value'], devise),
    ...(contenus && { contents: contenus.map((c) => ({ ...c, item_price: convertirMontant(c.item_price, devise) })) }),
  };
}

/** Identifiant d'un événement du navigateur (dédoublonnage Meta). Jamais pour un achat : `achat-{numero}`. */
export function nouvelId(): string {
  const c = globalThis.crypto;
  if (c?.randomUUID) return c.randomUUID();
  return `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 12)}`;
}

/** Article au format e-commerce GA4 : `item_id` = SKU de la variante = `id` des flux produits. */
export function itemGa4(article: ArticleSuivi, supplements: Record<string, unknown> = {}): Record<string, unknown> {
  const item: Record<string, unknown> = {
    item_id: article.sku,
    item_name: article.nom,
    item_brand: article.marque || undefined,
    item_category: article.categorie || undefined,
    item_variant: article.variante || undefined,
    price: article.prix,
    quantity: article.quantite,
    ...supplements,
  };
  // Pas de clé vide dans le dataLayer
  for (const cle of Object.keys(item)) if (item[cle] === undefined) delete item[cle];
  return item;
}

/** Paramètres d'un événement Meta portant des produits : `content_ids` = SKU des variantes. */
export function chargeMeta(articles: readonly ArticleSuivi[], valeur: number): Record<string, unknown> {
  return {
    content_ids: articles.map((a) => a.sku),
    content_type: 'product',
    contents: articles.map((a) => ({ id: a.sku, quantity: a.quantite, item_price: a.prix })),
    num_items: articles.reduce((somme, a) => somme + a.quantite, 0),
    value: valeur,
    currency: DEVISE,
  };
}

/** Identifiants saisis dans l'administration : refusés s'ils n'ont pas la forme attendue (ils entrent dans une adresse). */
export const FORMAT_ID_GTM = /^GTM-[A-Z0-9]{4,12}$/;
export const FORMAT_ID_PIXEL_META = /^[0-9]{10,20}$/;

/** Adresses des scripts des régies. */
export const URL_GTM = 'https://www.googletagmanager.com/gtm.js';
export const URL_PIXEL_META = 'https://connect.facebook.net/en_US/fbevents.js';

/** Ajoute un script asynchrone à la page, une seule fois par adresse. */
export function chargerScript(document: Document, adresse: string): void {
  if (document.querySelector(`script[src="${adresse}"]`)) return;
  const script = document.createElement('script');
  script.async = true;
  script.src = adresse;
  document.head.appendChild(script);
}
