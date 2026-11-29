import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { beforeEach, describe, expect, it } from 'vitest';

import { ApiAdminService } from './api-admin.service';

const refus = () =>
  new HttpErrorResponse({ status: 403, error: { code: 'REAUTHENTIFICATION_REQUISE' } });

describe('ApiAdminService — réauthentification', () => {
  let api: ApiAdminService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    api = TestBed.inject(ApiAdminService);
    http = TestBed.inject(HttpTestingController);
  });

  it('ouvre la fenêtre de code puis rejoue l’action une seule fois', async () => {
    let appels = 0;
    const resultat = api.appeler(async () => {
      appels++;
      if (appels === 1) throw refus();
      return 'fait';
    });
    await Promise.resolve();
    await Promise.resolve();
    expect(api.reauthentificationOuverte()).toBe(true);

    const validation = api.validerCode('123456');
    http.expectOne('/api/admin/reauthentification').flush({});
    await validation;
    expect(await resultat).toBe('fait');
    expect(appels).toBe(2);
    expect(api.reauthentificationOuverte()).toBe(false);
  });

  it('annuler la fenêtre laisse remonter le refus d’origine', async () => {
    const resultat = api.appeler(async () => {
      throw refus();
    });
    await Promise.resolve();
    await Promise.resolve();
    api.annulerCode();
    await expect(resultat).rejects.toBeInstanceOf(HttpErrorResponse);
  });

  it('une autre erreur 403 n’ouvre pas la fenêtre', async () => {
    await expect(
      api.appeler(async () => {
        throw new HttpErrorResponse({ status: 403, error: { code: 'ACCES_REFUSE' } });
      }),
    ).rejects.toBeInstanceOf(HttpErrorResponse);
    expect(api.reauthentificationOuverte()).toBe(false);
  });

  it('un téléchargement refusé pour réauthentification ouvre la fenêtre de code (l’erreur arrive en Blob)', async () => {
    const resultat = api.telecharger('/api/admin/factures/export.csv', { du: '2026-11-01', au: '2026-11-30' }, 'x.csv').catch((e) => e);
    const requete = http.expectOne((r) => r.url === '/api/admin/factures/export.csv');
    expect(requete.request.params.get('du')).toBe('2026-11-01');
    requete.flush(new Blob([JSON.stringify({ code: 'REAUTHENTIFICATION_REQUISE' })], { type: 'application/json' }), {
      status: 403,
      statusText: 'Forbidden',
    });
    for (let i = 0; i < 10 && !api.reauthentificationOuverte(); i++) await new Promise((r) => setTimeout(r));
    expect(api.reauthentificationOuverte()).toBe(true);

    api.annulerCode();
    const erreur = await resultat;
    expect(erreur).toBeInstanceOf(HttpErrorResponse);
    expect((erreur as HttpErrorResponse).error).toEqual({ code: 'REAUTHENTIFICATION_REQUISE' });
  });
});
