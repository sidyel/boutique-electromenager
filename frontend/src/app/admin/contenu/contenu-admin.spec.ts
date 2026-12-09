import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, TestRequest, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { pomperJusquAuRepos } from '../../test-utils/pomper-jusqu-au-repos';
import { ApercuGoogle } from './apercu-google';
import { ArticlesAdmin } from './articles-admin';
import { EditeurHtml } from './editeur-html';
import { DetailArticle, DetailPage, LigneArticle, LignePage, ModelePage, slugDepuis } from './modeles-contenu';
import { PagesAdmin } from './pages-admin';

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

function saisir(el: HTMLElement, selecteur: string, valeur: string): void {
  const champ = el.querySelector<HTMLInputElement | HTMLTextAreaElement>(selecteur)!;
  champ.value = valeur;
  champ.dispatchEvent(new Event('input'));
}

// ------------------------------------------------------------------------------------------------ pages

const MODELES: ModelePage[] = [
  { slug: 'cgv', titre: 'Conditions générales de vente', existe: false },
  { slug: 'livraison', titre: 'Livraison', existe: true },
];

function lignePage(surcharge: Partial<LignePage> = {}): LignePage {
  return { id: 3, slug: 'livraison', titre: 'Livraison', publiee: false, aRelire: true, etat: 'BROUILLON', dateModification: '2026-11-30T10:00:00Z', ...surcharge };
}

function detailPage(surcharge: Partial<DetailPage> = {}): DetailPage {
  return {
    ...lignePage(), version: 2, contenu: '<p><strong>À FAIRE RELIRE PAR UN JURISTE</strong></p><p>[À COMPLÉTER : délais]</p>',
    metaTitre: null, metaDescription: null, ...surcharge,
  };
}

async function monterPages(repondreAuPut?: () => { corps: unknown; statut?: number }) {
  TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
  const fixture = TestBed.createComponent(PagesAdmin);
  const http = TestBed.inject(HttpTestingController);
  const vus: TestRequest[] = [];
  const repondeur: Repondeur = (r) => {
    const { method, url } = r.request;
    if (url.startsWith('/api/parametres')) return { corps: { nomSite: 'Boutique' } };
    if (method === 'GET' && url === '/api/admin/pages') return { corps: [lignePage()] };
    if (method === 'GET' && url === '/api/admin/pages/modeles') return { corps: MODELES };
    if (method === 'GET' && url === '/api/admin/pages/3') return { corps: detailPage() };
    if (method === 'POST' && url === '/api/admin/pages/modeles/cgv') return { corps: detailPage({ id: 9, slug: 'cgv', titre: 'Conditions générales de vente' }), statut: 201 };
    if (method === 'GET' && url === '/api/admin/pages/9') return { corps: detailPage({ id: 9, slug: 'cgv' }) };
    if (method === 'PUT' && url.startsWith('/api/admin/pages/3')) return repondreAuPut ? repondreAuPut() : { corps: detailPage({ version: 3 }) };
    return undefined;
  };
  fixture.detectChanges();
  await repos(fixture, http, repondeur, vus);
  return { fixture, http, vus, repondeur, el: fixture.nativeElement as HTMLElement };
}

