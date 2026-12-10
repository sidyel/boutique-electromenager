import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { FicheProduitAdmin } from './fiche-produit-admin';
import { DefinitionCaracteristique, ProduitDetail, VarianteDetail } from './modeles-produit';

const PUISSANCE: DefinitionCaracteristique = {
  id: 11, cle: 'puissance_cv', libelle: 'Puissance', unite: 'CV', type: 'LISTE', groupe: 'Puissance',
  options: ['1', '1,5', '2'], herite: false, categorie: 'Split mural', suggestions: [],
};

const VARIANTE: VarianteDetail = {
  id: 5, sku: 'CLIM-15', libelle: '1,5 CV', attributs: {}, prix: 250000, prixBarre: null, stock: 2, seuilAlerte: 2,
  poidsGrammes: null, quantiteMax: null, gtin: null, mpn: null, actif: true, skuFige: false, raisonSkuFige: null,
  caracteristiques: [{ definitionId: 11, valeur: '1,5' }], classeLivraison: null,
};

const PRODUIT: ProduitDetail = {
  id: 7, version: 1, slug: 'split', nom: 'Split', actif: false, retire: false, dateRetrait: null, remplacantId: null,
  marqueId: 1, categorieId: 2, descriptionCourte: null, descriptionLongue: null, etat: 'NEUF', garantieMois: 12,
  gtin: null, mpn: null, misEnAvant: false, metaTitre: null, metaDescription: null, prixMinimum: 250000, stockTotal: 2,
  variantes: [VARIANTE], caracteristiques: [], nombreImages: 0, manques: [], dejaCommande: false,
  classeLivraison: 'VOLUMINEUX',
  prestationId: null, installationObligatoire: false,
};

async function stabiliser(fixture: ComponentFixture<FicheProduitAdmin>): Promise<void> {
  for (let i = 0; i < 10; i++) await Promise.resolve();
  fixture.detectChanges();
}

describe('fiche produit du back-office : caractéristiques par variante', () => {
  async function monter() {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])] });
    const fixture = TestBed.createComponent(FicheProduitAdmin);
    fixture.componentRef.setInput('id', '7');
    fixture.detectChanges();
    const http = TestBed.inject(HttpTestingController);
    http.expectOne('/api/admin/produits/referentiel').flush({ categories: [], marques: [] });
    await stabiliser(fixture);
    http.expectOne('/api/admin/produits/7').flush(PRODUIT);
    await stabiliser(fixture);
    http.expectOne((r) => r.url === '/api/admin/produits/definitions').flush([PUISSANCE]);
    await stabiliser(fixture);
    return { fixture, http, el: fixture.nativeElement as HTMLElement };
  }

  function enregistrer(el: HTMLElement): void {
    [...el.querySelectorAll('button')].find((b) => b.textContent?.includes('Enregistrer cette variante'))!.click();
  }

  it('annonce le nombre de valeurs propres et les envoie avec la variante', async () => {
    const { fixture, http, el } = await monter();
    expect(el.querySelector('.propres summary')?.textContent).toContain('(1)');

    enregistrer(el);
    await stabiliser(fixture);

    const requete = http.expectOne('/api/admin/produits/7/variantes/5');
    expect(requete.request.body.caracteristiques).toEqual([{ definitionId: 11, valeur: '1,5' }]);
  });
});
