import { DOCUMENT } from '@angular/common';
import { Injectable, computed, inject, signal } from '@angular/core';

import { PlateformeService } from '../plateforme.service';

/** Cookie premier-partie lu aussi par le serveur (`ConsentementService` Java) : même format, même durée. */
export const NOM_COOKIE_CONSENTEMENT = 'em_consentement';
/** Six mois : au-delà, le bandeau revient. */
export const DUREE_CONSENTEMENT_JOURS = 183;

/** Choix du visiteur. Les cookies nécessaires (panier, connexion) ne se refusent pas et ne figurent pas ici. */
export interface ChoixConsentement {
  /** Mesure d'audience (Google Analytics). */
  audience: boolean;
  /** Publicité (Google Ads, Meta) : identifiants de clic, pixel, conversions côté serveur. */
  publicite: boolean;
}

const FORMAT = /^v1\.a([01])\.p([01])\.(\d{1,12})$/;

/**
 * Choix de consentement aux cookies de mesure et de publicité (bandeau, lien du pied de page).
 *
 * - Rien n'est déposé ni envoyé tant que le visiteur n'a pas accepté : sans choix, tout est refusé.
 * - Le choix est un cookie premier-partie (`em_consentement`, 6 mois) que le serveur relit : il ne croit
 *   jamais une valeur envoyée dans le corps d'une requête.
 * - Aucun accès au navigateur pendant le rendu serveur : le bandeau n'apparaît qu'après l'hydratation
 *   (`initialiser`), ce qui évite tout décalage de page.
 */
@Injectable({ providedIn: 'root' })
export class ConsentementService {
  private readonly document = inject(DOCUMENT);
  private readonly navigateur = inject(PlateformeService).estNavigateur;

  private readonly _choix = signal<ChoixConsentement | null>(this.lireCookie());
  private readonly _pret = signal(false);
  private readonly _reouvert = signal(false);

  /** Choix enregistré ; null si le visiteur n'a rien choisi (ou si son choix a plus de 6 mois). */
  readonly choix = this._choix.asReadonly();
  readonly audience = computed(() => this._choix()?.audience === true);
  readonly publicite = computed(() => this._choix()?.publicite === true);

  /** Le bandeau est affiché : aucun choix, ou le visiteur veut le modifier. Jamais pendant le rendu serveur. */
  readonly bandeauVisible = computed(() => this._pret() && (this._choix() === null || this._reouvert()));
  /** Le visiteur a demandé à modifier son choix (lien du pied de page) : le bandeau s'ouvre sur le détail. */
  readonly modificationDemandee = this._reouvert.asReadonly();

  /**
   * À appeler une fois, depuis le cadre des pages publiques, quand la page est chargée et le navigateur inactif
   * (`quandInactif`) : le bandeau n'entre ainsi jamais dans le premier affichage ni dans le calcul du LCP.
   */
  initialiser(): void {
    this._pret.set(this.navigateur);
  }

  toutAccepter(): void {
    this.enregistrer({ audience: true, publicite: true });
  }

  toutRefuser(): void {
    this.enregistrer({ audience: false, publicite: false });
  }

  enregistrer(choix: ChoixConsentement): void {
    this._choix.set(choix);
    this._reouvert.set(false);
    if (!this.navigateur) return;
    const secondes = Math.floor(Date.now() / 1000);
    const valeur = `v1.a${choix.audience ? 1 : 0}.p${choix.publicite ? 1 : 0}.${secondes}`;
    const securise = this.document.location?.protocol === 'https:';
    this.document.cookie =
      `${NOM_COOKIE_CONSENTEMENT}=${valeur}; Max-Age=${DUREE_CONSENTEMENT_JOURS * 86_400}; Path=/; SameSite=Lax` +
      (securise ? '; Secure' : '');
  }

  /** Lien permanent du pied de page : rouvre le bandeau pour changer d'avis. */
  rouvrir(): void {
    this._pret.set(this.navigateur);
    this._reouvert.set(true);
  }

  /** Ferme le bandeau rouvert sans rien changer. */
  fermer(): void {
    this._reouvert.set(false);
  }

  private lireCookie(): ChoixConsentement | null {
    if (!this.navigateur) return null;
    const paire = this.document.cookie.split('; ').find((c) => c.startsWith(`${NOM_COOKIE_CONSENTEMENT}=`));
    const m = paire ? FORMAT.exec(paire.slice(NOM_COOKIE_CONSENTEMENT.length + 1)) : null;
    if (!m) return null;
    const ageSecondes = Date.now() / 1000 - Number(m[3]);
    if (ageSecondes > DUREE_CONSENTEMENT_JOURS * 86_400 || ageSecondes < -86_400) return null;
    return { audience: m[1] === '1', publicite: m[2] === '1' };
  }
}
