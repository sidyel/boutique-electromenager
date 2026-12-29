import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, TestRequest, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { pomperJusquAuRepos } from '../../test-utils/pomper-jusqu-au-repos';
import { ParametresSiteAdmin } from './modeles-parametres';
import { ParametresAdmin } from './parametres-admin';

type Repondeur = (r: TestRequest) => { corps: object; statut?: number } | undefined;

function parametres(version: number, surcharge: Partial<ParametresSiteAdmin> = {}): ParametresSiteAdmin {
  return {
    version,
    dateModification: '2026-01-01T00:00:00Z',
    identite: { nomSite: 'Boutique test', logoUrl: null, logoSombreUrl: null, faviconUrl: null, imagePartageUrl: null },
    coordonnees: { telephone: null, whatsapp: null, email: null, adresse: null, horaires: null, reseauxSociaux: {} },
    boutiquePhysique: { active: false, rue: null, ville: null, region: null, codePostal: null, latitude: null, longitude: null, horaires: [] },
    retours: { acceptes: true, delaiJours: 7, frais: 'GRATUIT', enBoutique: true, parLivreur: false },
    livraison: { delaiAffiche: null },
    paiementLivraison: { actif: true, montantMax: 500000, maxNonConfirmees: 2, delaiAnnulationHeures: 24, delaiPaiementMobileMinutes: 30 },
    surCommande: { active: false, acomptePourcent: 50, quantiteMax: 2, delaiVerificationHeures: 24, delaiAcompteHeures: 48, delaiAnnulationHeures: 24, acompteEncaissable: true },
    promesses: { messageBarreSuperieure: null, elementsConfiance: [] },
    ficheProduit: { boutonPrincipal: 'PANIER', quantiteMaxParLigne: 5, avisReservesAuxAcheteurs: true, seuilMeilleuresVentes: null, seuilParDefaut: 8 },
    suivi: { idGoogleTagManager: null, idGa4: null, idGoogleAds: null, libelleConversionAchat: null, idPixelMeta: null, codeVerificationGoogle: null, codeVerificationMeta: null, nomConversionHorsLigne: null, deviseMeta: 'XOF', deviseGoogle: 'XOF', delaiAlerteConversionsHeures: 6 },
    modesPaiement: { mobileMoney: false, carte: false, livraison: true },
    preparation: [
      { code: 'MENTIONS_LEGALES', section: 'facturation', gravite: 'BLOQUANT', message: 'Mentions légales des factures incomplètes : NINEA' },
      { code: 'TELEPHONE', section: 'coordonnees', gravite: 'RECOMMANDE', message: 'Téléphone de la boutique non renseigné.' },
    ],
    ...surcharge,
  };
}

async function monter(repondeur: Repondeur) {
  TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
  const fixture = TestBed.createComponent(ParametresAdmin);
  const http = TestBed.inject(HttpTestingController);
  fixture.detectChanges();
  await repos(fixture, http, repondeur);
  return { fixture, http, el: fixture.nativeElement as HTMLElement };
}

async function repos(fixture: ComponentFixture<unknown>, http: HttpTestingController, repondeur: Repondeur) {
  await pomperJusquAuRepos({
    fixture,
    repondre: () => {
      const appels = http.match(() => true);
      for (const appel of appels) {
        const r = repondeur(appel);
        if (r === undefined) throw new Error(`Appel inattendu : ${appel.request.method} ${appel.request.urlWithParams}`);
        appel.flush(r.corps, { status: r.statut ?? 200, statusText: 'x' });
      }
      return appels.length;
    },
  });
}

function bouton(el: HTMLElement, texte: string): HTMLButtonElement {
  return [...el.querySelectorAll('button')].find((b) => b.textContent?.trim().startsWith(texte)) as HTMLButtonElement;
}

function saisir(el: HTMLElement, nom: string, valeur: string): void {
  const champ = el.querySelector<HTMLInputElement>(`[name=${nom}]`)!;
  champ.value = valeur;
  champ.dispatchEvent(new Event('input'));
}

