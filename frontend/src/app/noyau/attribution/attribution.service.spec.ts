import { PLATFORM_ID } from '@angular/core';
import { TestBed } from '@angular/core/testing';

import { ConsentementService } from '../consentement/consentement.service';
import { AttributionService, construireTouche, lireIdentifiants } from './attribution.service';

const SITE = 'boutique.sn';

describe('construireTouche', () => {
  it('lit les UTM et garde la page d’arrivée sans identifiant de régie', () => {
    const touche = construireTouche(
      'https://boutique.sn/categorie/splits-muraux?utm_source=facebook&utm_medium=cpc&utm_campaign=soldes&gclid=ABC&fbclid=DEF&page=2',
      'https://l.facebook.com/',
      SITE,
    );

    expect(touche).toMatchObject({ source: 'facebook', medium: 'cpc', campagne: 'soldes', direct: false });
    expect(touche.page).toBe('/categorie/splits-muraux?utm_source=facebook&utm_medium=cpc&utm_campaign=soldes&page=2');
    expect(JSON.stringify(touche)).not.toMatch(/gclid|fbclid|ABC|DEF/);
  });

  it('classe un moteur de recherche en « organic » et un autre site en « referral »', () => {
    expect(construireTouche('https://boutique.sn/', 'https://www.google.com/', SITE)).toMatchObject({
      source: 'www.google.com',
      medium: 'organic',
      direct: false,
    });
    expect(construireTouche('https://boutique.sn/', 'https://blog.exemple.sn/avis', SITE)).toMatchObject({
      source: 'blog.exemple.sn',
      medium: 'referral',
    });
  });

  it('une visite directe, ou venue du site lui-même, est « direct »', () => {
    expect(construireTouche('https://boutique.sn/', '', SITE).direct).toBe(true);
    expect(construireTouche('https://boutique.sn/panier', 'https://boutique.sn/', SITE).direct).toBe(true);
  });

  it('nettoie les caractères de contrôle et tronque les valeurs', () => {
    const touche = construireTouche(
      `https://boutique.sn/?utm_source=a%00b%0Ac&utm_campaign=${'x'.repeat(400)}`,
      '',
      SITE,
    );

    expect(touche.source).toBe('a b c');
    expect(touche.campagne).toHaveLength(100);
  });
});

