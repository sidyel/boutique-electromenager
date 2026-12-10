import { HttpRequest, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';

import { ProduitResume, ResultatRecherche } from '../../noyau/api/modeles';
import { SuiviService } from '../../noyau/suivi/suivi.service';
import { pomperJusquAuRepos } from '../../test-utils/pomper-jusqu-au-repos';
import { PageMarque } from '../marque/page-marque';
import { PageRecherche } from './page-recherche';

function produit(id: number): ProduitResume {
  return {
    id,
    slug: `produit-${id}`,
    nom: `Produit ${id}`,
    marque: { nom: 'Whirlpool', slug: 'whirlpool' },
    categorie: { nom: 'Splits muraux', slug: 'splits-muraux' },
    image: null,
    varianteId: 100 + id,
    skuParDefaut: `SKU-${id}`,
    prix: 350000,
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

function resultat(champs: Partial<ResultatRecherche>): ResultatRecherche {
  return {
    requete: 'whirlpool thinkpd',
    approximatif: false,
    elements: [produit(1), produit(2)],
    page: 1,
    taille: 24,
    totalElements: 2,
    totalPages: 1,
    categories: [{ valeur: 'splits-muraux', libelle: 'Splits muraux', nombre: 2, selectionne: false }],
    marques: [{ valeur: 'whirlpool', libelle: 'Whirlpool', nombre: 2, selectionne: false }],
    suggestions: null,
    ...champs,
  };
}

async function preparer(reponse: (requete: HttpRequest<unknown>) => object) {
  TestBed.configureTestingModule({
    providers: [
      provideRouter([
        { path: 'recherche', component: PageRecherche },
        { path: 'marque/:slug', component: PageMarque },
      ]),
      provideHttpClient(),
      provideHttpClientTesting(),
    ],
  });
  const harness = await RouterTestingHarness.create();
  const http = TestBed.inject(HttpTestingController);
  const urls: string[] = [];
  const naviguer = async (url: string) => {
    void harness.navigateByUrl(url);
    // Réponses au fil du rendu jusqu'au repos : pas de nombre de tours fixé
    await pomperJusquAuRepos({
      fixture: harness.fixture,
      repondre: () => {
        const enAttente = http.match(() => true);
        for (const requete of enAttente) {
          urls.push(requete.request.urlWithParams);
          requete.flush(requete.request.url.startsWith('/api/packs') ? [] : reponse(requete.request));
        }
        return enAttente.length;
      },
    });
  };
  return { naviguer, urls, element: () => harness.routeNativeElement as HTMLElement };
}

describe('PageRecherche', () => {
  it('signale une orthographe approchée, propose catégories et marques, et suit la recherche une fois', async () => {
    const rechercher = vi.spyOn(SuiviService.prototype, 'rechercher');
    const { naviguer, urls, element } = await preparer((r) =>
      r.url.startsWith('/api/recherche') ? resultat({ approximatif: true }) : {},
    );
    await naviguer('/recherche?q=whirlpool%20%20thinkpd');

    expect(element().querySelector('h1')?.textContent?.replace(/ /g, ' ')).toContain('Résultats pour « whirlpool thinkpd »');
    expect(element().querySelector('.approche')?.textContent).toContain('orthographe approchée');
    expect(element().querySelectorAll('bi-carte-produit').length).toBe(2);
    const legendes = [...element().querySelectorAll('.liste__colonne legend')].map((l) => l.textContent?.trim());
    expect(legendes).toEqual(['Catégorie', 'Marque']);
    expect(urls.filter((u) => u.startsWith('/api/recherche'))).toEqual(['/api/recherche?q=whirlpool%20thinkpd']);
    expect(rechercher).toHaveBeenCalledTimes(1);
    expect(rechercher).toHaveBeenCalledWith('whirlpool thinkpd');
  });

  it('rien trouvé : rayons et produits suggérés, demande WhatsApp avec la recherche', async () => {
    const { naviguer, element } = await preparer((r) => {
      if (r.url.startsWith('/api/parametres')) return { nomSite: 'Boutique', whatsapp: '+221770000000' };
      if (r.url.startsWith('/api/recherche')) {
        return resultat({
          elements: [],
          totalElements: 0,
          totalPages: 0,
          categories: [],
          marques: [],
          suggestions: { categories: [{ nom: 'Climatiseurs', slug: 'climatiseurs' }], produits: [produit(9)] },
        });
      }
      return {};
    });
    await naviguer('/recherche?q=imprimante%203d');

    expect(element().querySelector('h1')?.textContent?.replace(/ /g, ' ')).toContain('Aucun résultat pour « imprimante 3d »');
    expect(element().querySelector('.rayon')?.getAttribute('href')).toBe('/categorie/climatiseurs');
    expect(element().querySelectorAll('bi-rangee-produits bi-carte-produit').length).toBe(1);
    const lien = element().querySelector<HTMLAnchorElement>('.demande__bouton')!;
    expect(decodeURIComponent(lien.href)).toContain('je cherche « imprimante 3d »');
  });

  it('ne lance aucune recherche pour moins de 2 caractères', async () => {
    const { naviguer, urls, element } = await preparer(() => ({}));
    await naviguer('/recherche?q=a');

    expect(urls.some((u) => u.startsWith('/api/recherche'))).toBe(false);
    expect(element().textContent).toContain('Saisissez entre 2 et 100 caractères');
  });
});

describe('PageMarque', () => {
  it('liste les produits de la marque (paramètre marque ignoré) avec les catégories en filtre', async () => {
    const { naviguer, urls, element } = await preparer((r) => {
      const chemin = r.url.split('?')[0];
      if (chemin === '/api/marques/whirlpool') {
        return { nom: 'Whirlpool', slug: 'whirlpool', logoUrl: null, description: 'Splits et tours.', nombreProduits: 2 };
      }
      if (chemin === '/api/marques/whirlpool/filtres') {
        return {
          totalProduits: 2,
          prix: null,
          sousCategories: [{ valeur: 'splits-muraux', libelle: 'Splits muraux', nombre: 2, selectionne: true }],
          marques: [],
          etats: [],
          disponible: { enStock: 2, selectionne: false },
          caracteristiques: [],
        };
      }
      if (chemin === '/api/produits') return resultat({});
      return {};
    });
    await naviguer('/marque/whirlpool?marque=sharp&categorie=splits-muraux');

    expect(element().querySelector('h1')?.textContent).toContain('Whirlpool');
    expect(urls).toContain('/api/produits?marque=whirlpool&categorie=splits-muraux');
    expect(urls).toContain('/api/marques/whirlpool/filtres?categorie=splits-muraux');
    const categorie = element().querySelector<HTMLInputElement>('.liste__colonne input[type=checkbox]')!;
    expect(categorie.checked).toBe(true);
    expect(element().querySelector('.puce')?.textContent).toContain('Splits muraux');
  });
});
