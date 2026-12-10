import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ApplicationRef } from '@angular/core';
import { TestBed } from '@angular/core/testing';

import { CatalogueService } from './catalogue.service';

describe('CatalogueService', () => {
  it('trie les marques par nombre de produits décroissant, puis par nom sans tenir compte de la casse', async () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(CatalogueService);
    const http = TestBed.inject(HttpTestingController);
    service.marques();
    TestBed.tick();
    http.expectOne('/api/categories').flush([]);
    http.expectOne('/api/packs').flush([]);
    http.expectOne('/api/marques').flush([
      { slug: 'lg', nom: 'LG', nombreProduits: 2 },
      { slug: 'vide', nom: 'Sans produit', nombreProduits: 0 },
      { slug: 'haier', nom: 'haier', nombreProduits: 2 },
      { slug: 'gree', nom: 'Gree', nombreProduits: 2 },
      { slug: 'sharp', nom: 'Sharp', nombreProduits: 5 },
    ]);
    await TestBed.inject(ApplicationRef).whenStable();
    expect(service.marques().map((m) => m.slug)).toEqual(['sharp', 'gree', 'haier', 'lg']);
  });
});