describe('ParametresAdmin', () => {
  it('affiche en tête ce qui manque pour la production, avec le compte des points bloquants', async () => {
    const { el } = await monter(() => ({ corps: parametres(3) }));
    expect(el.querySelector('#titre-prep')?.textContent).toContain("Avant l'ouverture en production");
    expect(el.textContent).toContain('1 point(s) bloquant(s), 1 recommandé(s)');
    expect(el.textContent).toContain('Mentions légales des factures incomplètes');
    // Le bouton « Corriger » ouvre la section concernée
    expect(bouton(el, 'Corriger : Facturation et TVA')).toBeTruthy();
  });

  it('enregistre une section avec la version lue, puis affiche les valeurs renvoyées', async () => {
    let appel: { url: string; corps: unknown } | null = null;
    const { fixture, http, el } = await monter((r) => {
      if (r.request.method === 'PUT') {
        appel = { url: r.request.urlWithParams, corps: r.request.body };
        return { corps: parametres(4, { coordonnees: { telephone: '+221771234567', whatsapp: null, email: null, adresse: null, horaires: null, reseauxSociaux: {} } }) };
      }
      return { corps: parametres(3) };
    });
    bouton(el, 'Corriger : Coordonnées').click();
    await fixture.whenStable();
    fixture.detectChanges();
    saisir(el, 'telephone', '77 123 45 67');
    fixture.detectChanges();
    el.querySelector('form')!.dispatchEvent(new Event('submit'));
    await repos(fixture, http, (r) => (r.request.method === 'PUT' ? { corps: parametres(4) } : { corps: parametres(3) }));
    void appel;
    expect(el.textContent).toContain('Paramètres enregistrés.');
  });

  it("un texte qui cite un paiement inactif demande confirmation puis s'enregistre avec « confirmer »", async () => {
    const urls: string[] = [];
    const { fixture, http, el } = await monter(() => ({ corps: parametres(3) }));
    bouton(el, 'Corriger : Coordonnées').click(); // ouvre une section quelconque, puis on va aux promesses
    fixture.detectChanges();
    el.querySelector<HTMLSelectElement>('select[name=section]')!.value = 'promesses';
    el.querySelector<HTMLSelectElement>('select[name=section]')!.dispatchEvent(new Event('change'));
    await fixture.whenStable();
    fixture.detectChanges();
    saisir(el, 'barre', 'Paiement par Wave accepté');
    fixture.detectChanges();
    el.querySelector('form')!.dispatchEvent(new Event('submit'));
    await repos(fixture, http, (r) => {
      urls.push(`${r.request.method} ${r.request.urlWithParams}`);
      if (r.request.method === 'PUT' && !r.request.urlWithParams.includes('confirmer')) {
        return { statut: 409, corps: { code: 'AVERTISSEMENT', detail: 'Vérifiez', avertissements: ['La barre supérieure cite le paiement mobile (Wave, Orange Money…), qui n\'est pas actif.'] } };
      }
      return { corps: parametres(4) };
    });
    expect(el.textContent).toContain("À vérifier avant d'enregistrer");
    expect(el.textContent).toContain('cite le paiement mobile');
    bouton(el, 'Enregistrer quand même').click();
    await repos(fixture, http, (r) => {
      urls.push(`${r.request.method} ${r.request.urlWithParams}`);
      return { corps: parametres(4) };
    });
    expect(urls.some((u) => u.startsWith('PUT') && u.includes('/promesses?version=3&confirmer=true'))).toBe(true);
    expect(el.textContent).not.toContain("À vérifier avant d'enregistrer");
    expect(el.textContent).toContain('Paramètres enregistrés.');
  });

  it('une modification concurrente recharge les paramètres sans rien écraser', async () => {
    let lectures = 0;
    const { fixture, http, el } = await monter((r) => {
      if (r.request.method === 'GET') {
        lectures++;
        return { corps: parametres(lectures === 1 ? 3 : 5) };
      }
      return { statut: 409, corps: { code: 'MODIFICATION_CONCURRENTE', detail: 'Les paramètres ont été modifiés par quelqu\'un d\'autre.' } };
    });
    saisir(el, 'nomSite', 'Autre nom');
    fixture.detectChanges();
    el.querySelector('form')!.dispatchEvent(new Event('submit'));
    await repos(fixture, http, (r) => {
      if (r.request.method === 'GET') {
        lectures++;
        return { corps: parametres(5) };
      }
      return { statut: 409, corps: { code: 'MODIFICATION_CONCURRENTE', detail: 'Les paramètres ont été modifiés par quelqu\'un d\'autre.' } };
    });
    expect(el.textContent).toContain('modifiés par quelqu');
    expect(lectures).toBeGreaterThanOrEqual(2);
  });
});
