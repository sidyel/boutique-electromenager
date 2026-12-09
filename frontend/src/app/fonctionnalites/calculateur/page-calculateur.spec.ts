import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { describe, expect, it } from 'vitest';

import { PageCalculateur } from './page-calculateur';
import { REGLAGES } from './reglages.donnees-test';

describe('PageCalculateur', () => {
  it('affiche le guide, puis le résultat dès la saisie avec le lien vers les climatiseurs filtrés', async () => {
    TestBed.configureTestingModule({
      imports: [PageCalculateur],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    const fixture = TestBed.createComponent(PageCalculateur);
    const http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    http.expectOne('/api/parametres').flush({ elementsConfiance: [] });
    http.expectOne('/api/calculateur-climatisation').flush(REGLAGES);
    TestBed.tick();
    http
      .expectOne('/api/articles/choisir-la-puissance-de-son-climatiseur')
      .flush({ slug: REGLAGES.articleGuide, titre: 'Bien choisir', contenu: '<p>Le guide.</p>', produits: [] });
    await fixture.whenStable();
    fixture.detectChanges();

    const page = fixture.nativeElement as HTMLElement;
    expect(page.querySelector('.guide')?.textContent).toContain('Le guide.');
    expect(page.querySelector('.puissance')).toBeNull();

    const surface = page.querySelector<HTMLInputElement>('input[name="surface"]')!;
    surface.value = '20';
    surface.dispatchEvent(new Event('input'));
    await fixture.whenStable();
    fixture.detectChanges();

    expect(page.querySelector('.puissance')?.textContent).toContain('1,5 CV');
    expect(page.querySelector('a.bouton')?.getAttribute('href')).toBe('/categorie/climatiseurs?f.puissance_cv=1,5');
  });
});