describe('AttributionService', () => {
  function creer(plateforme: 'browser' | 'server' = 'browser') {
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({ providers: [{ provide: PLATFORM_ID, useValue: plateforme }] });
    return TestBed.inject(AttributionService);
  }

  function viderCookie(): void {
    for (const nom of ['em_attribution', 'em_identifiants', 'em_consentement', '_fbp', '_fbc']) {
      document.cookie = `${nom}=; Max-Age=0; Path=/`;
    }
  }

  beforeEach(viderCookie);
  afterEach(viderCookie);

  it('ne touche à aucun cookie pendant le rendu serveur', () => {
    const service = creer('server');
    service.capturer();
    expect(document.cookie).not.toContain('em_attribution');
    expect(service.lire()).toBeNull();
  });

  it('garde le premier contact et le dernier contact non direct', () => {
    const service = creer();
    // Aucun UTM dans l'URL des tests (about:blank / localhost sans paramètre) : une visite directe
    service.capturer();
    expect(service.lire()).toMatchObject({ utmSource: '(direct)', premiereSource: '(direct)' });

    // Un contact publicitaire remplace le dernier contact, jamais le premier
    document.cookie = `em_attribution=${encodeURIComponent(
      JSON.stringify({
        premier: { source: 'google', medium: 'organic', campagne: null, contenu: null, terme: null, page: '/', referent: null, direct: false },
        dernier: { source: 'facebook', medium: 'cpc', campagne: 'soldes', contenu: null, terme: null, page: '/promo', referent: null, direct: false },
      }),
    )}; Path=/`;
    // Une visite directe ne remplace rien
    service.capturer();
    expect(service.lire()).toMatchObject({
      utmSource: 'facebook',
      utmCampagne: 'soldes',
      pageArrivee: '/promo',
      premiereSource: 'google',
      premierMedium: 'organic',
    });
  });

  it('ignore un cookie illisible', () => {
    document.cookie = 'em_attribution=%7Bpas-du-json; Path=/';
    expect(creer().lire()).toBeNull();
  });

  describe('identifiants publicitaires (gclid, fbclid, _fbp, _fbc)', () => {
    it('lit aussi gbraid et wbraid, les clics Google des appareils Apple', () => {
      expect(lireIdentifiants('https://boutique.sn/?wbraid=WB1', 1)).toMatchObject({ wbraid: 'WB1', gbraid: null, gclid: null });
      expect(lireIdentifiants('https://boutique.sn/?gbraid=GB1', 1)).toMatchObject({ gbraid: 'GB1' });
      expect(lireIdentifiants('https://boutique.sn/?page=2', 1)).toBeNull();
    });

    function poserUneVisite(service: AttributionService, consentement: ConsentementService, publicite: boolean) {
      // Une attribution déjà enregistrée, puis un contact dont l'adresse porte les identifiants
      service.capturer();
      (service as unknown as { enAttente: unknown }).enAttente = lireIdentifiants(
        'https://boutique.sn/?gclid=GCL123&fbclid=FBC456',
        1_700_000_000_000,
      );
      if (publicite) consentement.enregistrer({ audience: false, publicite: true });
      else consentement.enregistrer({ audience: true, publicite: false });
      TestBed.tick();
    }

    it('sans consentement publicitaire, rien n’est enregistré ni envoyé avec la commande', () => {
      const service = creer();
      poserUneVisite(service, TestBed.inject(ConsentementService), false);

      expect(document.cookie).not.toContain('em_identifiants');
      expect(service.lire()).toMatchObject({ gclid: null, fbclid: null, fbp: null, fbc: null });
    });

    it('avec le consentement donné APRÈS l’arrivée, les identifiants vus à l’arrivée sont gardés', () => {
      const service = creer();
      poserUneVisite(service, TestBed.inject(ConsentementService), true);

      expect(document.cookie).toContain('em_identifiants');
      expect(service.lire()).toMatchObject({
        gclid: 'GCL123',
        fbclid: 'FBC456',
        // `_fbc` construit au format de Meta : fb.1.{horodatage en ms}.{fbclid}
        fbc: 'fb.1.1700000000000.FBC456',
      });
    });

    it('préfère les cookies `_fbp` et `_fbc` posés par le pixel', () => {
      const service = creer();
      document.cookie = '_fbp=fb.1.111.222; Path=/';
      document.cookie = '_fbc=fb.1.333.REEL; Path=/';
      poserUneVisite(service, TestBed.inject(ConsentementService), true);

      expect(service.lire()).toMatchObject({ fbp: 'fb.1.111.222', fbc: 'fb.1.333.REEL' });
    });

    it('retirer le consentement efface les identifiants et les cookies de Meta', () => {
      const service = creer();
      const consentement = TestBed.inject(ConsentementService);
      document.cookie = '_fbp=fb.1.111.222; Path=/';
      poserUneVisite(service, consentement, true);
      expect(document.cookie).toContain('em_identifiants');

      consentement.enregistrer({ audience: false, publicite: false });
      TestBed.tick();

      expect(document.cookie).not.toContain('em_identifiants');
      expect(document.cookie).not.toContain('_fbp');
      expect(service.lire()).toMatchObject({ gclid: null, fbclid: null, fbp: null, fbc: null });
    });
  });

  describe('lireIdentifiants', () => {
    it('lit gclid et fbclid, ou renvoie null', () => {
      expect(lireIdentifiants('https://boutique.sn/?gclid=A', 5)).toEqual({ gclid: 'A', gbraid: null, wbraid: null, fbclid: null, date: 5 });
      expect(lireIdentifiants('https://boutique.sn/?utm_source=x')).toBeNull();
    });
  });
});
