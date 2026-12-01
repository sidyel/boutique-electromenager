import { ChoixConsentement } from '../consentement/consentement.service';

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
