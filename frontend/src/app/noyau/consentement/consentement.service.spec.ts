import { PLATFORM_ID } from '@angular/core';
import { TestBed } from '@angular/core/testing';

import { ConsentementService, NOM_COOKIE_CONSENTEMENT } from './consentement.service';

function creer(plateforme: 'browser' | 'server' = 'browser'): ConsentementService {
  TestBed.resetTestingModule();
  TestBed.configureTestingModule({ providers: [{ provide: PLATFORM_ID, useValue: plateforme }] });
  return TestBed.inject(ConsentementService);
}

function viderCookie(): void {
  document.cookie = `${NOM_COOKIE_CONSENTEMENT}=; Max-Age=0; Path=/`;
}

function poserCookie(valeur: string): void {
  document.cookie = `${NOM_COOKIE_CONSENTEMENT}=${valeur}; Path=/`;
}

describe('ConsentementService', () => {
  beforeEach(viderCookie);
  afterEach(() => {
    viderCookie();
    vi.useRealTimers();
  });

  it('sans choix, tout est refusé et le bandeau s’affiche après l’hydratation seulement', () => {
    const service = creer();
    expect(service.choix()).toBeNull();
    expect(service.audience()).toBe(false);
    expect(service.publicite()).toBe(false);
    // Avant l'hydratation : rien à afficher (pas de décalage, pas de HTML serveur)
    expect(service.bandeauVisible()).toBe(false);
    service.initialiser();
    expect(service.bandeauVisible()).toBe(true);
  });

  it('pendant le rendu serveur, aucun cookie n’est lu ni écrit et le bandeau n’existe pas', () => {
    const service = creer('server');
    service.initialiser();
    service.toutAccepter();
    expect(service.bandeauVisible()).toBe(false);
    expect(document.cookie).not.toContain(NOM_COOKIE_CONSENTEMENT);
  });

  it('« Tout accepter » enregistre les deux finalités dans le cookie lu par le serveur', () => {
    const service = creer();
    service.initialiser();
    service.toutAccepter();

    expect(service.audience()).toBe(true);
    expect(service.publicite()).toBe(true);
    expect(service.bandeauVisible()).toBe(false);
    expect(document.cookie).toMatch(/bi_consentement=v1\.a1\.p1\.\d{10}/);
  });

  it('« Tout refuser » enregistre un refus : le bandeau ne revient pas', () => {
    const service = creer();
    service.initialiser();
    service.toutRefuser();

    expect(service.publicite()).toBe(false);
    expect(service.bandeauVisible()).toBe(false);
    expect(document.cookie).toMatch(/bi_consentement=v1\.a0\.p0\.\d{10}/);
  });

  it('une personnalisation garde les finalités indépendantes', () => {
    const service = creer();
    service.enregistrer({ audience: true, publicite: false });
    expect(document.cookie).toMatch(/bi_consentement=v1\.a1\.p0\./);
    expect(service.audience()).toBe(true);
    expect(service.publicite()).toBe(false);
  });

  it('relit le choix d’une visite précédente sans réafficher le bandeau', () => {
    poserCookie(`v1.a1.p1.${Math.floor(Date.now() / 1000)}`);
    const service = creer();
    service.initialiser();
    expect(service.publicite()).toBe(true);
    expect(service.bandeauVisible()).toBe(false);
  });

  it('le choix expire au bout de six mois : tout est refusé et le bandeau revient', () => {
    const il_y_a_sept_mois = Math.floor(Date.now() / 1000) - 214 * 86_400;
    poserCookie(`v1.a1.p1.${il_y_a_sept_mois}`);
    const service = creer();
    service.initialiser();
    expect(service.publicite()).toBe(false);
    expect(service.bandeauVisible()).toBe(true);
  });

  it('ignore un cookie illisible ou d’une autre version', () => {
    for (const valeur of ['oui', 'v2.a1.p1.1', 'v1.a1.p1', 'v1.a3.p1.100']) {
      poserCookie(valeur);
      expect(creer().choix()).toBeNull();
    }
  });

  it('le lien du pied de page rouvre le bandeau, et « fermer » le referme sans changer le choix', () => {
    const service = creer();
    service.initialiser();
    service.toutAccepter();
    expect(service.bandeauVisible()).toBe(false);

    service.rouvrir();
    expect(service.bandeauVisible()).toBe(true);
    expect(service.modificationDemandee()).toBe(true);

    service.fermer();
    expect(service.bandeauVisible()).toBe(false);
    expect(service.publicite()).toBe(true);
  });

  it('retirer la publicité après l’avoir acceptée met à jour le choix', () => {
    const service = creer();
    service.toutAccepter();
    service.enregistrer({ audience: true, publicite: false });
    expect(service.publicite()).toBe(false);
    expect(document.cookie).toMatch(/v1\.a1\.p0\./);
  });
});
