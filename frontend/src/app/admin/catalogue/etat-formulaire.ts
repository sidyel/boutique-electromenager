import { signal } from '@angular/core';

import { lireErreur } from '../../noyau/auth/erreurs-api';

/** Codes métier du serveur qui concernent un seul champ : le message va sous ce champ. */
const CHAMP_PAR_CODE: Record<string, string> = {
  SLUG_DEJA_UTILISE: 'slug',
  SLUG_INVALIDE: 'slug',
  CLE_DEJA_UTILISEE: 'cle',
  OPTION_UTILISEE: 'options',
  ORDRE_CARTE_PRIS: 'ordreCarte',
  TYPE_FIGE: 'type',
  CATEGORIE_PARENT_INVALIDE: 'parentId',
  CATEGORIE_PARENT_INCONNUE: 'parentId',
  CATEGORIE_PARENT_INACTIF: 'parentId',
  CATEGORIE_TROP_PROFONDE: 'parentId',
  PERIODE_INVALIDE: 'dateFin',
};

/** Renommage d'un élément utilisé : le serveur refuse sans `?confirmerRenommage=true` et donne le message à montrer. */
export const RENOMMAGE_A_CONFIRMER = 'RENOMMAGE_A_CONFIRMER';

/**
 * État d'erreur d'un formulaire de référentiel (marques, catégories, collections, caractéristiques) : erreurs par champ
 * (validation du serveur ou code métier propre à un champ), message général sinon, et renommage à confirmer.
 */
export class EtatFormulaire {
  readonly champs = signal<Record<string, string>>({});
  readonly general = signal<string | null>(null);
  /** Message du serveur à confirmer avant de renommer un élément utilisé. */
  readonly aConfirmer = signal<string | null>(null);

  erreur(champ: string): string | null {
    return this.champs()[champ] ?? null;
  }

  effacer(): void {
    this.champs.set({});
    this.general.set(null);
    this.aConfirmer.set(null);
  }

  /**
   * Range l'erreur : renommage à confirmer, erreurs sous les champs (curseur placé sur le premier, dans `racine`), ou
   * message général. Renvoie le code du serveur.
   */
  traiter(e: unknown, racine?: HTMLElement): string | null {
    const lue = lireErreur(e);
    if (lue.code === RENOMMAGE_A_CONFIRMER) {
      this.champs.set({});
      this.general.set(null);
      this.aConfirmer.set(lue.message);
      return lue.code;
    }
    const champs = { ...lue.champs };
    const champ = lue.code ? CHAMP_PAR_CODE[lue.code] : undefined;
    if (champ && !champs[champ]) champs[champ] = lue.message;
    this.champs.set(champs);
    this.aConfirmer.set(null);
    const noms = Object.keys(champs);
    this.general.set(noms.length === 0 ? lue.message : noms.length === 1 && champ ? null : 'Corrigez les champs signalés en rouge.');
    if (noms.length && racine) {
      // Après le rendu du message : le lecteur d'écran annonce le champ et son erreur
      setTimeout(() => racine.querySelector<HTMLElement>(`[name="${noms[0]}"]`)?.focus());
    }
    return lue.code;
  }
}

/** Adresse PUT avec la confirmation de renommage quand l'utilisateur l'a donnée. */
export function avecConfirmation(url: string, confirme: boolean): string {
  return confirme ? `${url}?confirmerRenommage=true` : url;
}
