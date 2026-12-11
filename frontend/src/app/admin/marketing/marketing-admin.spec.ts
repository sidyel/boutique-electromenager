import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, TestRequest, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { pomperJusquAuRepos } from '../../test-utils/pomper-jusqu-au-repos';
import { BannieresAdmin } from './bannieres-admin';
import { CodesPromoAdmin } from './codes-promo-admin';
import { DetailBanniere, DetailCodePromo, LigneBanniere, LigneCodePromo, depuisChampDate, versChampDate } from './modeles-marketing';

type Repondeur = (r: TestRequest) => { corps: unknown; statut?: number } | undefined;

async function repos(fixture: ComponentFixture<unknown>, http: HttpTestingController, repondeur: Repondeur, vus: TestRequest[]) {
  await pomperJusquAuRepos({
    fixture,
    repondre: () => {
      const appels = http.match(() => true);
      for (const appel of appels) {
        vus.push(appel);
        const r = repondeur(appel);
        if (r === undefined) throw new Error(`Appel inattendu : ${appel.request.method} ${appel.request.urlWithParams}`);
        appel.flush(r.corps as object, { status: r.statut ?? 200, statusText: 'x' });
      }
      return appels.length;
    },
  });
}

function bouton(el: HTMLElement, texte: string): HTMLButtonElement {
  return [...el.querySelectorAll('button')].find((b) => b.textContent?.trim().startsWith(texte)) as HTMLButtonElement;
}

const CATEGORIES = [{ id: 7, nom: 'Splits muraux', slug: 'splits-muraux', enfants: [] }];

// ------------------------------------------------------------------------------------------------ codes promo

function ligneCode(surcharge: Partial<LigneCodePromo> = {}): LigneCodePromo {
  return {
    id: 1, code: 'RENTREE10', type: 'POURCENTAGE', valeur: 10, dateDebut: null, dateFin: null, utilisationsMax: 100,
    nombreUtilisations: 0, actif: true, etat: 'ACTIF', ...surcharge,
  };
}

function detailCode(surcharge: Partial<DetailCodePromo> = {}): DetailCodePromo {
  return {
    ...ligneCode(), version: 4, montantMinimum: 50000, utilisationsParClient: 1, categories: [], autorisePacks: false,
    statistiques: { commandes: 0, remiseTotale: 0, chiffreAffaires: 0 }, ...surcharge,
  };
}

async function monterCodes(detail: DetailCodePromo) {
  TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
  const fixture = TestBed.createComponent(CodesPromoAdmin);
  const http = TestBed.inject(HttpTestingController);
  const vus: TestRequest[] = [];
  const repondeur: Repondeur = (r) => {
    const { method, url } = r.request;
    if (url.startsWith('/api/parametres')) return { corps: { nomSite: 'Boutique' } };
    if (method === 'GET' && url === '/api/admin/codes-promo') return { corps: [ligneCode({ nombreUtilisations: detail.nombreUtilisations })] };
    if (method === 'GET' && url === '/api/admin/codes-promo/1') return { corps: detail };
    if (method === 'GET' && url === '/api/admin/categories') return { corps: CATEGORIES };
    if (method === 'PUT' && url === '/api/admin/codes-promo/1') return { corps: { ...detail, version: detail.version + 1 } };
    return undefined;
  };
  fixture.detectChanges();
  await repos(fixture, http, repondeur, vus);
  return { fixture, http, vus, repondeur, el: fixture.nativeElement as HTMLElement };
}

describe('CodesPromoAdmin', () => {
  it('liste les codes avec leur état et leurs utilisations', async () => {
    const { el } = await monterCodes(detailCode());
    expect(el.querySelector('.code__nom')?.textContent).toBe('RENTREE10');
    expect(el.querySelector('.etat')?.textContent).toContain('Actif');
    expect(el.textContent).toContain('0 / 100 utilisation(s)');
  });

  it('enregistre avec la version lue et la période en heure de Dakar', async () => {
    const { fixture, http, vus, repondeur, el } = await monterCodes(detailCode({ dateFin: '2026-12-31T23:59:00Z' }));
    el.querySelector<HTMLButtonElement>('.code')!.click();
    await repos(fixture, http, repondeur, vus);
    expect((el.querySelector('[name=fin]') as HTMLInputElement).value).toBe('2026-12-31T23:59');

    bouton(el, 'Enregistrer').click();
    await repos(fixture, http, repondeur, vus);
    const put = vus.find((r) => r.request.method === 'PUT')!;
    expect(put.request.body).toMatchObject({ code: 'RENTREE10', version: 4, dateFin: '2026-12-31T23:59:00Z', type: 'POURCENTAGE' });
  });

  it('un code déjà utilisé ne se supprime pas et ne change plus de nom, il se désactive', async () => {
    const { fixture, http, vus, repondeur, el } = await monterCodes(
      detailCode({ nombreUtilisations: 3, statistiques: { commandes: 3, remiseTotale: 15000, chiffreAffaires: 240000 } }));
    el.querySelector<HTMLButtonElement>('.code')!.click();
    await repos(fixture, http, repondeur, vus);
    expect(bouton(el, 'Supprimer').disabled).toBe(true);
    expect((el.querySelector('[name=code]') as HTMLInputElement).disabled).toBe(true);
    expect(el.textContent).toContain('Décochez « Code actif »');
    expect(el.querySelector('.stats')?.textContent).toContain('3');
  });
});

