import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { registerLocaleData } from '@angular/common';
import localeFr from '@angular/common/locales/fr';
import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Title } from '@angular/platform-browser';
import { provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';

import { pomperJusquAuRepos } from '../../test-utils/pomper-jusqu-au-repos';
import { ArticlePublic, PageContenu } from './modeles-contenu-public';
import { article } from '../../noyau/seo/donnees-structurees';
import { PageArticle } from './page-article';
import { PageContenuPublique } from './page-contenu';

registerLocaleData(localeFr);

@Component({ template: '' })
class PageVide {}

const PAGE: PageContenu = {
  slug: 'livraison', titre: 'Livraison', contenu: '<h2>Zones</h2><p>Dakar sous 24 h.</p>', metaTitre: null,
  metaDescription: 'Livraison à Dakar en 24 h.', dateModification: '2026-11-30T10:00:00Z',
};

const ARTICLE: ArticlePublic = {
  slug: 'choisir-un-split', titre: 'Choisir un split', extrait: 'Le guide complet', contenu: '<p>Bonjour</p>', imageCouverture: null, nomAuteur: 'La rédaction',
  categorie: { slug: 'splits-muraux', nom: 'Splits muraux' }, produits: [{ slug: 'kgn-inverter', nom: 'KGN Inverter' }],
  datePublication: '2026-11-20T08:00:00Z', dateModification: '2026-11-25T08:00:00Z', metaTitre: null, metaDescription: null, canonique: null,
};

async function ouvrir(chemin: string, reponses: (url: string) => { corps: unknown; statut?: number } | undefined) {
  TestBed.configureTestingModule({
    providers: [
      provideHttpClient(), provideHttpClientTesting(),
      provideRouter([
        { path: 'blog/:slug', component: PageArticle },
        { path: ':slug', component: PageContenuPublique },
        { path: '**', component: PageVide },
      ]),
    ],
  });
  const http = TestBed.inject(HttpTestingController);
  const harness = await RouterTestingHarness.create();
  const demandes: string[] = [];
  const navigation = harness.navigateByUrl(chemin);
  await pomperJusquAuRepos({
    fixture: harness.fixture,
    repondre: () => {
      const appels = http.match(() => true);
      for (const appel of appels) {
        demandes.push(appel.request.url);
        const r = appel.request.url.startsWith('/api/parametres') ? { corps: { nomSite: 'Boutique' } } : reponses(appel.request.url);
        if (!r) throw new Error(`Appel inattendu : ${appel.request.url}`);
        appel.flush(r.corps as object, { status: r.statut ?? 200, statusText: 'x' });
      }
      return appels.length;
    },
  });
  await navigation;
  return { harness, el: harness.fixture.nativeElement as HTMLElement, demandes };
}

describe('PageContenuPublique', () => {
  it('affiche le HTML de la page et pose titre et description', async () => {
    const { el } = await ouvrir('/livraison', (url) => (url === '/api/pages/livraison' ? { corps: PAGE } : undefined));
    expect(el.querySelector('h1')?.textContent).toBe('Livraison');
    expect(el.querySelector('.texte-riche h2')?.textContent).toBe('Zones');
    expect(TestBed.inject(Title).getTitle()).toBe('Livraison | Boutique');
    expect(document.head.querySelector('meta[name=description]')?.getAttribute('content')).toBe('Livraison à Dakar en 24 h.');
  });

  it('une page inconnue demande la redirection puis affiche la page introuvable', async () => {
    const { el, demandes } = await ouvrir('/inconnue', (url) =>
      url === '/api/pages/inconnue' ? { corps: { detail: 'introuvable' }, statut: 404 }
        : url.startsWith('/api/redirections') ? { corps: { detail: 'introuvable' }, statut: 404 } : undefined);
    expect(demandes.some((u) => u.startsWith('/api/redirections?chemin=%2Finconnue'))).toBe(true);
    expect(el.querySelector('h1')?.textContent).not.toBe('Livraison');
    expect(el.textContent?.toLowerCase()).toContain('erreur 404');
  });
});

describe('données structurées Article', () => {
  it('décrit la fiche d’article avec son auteur, ses dates et son adresse', () => {
    const ld = article(
      { titre: 'Choisir un split', extrait: 'Le guide', slug: 'choisir-un-split', image: null, auteur: 'La rédaction', datePublication: '2026-11-20T08:00:00Z', dateModification: null },
      'https://boutique.test',
    );
    expect(ld).toMatchObject({
      '@type': 'Article', headline: 'Choisir un split', mainEntityOfPage: 'https://boutique.test/blog/choisir-un-split',
      datePublished: '2026-11-20T08:00:00Z', dateModified: '2026-11-20T08:00:00Z', author: { name: 'La rédaction' },
    });
    expect(ld).not.toHaveProperty('image');
  });
});

describe('PageArticle', () => {
  it('affiche l\'article, le maillage interne et les données structurées Article', async () => {
    const { el } = await ouvrir('/blog/choisir-un-split', (url) => (url === '/api/articles/choisir-un-split' ? { corps: ARTICLE } : undefined));
    expect(el.querySelector('h1')?.textContent).toBe('Choisir un split');
    expect(el.querySelector('.extrait')?.textContent).toBe('Le guide complet');
    expect(el.querySelector('.liens')?.textContent).toContain('Tous nos Splits muraux');
    expect(el.querySelector('.liens a[href="/produit/kgn-inverter"]')?.textContent).toContain('KGN Inverter');
    expect(document.head.querySelector('meta[property="og:type"]')?.getAttribute('content')).toBe('article');
  });

  it('la canonique est l’adresse de l’article, sauf pour le guide du calculateur qui pointe vers la page à indexer', async () => {
    const canonique = () => document.head.querySelector('link[rel="canonical"]')?.getAttribute('href') ?? '';
    await ouvrir('/blog/choisir-un-split', (url) => (url === '/api/articles/choisir-un-split' ? { corps: ARTICLE } : undefined));
    expect(canonique()).toMatch(/\/blog\/choisir-un-split$/);
    TestBed.resetTestingModule();
    await ouvrir('/blog/choisir-un-split', (url) =>
      url === '/api/articles/choisir-un-split' ? { corps: { ...ARTICLE, canonique: '/quelle-puissance-climatiseur' } } : undefined);
    expect(canonique()).toMatch(/\/quelle-puissance-climatiseur$/);
  });

  it('un article introuvable demande la redirection du chemin /blog/…', async () => {
    const { demandes } = await ouvrir('/blog/ancien', (url) =>
      url === '/api/articles/ancien' ? { corps: { detail: 'introuvable' }, statut: 404 }
        : url.startsWith('/api/redirections') ? { corps: { detail: 'introuvable' }, statut: 404 } : undefined);
    expect(demandes.some((u) => u.startsWith('/api/redirections?chemin=%2Fblog%2Fancien'))).toBe(true);
  });
});
