import { PLATFORM_ID } from '@angular/core';
import { TestBed } from '@angular/core/testing';

import { ConsentementService } from '../consentement/consentement.service';
import { FenetreRegies } from './regies';
import { SuiviService } from './suivi.service';

const fenetre = window as unknown as FenetreRegies;

function nettoyerRegies(): void {
  delete fenetre.dataLayer;
  delete fenetre.gtag;
  delete fenetre.fbq;
  delete fenetre._fbq;
  document.cookie = 'em_consentement=; Max-Age=0; Path=/';
}

function demarrer(plateforme: 'browser' | 'server' = 'browser'): ConsentementService {
  TestBed.resetTestingModule();
  TestBed.configureTestingModule({ providers: [{ provide: PLATFORM_ID, useValue: plateforme }] });
  TestBed.inject(SuiviService);
  TestBed.tick();
  return TestBed.inject(ConsentementService);
}

/** Commandes poussées dans `dataLayer` (les objets `arguments` de gtag deviennent des tableaux). */
function commandes(): unknown[][] {
  return (fenetre.dataLayer ?? []).map((entree) => Array.from(entree as ArrayLike<unknown>));
}

describe('SuiviService : consentement (Google Consent Mode v2 et pixel Meta)', () => {
  beforeEach(nettoyerRegies);
  afterEach(nettoyerRegies);

  it('commence par tout refuser, avant toute autre commande', () => {
    demarrer();

    expect(commandes()[0]).toEqual([
      'consent',
      'default',
      {
        ad_storage: 'denied',
        analytics_storage: 'denied',
        ad_user_data: 'denied',
        ad_personalization: 'denied',
        wait_for_update: 500,
      },
    ]);
    // Aucune mise à jour tant que le visiteur n'a rien choisi, et rien du tout pour Meta
    expect(commandes().some((c) => c[1] === 'update')).toBe(false);
    expect(fenetre.fbq).toBeUndefined();
  });

  it('« Tout accepter » accorde les quatre signaux de Google', () => {
    const consentement = demarrer();
    consentement.toutAccepter();
    TestBed.tick();

    expect(commandes().at(-1)).toEqual([
      'consent',
      'update',
      { ad_storage: 'granted', analytics_storage: 'granted', ad_user_data: 'granted', ad_personalization: 'granted' },
    ]);
  });

  it('l’audience seule n’accorde ni la publicité de Google ni le pixel Meta', () => {
    const consentement = demarrer();
    consentement.enregistrer({ audience: true, publicite: false });
    TestBed.tick();

    expect(commandes().at(-1)?.[2]).toEqual({
      ad_storage: 'denied',
      analytics_storage: 'granted',
      ad_user_data: 'denied',
      ad_personalization: 'denied',
    });
    expect(fenetre.fbq).toBeUndefined();
  });

  it('retirer le consentement le révoque aussitôt', () => {
    const consentement = demarrer();
    consentement.toutAccepter();
    TestBed.tick();
    consentement.toutRefuser();
    TestBed.tick();

    expect(commandes().at(-1)?.[2]).toMatchObject({ ad_storage: 'denied', analytics_storage: 'denied' });
  });

  it('un visiteur déjà consentant : la valeur par défaut « refusé » précède la mise à jour', () => {
    document.cookie = `em_consentement=v1.a1.p1.${Math.floor(Date.now() / 1000)}; Path=/`;
    demarrer();

    expect(commandes().map((c) => c[1])).toEqual(['default', 'update']);
  });

  it('pendant le rendu serveur, aucune file n’est créée', () => {
    demarrer('server');
    expect(fenetre.dataLayer).toBeUndefined();
    expect(fenetre.fbq).toBeUndefined();
  });
});