// ------------------------------------------------------------------------------------------------ bannières

function ligneBanniere(surcharge: Partial<LigneBanniere> = {}): LigneBanniere {
  return {
    id: 5, emplacement: 'ACCUEIL_CARROUSEL', categorieId: null, categorieNom: null, imageOrdinateurUrl: 'https://x.test/o.jpg',
    imageMobileUrl: 'https://x.test/m.jpg', titre: 'Soldes', position: 0, actif: true, dateDebut: null, dateFin: null, etat: 'ACTIVE', ...surcharge,
  };
}

function detailBanniere(surcharge: Partial<DetailBanniere> = {}): DetailBanniere {
  return {
    ...ligneBanniere(), version: 2, imageOrdinateurIdPublic: 'o-1', imageMobileIdPublic: 'm-1', texteAlternatif: 'Soldes de rentrée',
    sousTitre: null, texteBouton: null, lien: '/categorie/splits-muraux', ...surcharge,
  };
}

async function monterBannieres(detail: DetailBanniere, repondreAuPut?: () => { corps: unknown; statut?: number }) {
  TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
  const fixture = TestBed.createComponent(BannieresAdmin);
  const http = TestBed.inject(HttpTestingController);
  const vus: TestRequest[] = [];
  const repondeur: Repondeur = (r) => {
    const { method, url } = r.request;
    if (url.startsWith('/api/parametres')) return { corps: { nomSite: 'Boutique' } };
    if (method === 'GET' && url === '/api/admin/bannieres') return { corps: [ligneBanniere()] };
    if (method === 'GET' && url === '/api/admin/bannieres/5') return { corps: detail };
    if (method === 'GET' && url === '/api/admin/categories') return { corps: CATEGORIES };
    if (method === 'PUT' && url.startsWith('/api/admin/bannieres/5')) {
      return repondreAuPut ? repondreAuPut() : { corps: { ...detail, version: detail.version + 1 } };
    }
    return undefined;
  };
  fixture.detectChanges();
  await repos(fixture, http, repondeur, vus);
  return { fixture, http, vus, repondeur, el: fixture.nativeElement as HTMLElement };
}

describe('BannieresAdmin', () => {
  it('ouvre une bannière avec ses deux images et son état', async () => {
    const { fixture, http, vus, repondeur, el } = await monterBannieres(detailBanniere());
    expect(el.querySelector('.ban__nom')?.textContent).toBe('Soldes');
    expect(el.querySelector('.ban__meta')?.textContent).toContain('Affichée');
    el.querySelector<HTMLButtonElement>('.ban')!.click();
    await repos(fixture, http, repondeur, vus);
    expect(el.querySelectorAll('.image img').length).toBe(2);
  });

  it('un avertissement de paiement inactif se confirme avec « Enregistrer quand même »', async () => {
    let appels = 0;
    const { fixture, http, vus, repondeur, el } = await monterBannieres(detailBanniere(), () => {
      appels++;
      return appels === 1
        ? { corps: { code: 'AVERTISSEMENT', detail: 'Vérifiez', avertissements: ['Le titre de la bannière cite le paiement mobile (Wave, Orange Money…), qui n\'est pas actif.'] }, statut: 409 }
        : { corps: detailBanniere({ version: 3 }) };
    });
    el.querySelector<HTMLButtonElement>('.ban')!.click();
    await repos(fixture, http, repondeur, vus);

    bouton(el, 'Enregistrer').click();
    await repos(fixture, http, repondeur, vus);
    expect(el.querySelector('.avert')?.textContent).toContain('paiement mobile');
    expect(vus.filter((r) => r.request.method === 'PUT')[0].request.url).not.toContain('confirmer');

    bouton(el, 'Enregistrer quand même').click();
    await repos(fixture, http, repondeur, vus);
    const puts = vus.filter((r) => r.request.method === 'PUT');
    expect(puts[1].request.url).toBe('/api/admin/bannieres/5?confirmer=true');
    expect(puts[1].request.body).toMatchObject({ version: 2, lien: '/categorie/splits-muraux' });
    expect(el.querySelector('.avert')).toBeNull();
  });
});

describe('dates des formulaires', () => {
  it('convertit sans décalage entre l\'instant ISO et le champ datetime-local', () => {
    expect(versChampDate('2026-12-01T09:00:00Z')).toBe('2026-12-01T09:00');
    expect(versChampDate(null)).toBe('');
    expect(depuisChampDate('2026-12-01T09:00')).toBe('2026-12-01T09:00:00Z');
    expect(depuisChampDate('')).toBeNull();
  });
});