describe('PagesAdmin', () => {
  it('liste les pages avec leur état et signale celles à relire', async () => {
    const { el } = await monterPages();
    expect(el.querySelector('.ligne__nom')?.textContent).toBe('Livraison');
    expect(el.querySelector('.ligne__meta')?.textContent).toContain('Brouillon');
    expect(el.querySelector('.a-relire')?.textContent).toBe('À relire');
  });

  it('propose seulement les modèles légaux qui n\'existent pas encore, et les crée en brouillon', async () => {
    const { fixture, http, vus, repondeur, el } = await monterPages();
    const boutons = [...el.querySelectorAll('.modeles button')].map((b) => b.textContent?.trim());
    expect(boutons).toEqual(['Créer « Conditions générales de vente »']);
    expect(el.textContent).toContain('À FAIRE RELIRE PAR UN JURISTE');

    bouton(el, 'Créer « Conditions').click();
    await repos(fixture, http, repondeur, vus);
    expect(vus.some((r) => r.request.method === 'POST' && r.request.url === '/api/admin/pages/modeles/cgv')).toBe(true);
    expect(el.querySelector('.adm-info')?.textContent).toContain('juriste');
    expect((el.querySelector('[name=slug]') as HTMLInputElement).value).toBe('cgv');
  });

  it('publier un modèle non relu demande « Publier quand même », puis envoie confirmer=true', async () => {
    let appels = 0;
    const { fixture, http, vus, repondeur, el } = await monterPages(() => {
      appels++;
      return appels === 1
        ? { corps: { code: 'AVERTISSEMENT', detail: 'Vérifiez', avertissements: ['Cette page est un modèle de départ qui n\'a pas été relu par un juriste.'] }, statut: 409 }
        : { corps: detailPage({ version: 3, publiee: true, etat: 'PUBLIEE' }) };
    });
    el.querySelector<HTMLButtonElement>('.ligne')!.click();
    await repos(fixture, http, repondeur, vus);
    const publiee = el.querySelector<HTMLInputElement>('[name=publiee]')!;
    publiee.click();
    fixture.detectChanges();

    bouton(el, 'Enregistrer').click();
    await repos(fixture, http, repondeur, vus);
    expect(el.querySelector('.avert')?.textContent).toContain('juriste');
    expect(vus.filter((r) => r.request.method === 'PUT')[0].request.url).toBe('/api/admin/pages/3');

    bouton(el, 'Publier quand même').click();
    await repos(fixture, http, repondeur, vus);
    const puts = vus.filter((r) => r.request.method === 'PUT');
    expect(puts[1].request.url).toBe('/api/admin/pages/3?confirmer=true');
    expect(puts[1].request.body).toMatchObject({ version: 2, publiee: true, slug: 'livraison' });
    expect(el.querySelector('.avert')).toBeNull();
  });

  it('annonce la redirection 301 quand l\'adresse change', async () => {
    const { fixture, http, vus, repondeur, el } = await monterPages();
    el.querySelector<HTMLButtonElement>('.ligne')!.click();
    await repos(fixture, http, repondeur, vus);
    expect(el.textContent).not.toContain('redirigera');
    saisir(el, '[name=slug]', 'livraison-dakar');
    fixture.detectChanges();
    expect(el.querySelector('.adm-info')?.textContent).toContain('« /livraison » redirigera vers la nouvelle (301)');
  });

  it('une nouvelle page prend son adresse du titre tant qu\'elle n\'est pas saisie à la main', async () => {
    const { fixture, el } = await monterPages();
    bouton(el, 'Nouvelle page').click();
    fixture.detectChanges();
    await fixture.whenStable();
    saisir(el, '[name=titre]', 'À propos de nous');
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    await fixture.whenStable();
    expect((el.querySelector('[name=slug]') as HTMLInputElement).value).toBe('a-propos-de-nous');
  });
});

// ------------------------------------------------------------------------------------------------ articles

function ligneArticle(surcharge: Partial<LigneArticle> = {}): LigneArticle {
  return { id: 4, slug: 'choisir-un-split', titre: 'Choisir un split', publie: false, datePublication: null, nomAuteur: 'La rédaction', categorieNom: null, etat: 'BROUILLON', dateModification: '2026-11-30T10:00:00Z', ...surcharge };
}

function detailArticle(surcharge: Partial<DetailArticle> = {}): DetailArticle {
  return {
    ...ligneArticle(), version: 5, extrait: 'Le guide', contenu: '<p>Bonjour</p>', imageCouverture: null, imageCouvertureIdPublic: null,
    categorieId: null, produits: [{ id: 11, slug: 'kgn', nom: 'KGN Inverter' }], metaTitre: null, metaDescription: null, ...surcharge,
  };
}

async function monterArticles(repondreAuPut?: () => { corps: unknown; statut?: number }) {
  TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
  const fixture = TestBed.createComponent(ArticlesAdmin);
  const http = TestBed.inject(HttpTestingController);
  const vus: TestRequest[] = [];
  const repondeur: Repondeur = (r) => {
    const { method, url } = r.request;
    if (url.startsWith('/api/parametres')) return { corps: { nomSite: 'Boutique' } };
    if (method === 'GET' && url === '/api/admin/articles') return { corps: [ligneArticle()] };
    if (method === 'GET' && url === '/api/admin/articles/4') return { corps: detailArticle() };
    if (method === 'GET' && url === '/api/admin/categories') return { corps: [] };
    if (method === 'PUT' && url === '/api/admin/articles/4') return repondreAuPut ? repondreAuPut() : { corps: detailArticle({ version: 6 }) };
    return undefined;
  };
  fixture.detectChanges();
  await repos(fixture, http, repondeur, vus);
  return { fixture, http, vus, repondeur, el: fixture.nativeElement as HTMLElement };
}

