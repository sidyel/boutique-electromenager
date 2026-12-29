import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { SessionService } from '../../noyau/auth/session.service';
import { LigneProduit, PageProduits, RapportGroupe } from './modeles-produit';
import { ProduitsAdmin } from './produits';

function ligne(id: number, nom: string): LigneProduit {
  return {
    id, version: 0, slug: nom.toLowerCase(), nom, marque: 'LG', categorie: 'Splits', actif: false, retire: false, prixMinimum: 200000,
    stockTotal: 1, nombreVariantes: 1, vignette: null,
  };
}

const PAGE: PageProduits = { elements: [ligne(1, 'Alpha'), ligne(2, 'Bravo'), ligne(3, 'Charlie')], total: 3, page: 0, taille: 25 };

async function stabiliser(fixture: ComponentFixture<ProduitsAdmin>): Promise<void> {
  for (let i = 0; i < 10; i++) await Promise.resolve();
  fixture.detectChanges();
}

describe('liste des produits : publication groupée', () => {
  async function monter(role = 'ADMIN') {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
        { provide: SessionService, useValue: { utilisateur: () => ({ role }) } }],
    });
    const fixture = TestBed.createComponent(ProduitsAdmin);
    fixture.detectChanges();
    const http = TestBed.inject(HttpTestingController);
    http.expectOne((r) => r.url === '/api/admin/produits').flush(PAGE);
    await stabiliser(fixture);
    return { fixture, http, el: fixture.nativeElement as HTMLElement };
  }

  const bouton = (el: HTMLElement, texte: string) =>
    [...el.querySelectorAll('button')].find((b) => b.textContent?.trim().startsWith(texte));

  it("montre l'aperçu (refus compris) puis publie seulement après confirmation", async () => {
    const { fixture, http, el } = await monter();
    const cases = el.querySelectorAll<HTMLInputElement>('.tableau input[type=checkbox]');
    cases[0].click();
    cases[2].click();
    fixture.detectChanges();
    expect(el.querySelector('.lot')!.textContent).toContain('2 produit(s) sélectionné(s)');

    bouton(el, 'Publier la sélection')!.click();
    await stabiliser(fixture);
    const apercu = http.expectOne('/api/admin/produits/publication-groupee/apercu');
    expect(apercu.request.body).toEqual({ action: 'PUBLIER', ids: [1, 3] });
    const rapport: RapportGroupe = {
      action: 'PUBLIER', applique: false, traites: [{ id: 1, nom: 'Alpha', slug: 'alpha' }], dejaFaits: [],
      refus: [{ id: 3, nom: 'Charlie', motifs: ['il manque une image principale'] }], introuvables: [],
    };
    apercu.flush(rapport);
    await stabiliser(fixture);
    const modale = el.querySelector('[aria-labelledby="titre-lot"]')!;
    expect(modale.textContent).toContain('Seront publiés : 1');
    expect(modale.textContent).toContain('il manque une image principale');

    bouton(el, 'Publier 1 produit(s)')!.click();
    await stabiliser(fixture);
    const application = http.expectOne('/api/admin/produits/publication-groupee');
    expect(application.request.body).toEqual({ action: 'PUBLIER', ids: [1, 3] });
    application.flush({ ...rapport, applique: true });
    await stabiliser(fixture);
    http.expectOne((r) => r.url === '/api/admin/produits').flush(PAGE);
    await stabiliser(fixture);
    expect(el.textContent).toContain('1 produit(s) publié(s), 1 refusé(s).');
    // Le refusé reste coché pour être corrigé puis republié
    expect(el.querySelector('.lot')!.textContent).toContain('1 produit(s) sélectionné(s)');
  });

  it('propose le filtre « Brouillons publiables »', async () => {
    const { el } = await monter();
    const options = [...el.querySelectorAll<HTMLOptionElement>('select[name=statut] option')].map((o) => o.value);
    expect(options).toContain('PUBLIABLE');
  });

  it("n'offre pas la sélection hors de l'administration", async () => {
    const { el } = await monter('GESTIONNAIRE_STOCK');
    expect(el.querySelectorAll('input[type=checkbox]').length).toBe(0);
  });
});
