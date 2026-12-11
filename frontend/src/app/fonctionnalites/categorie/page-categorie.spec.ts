import { Location } from '@angular/common';
import { HttpRequest, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideLocationMocks } from '@angular/common/testing';
import { Router, provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';

import { Categorie, Filtres, Page, ProduitResume } from '../../noyau/api/modeles';
import { pomperJusquAuRepos } from '../../test-utils/pomper-jusqu-au-repos';
import { PageCategorie, paragraphes } from './page-categorie';

@Component({ template: '' })
class PageVide {}

function produit(id: number): ProduitResume {
  return {
    id,
    slug: `produit-${id}`,
    nom: `Produit ${id}`,
    marque: { nom: 'Sharp', slug: 'sharp' },
    categorie: { nom: 'Splits muraux', slug: 'splits-muraux' },
    image: null,
    varianteId: 100 + id,
    skuParDefaut: `SKU-${id}`,
    prix: 300000 + id,
    prixBarre: null,
    reduction: null,
    etat: 'NEUF',
    disponibilite: 'EN_STOCK',
    noteMoyenne: null,
    nombreAvis: 0,
    nombreVariantes: 1,
    caracteristiquesCles: null,
  };
}

const CATEGORIE: Categorie = {
  nom: 'Splits muraux',
  slug: 'splits-muraux',
  description: 'Splits pour le bureau.',
  imageUrl: null,
  banniereUrl: null,
  texteSeo: 'Premier paragraphe.\n\nSecond paragraphe.',
  metaTitre: null,
  metaDescription: null,
  nombreProduits: 30,
  filAriane: [{ nom: 'Climatiseurs', slug: 'climatiseurs' }],
  enfants: [],
};

function filtres(selection: string[]): Filtres {
  return {
    totalProduits: 30,
    prix: { min: 245000, max: 889000 },
    sousCategories: [],
    marques: ['sharp', 'haier'].map((m) => ({
      valeur: m,
      libelle: m.toUpperCase(),
      nombre: 15,
      selectionne: selection.includes(m),
    })),
    etats: [{ valeur: 'NEUF', libelle: 'Neuf', nombre: 30, selectionne: false }],
    disponible: { enStock: 30, selectionne: false },
    caracteristiques: [],
  };
}

/** Réponse imposée par un test pour une URL (undefined : la réponse habituelle du faux backend). */
type Surcharge = (url: URL) => object | undefined;

const LISTE_VIDE: Page<ProduitResume> = { elements: [], page: 1, taille: 24, totalElements: 0, totalPages: 0 };

/** Réponses du faux backend ; chaque URL de produits demandée est notée. */
class FauxBackend {
  readonly produitsDemandes: string[] = [];

  constructor(
    private readonly http: HttpTestingController,
    private readonly surcharge?: Surcharge,
  ) {}

  /** Répond à tous les appels en attente ; renvoie leur nombre. */
  repondre(): number {
    const enAttente = this.http.match(() => true);
    for (const requete of enAttente) {
      requete.flush(requete.request.url.startsWith('/api/packs') ? [] : this.reponse(requete.request));
    }
    return enAttente.length;
  }

  private reponse(requete: HttpRequest<unknown>): object {
    const url = new URL(requete.urlWithParams, 'http://test');
    const imposee = this.surcharge?.(url);
    if (imposee !== undefined) {
      if (url.pathname === '/api/produits') this.produitsDemandes.push(url.search);
      return imposee;
    }
    if (url.pathname === '/api/categories/splits-muraux') return CATEGORIE;
    if (url.pathname === '/api/categories/splits-muraux/filtres') return filtres(url.searchParams.getAll('marque'));
    if (url.pathname === '/api/produits') {
      this.produitsDemandes.push(url.search);
      const page = Number(url.searchParams.get('page') ?? '1');
      const reponse: Page<ProduitResume> = {
        elements: Array.from({ length: 24 }, (_, i) => produit((page - 1) * 24 + i + 1)).slice(0, page === 2 ? 6 : 24),
        page,
        taille: 24,
        totalElements: 30,
        totalPages: 2,
      };
      return reponse;
    }
    return {};
  }
}

async function preparer(surcharge?: Surcharge) {
  TestBed.configureTestingModule({
    providers: [
      provideRouter([
        { path: '', component: PageVide },
        { path: 'categorie/:slug', component: PageCategorie },
        { path: 'produit/:slug', component: PageVide },
      ]),
      provideLocationMocks(),
      provideHttpClient(),
      provideHttpClientTesting(),
    ],
  });
  const harness = await RouterTestingHarness.create('/');
  // Hors d'une application amorcée, le routeur n'écoute pas l'historique (retour arrière) : on l'y branche
  TestBed.inject(Router).initialNavigation();
  await harness.fixture.whenStable();
  const backend = new FauxBackend(TestBed.inject(HttpTestingController), surcharge);
  const location = TestBed.inject(Location);
  /**
   * Répond aux appels au fil du rendu jusqu'au repos (plus d'appel en attente, application stable) : pas de nombre de
   * tours fixé, le résultat ne dépend pas de la vitesse de la machine.
   */
  const stabiliser = () => pomperJusquAuRepos({ fixture: harness.fixture, repondre: () => backend.repondre() });
  /** Navigation sans attendre la stabilité (elle dépend des réponses du faux backend). */
  const naviguer = async (url: string) => {
    void harness.navigateByUrl(url);
    await stabiliser();
  };
  return { harness, backend, location, stabiliser, naviguer, element: () => harness.routeNativeElement as HTMLElement };
}

describe('PageCategorie', () => {
  it('affiche le rayon, ses produits, la pagination et le texte éditorial', async () => {
    const { element, naviguer } = await preparer();
    await naviguer('/categorie/splits-muraux');

    expect(element().querySelector('h1')?.textContent).toContain('Splits muraux');
    expect(element().querySelectorAll('bi-carte-produit').length).toBe(24);
    expect(element().querySelector('.barre__compte')?.textContent).toContain('30');
    expect(element().querySelector('bi-fil-ariane')?.textContent).toContain('Climatiseurs');
    expect(element().querySelectorAll('.editorial p').length).toBe(2);
    expect(element().querySelector('a[rel="next"]')?.getAttribute('href')).toBe('/categorie/splits-muraux?page=2');
  });

  it('retour arrière : un filtre remplace l’entrée d’historique, une page en crée une, la liste revient sans appel', async () => {
    const { harness, backend, location, element, stabiliser, naviguer } = await preparer();
    await naviguer('/categorie/splits-muraux');

    // Filtre « Sharp » coché dans la colonne : l'URL change, l'entrée d'historique est remplacée
    const caseSharp = [...element().querySelectorAll<HTMLInputElement>('.liste__colonne input[type=checkbox]')].find(
      (c) => c.closest('label')?.textContent?.includes('SHARP'),
    )!;
    caseSharp.click();
    await stabiliser();
    expect(location.path()).toBe('/categorie/splits-muraux?marque=sharp');

    // Changement de tri : remplacé lui aussi
    const tri = element().querySelector<HTMLSelectElement>('.barre__tri select')!;
    tri.value = 'prix-croissant';
    tri.dispatchEvent(new Event('change'));
    await stabiliser();
    expect(location.path()).toBe('/categorie/splits-muraux?marque=sharp&tri=prix-croissant');

    // Page 2 : nouvelle entrée, filtres et tri conservés
    element().querySelector<HTMLAnchorElement>('a[rel="next"]')!.click();
    await stabiliser();
    expect(location.path()).toBe('/categorie/splits-muraux?marque=sharp&tri=prix-croissant&page=2');
    expect(element().querySelectorAll('bi-carte-produit').length).toBe(6);

    // Ouverture d'une fiche produit, puis retour
    element().querySelector<HTMLAnchorElement>('.carte__lien')!.click();
    await stabiliser();
    expect(location.path()).toBe('/produit/produit-25?variante=125');
    const demandesAvantRetour = backend.produitsDemandes.length;

    location.back();
    await stabiliser();
    // Même page, mêmes filtres, liste reprise de la mémoire : aucun nouvel appel de produits
    // (la position de défilement est vérifiée dans un vrai navigateur, voir le rapport de la partie 3b)
    expect(location.path()).toBe('/categorie/splits-muraux?marque=sharp&tri=prix-croissant&page=2');
    expect(element().querySelectorAll('bi-carte-produit').length).toBe(6);
    expect(backend.produitsDemandes.length).toBe(demandesAvantRetour);

    // Retour : page 1 avec ses filtres, puis directement l'accueil (aucune entrée par case cochée)
    location.back();
    await stabiliser();
    expect(location.path()).toBe('/categorie/splits-muraux?marque=sharp&tri=prix-croissant');
    location.back();
    await stabiliser();
    expect(location.path()).toBe('/');
  });

  it('propose de retirer le dernier filtre et WhatsApp quand la liste filtrée est vide', async () => {
    const { element, naviguer } = await preparer((url) => {
      if (url.pathname === '/api/produits') return LISTE_VIDE;
      if (url.pathname.startsWith('/api/parametres')) {
        return { nomSite: 'Boutique', whatsapp: '+221770000000', elementsConfiance: [], liensReseauxSociaux: {} };
      }
      return undefined;
    });
    await naviguer('/categorie/splits-muraux?marque=sharp&prixMin=1&prixMax=2');

    expect(element().querySelector('.vide__titre')?.textContent).toContain('Aucun produit ne correspond');
    expect(element().querySelector('.vide__actions button')?.textContent).toContain('Retirer');
    const lien = element().querySelector<HTMLAnchorElement>('.demande__bouton');
    expect(lien).not.toBeNull();
    expect(decodeURIComponent(lien!.href)).toContain('catégorie « Splits muraux » (SHARP, 1 – 2');
  });
});

describe('texte éditorial', () => {
  it('découpe le texte brut en paragraphes', () => {
    expect(paragraphes('Un.\n\n  Deux.\n \nTrois.')).toEqual(['Un.', 'Deux.', 'Trois.']);
    expect(paragraphes(null)).toEqual([]);
  });
});