describe('ArticlesAdmin', () => {
  it('ouvre un article avec ses produits liés et envoie la version lue à l\'enregistrement', async () => {
    const { fixture, http, vus, repondeur, el } = await monterArticles();
    expect(el.querySelector('.ligne__meta')?.textContent).toContain('/blog/choisir-un-split');
    el.querySelector<HTMLButtonElement>('.ligne')!.click();
    await repos(fixture, http, repondeur, vus);
    expect(el.querySelector('.puce')?.textContent).toContain('KGN Inverter');

    bouton(el, 'Enregistrer').click();
    await repos(fixture, http, repondeur, vus);
    const put = vus.find((r) => r.request.method === 'PUT')!;
    expect(put.request.body).toMatchObject({ slug: 'choisir-un-split', version: 5, produitIds: [11], publie: false, contenu: '<p>Bonjour</p>' });
  });

  it('retirer un produit lié le retire de la requête', async () => {
    const { fixture, http, vus, repondeur, el } = await monterArticles();
    el.querySelector<HTMLButtonElement>('.ligne')!.click();
    await repos(fixture, http, repondeur, vus);
    el.querySelector<HTMLButtonElement>('.puce button')!.click();
    fixture.detectChanges();
    bouton(el, 'Enregistrer').click();
    await repos(fixture, http, repondeur, vus);
    expect(vus.find((r) => r.request.method === 'PUT')!.request.body).toMatchObject({ produitIds: [] });
  });

  it('affiche l\'erreur de modification concurrente et recharge la liste', async () => {
    const { fixture, http, vus, repondeur, el } = await monterArticles(() => ({
      corps: { code: 'MODIFICATION_CONCURRENTE', detail: 'Cet article a été modifié entre-temps par quelqu\'un d\'autre' }, statut: 409,
    }));
    el.querySelector<HTMLButtonElement>('.ligne')!.click();
    await repos(fixture, http, repondeur, vus);
    bouton(el, 'Enregistrer').click();
    await repos(fixture, http, repondeur, vus);
    expect(el.querySelector('.adm-erreur')?.textContent).toContain('modifié entre-temps');
    expect(vus.filter((r) => r.request.url === '/api/admin/articles').length).toBeGreaterThanOrEqual(2);
  });
});

// ------------------------------------------------------------------------------------------------ éditeur et aperçu Google

describe('EditeurHtml', () => {
  it('insère les balises autour de la sélection et demande l\'aperçu nettoyé au serveur', async () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const fixture = TestBed.createComponent(EditeurHtml);
    fixture.componentRef.setInput('valeur', 'Bonjour le monde');
    const http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    const zone = el.querySelector('textarea')!;
    zone.focus();
    zone.setSelectionRange(8, 16);
    bouton(el, 'Gras').click();
    fixture.detectChanges();
    expect(fixture.componentInstance.valeur()).toBe('Bonjour <strong>le monde</strong>');

    bouton(el, 'Voir l’aperçu').click();
    const requete = http.expectOne('/api/admin/contenu/apercu');
    expect(requete.request.body).toEqual({ html: 'Bonjour <strong>le monde</strong>' });
    requete.flush({ html: '<p>Bonjour <strong>le monde</strong></p>', caracteres: 16 });
    await fixture.whenStable();
    fixture.detectChanges();
    expect(el.querySelector('.rendu')?.innerHTML).toContain('<strong>le monde</strong>');
    expect(el.querySelector('.info')?.textContent).toContain('16 caractères');
  });
});

describe('ApercuGoogle', () => {
  function monter(entrees: Record<string, unknown>) {
    TestBed.resetTestingModule();
    const fixture = TestBed.createComponent(ApercuGoogle);
    for (const [nom, valeur] of Object.entries(entrees)) fixture.componentRef.setInput(nom, valeur);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  it('tronque le titre à 60 caractères et signale le dépassement', () => {
    const el = monter({ titre: 'x'.repeat(75), adresse: 'boutique › blog › guide' });
    expect(el.querySelector('.apercu__titre')?.textContent?.length).toBe(60);
    expect(el.querySelector('.apercu__titre')?.textContent?.endsWith('…')).toBe(true);
    expect(el.querySelector('.depasse')?.textContent).toContain('75 / 60');
  });

  it('la description retombe sur l\'extrait, puis sur un message', () => {
    expect(monter({ titre: 'T', extrait: 'Un extrait court' }).querySelector('.apercu__description')?.textContent).toBe('Un extrait court');
    expect(monter({ titre: 'T' }).querySelector('.apercu__description')?.textContent).toContain('Aucune description');
  });
});

describe('slugDepuis', () => {
  it('retire les accents et la ponctuation', () => {
    expect(slugDepuis('Choisir son Split mural : guide 2026 !')).toBe('choisir-son-split-mural-guide-2026');
    expect(slugDepuis('  À propos  ')).toBe('a-propos');
  });
});
