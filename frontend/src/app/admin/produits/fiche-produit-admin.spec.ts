import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { SessionService } from '../../noyau/auth/session.service';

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

describe('fiche produit du back-office : suppression d\'une seule variante', () => {
  const DEUX: ProduitDetail = {
    ...PRODUIT,
    actif: true,
    variantes: [VARIANTE, { ...VARIANTE, id: 6, sku: 'CLIM-20', libelle: '2 CV', caracteristiques: [] }],
  };

  async function monter(role: string | null = 'ADMIN') {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
        { provide: SessionService, useValue: { utilisateur: () => (role ? { role } : null) } },
      ],
    });
    const fixture = TestBed.createComponent(FicheProduitAdmin);
    fixture.componentRef.setInput('id', '7');
    fixture.detectChanges();
    const http = TestBed.inject(HttpTestingController);
    http.expectOne('/api/admin/produits/referentiel').flush({ categories: [], marques: [] });
    await stabiliser(fixture);
    http.match('/api/admin/prestations').forEach((r) => r.flush([]));
    http.expectOne('/api/admin/produits/7').flush(DEUX);
    await stabiliser(fixture);
    http.expectOne((r) => r.url === '/api/admin/produits/definitions').flush([PUISSANCE]);
    await stabiliser(fixture);
    return { fixture, http, el: fixture.nativeElement as HTMLElement };
  }

  const boutons = (el: HTMLElement, texte: string) =>
    [...el.querySelectorAll('button')].filter((b) => b.textContent?.trim().startsWith(texte));

  async function demanderPuisConfirmer(fixture: ComponentFixture<FicheProduitAdmin>, el: HTMLElement) {
    boutons(el, 'Supprimer cette variante')[0].click();
    fixture.detectChanges();
    const modale = el.querySelector('[aria-labelledby="titre-suppression-variante"]')!;
    expect(modale.textContent).toContain('CLIM-15');
    boutons(el, 'Supprimer CLIM-15')[0].click();
    await stabiliser(fixture);
  }

  it('sépare « Supprimer cette variante » (une par variante) de « Supprimer tout le produit »', async () => {
    const { el } = await monter();
    expect(boutons(el, 'Supprimer cette variante').length).toBe(2);
    expect(boutons(el, 'Supprimer tout le produit').length).toBe(1);
    expect(boutons(el, 'Supprimer').map((b) => b.textContent?.trim())).not.toContain('Supprimer');
  });

  it('n\'affiche pas le bouton hors de l\'administration', async () => {
    const { el } = await monter('SERVICE_CLIENT');
    expect(boutons(el, 'Supprimer cette variante').length).toBe(0);
  });

  it('supprime la variante après confirmation du SKU, puis recharge la fiche', async () => {
    const { fixture, http, el } = await monter();
    await demanderPuisConfirmer(fixture, el);

    const requete = http.expectOne('/api/admin/variantes/5');
    expect(requete.request.method).toBe('DELETE');
    requete.flush(null, { status: 204, statusText: 'No Content' });
    await stabiliser(fixture);
    http.expectOne('/api/admin/produits/7').flush({ ...DEUX, variantes: [DEUX.variantes[1]] });
    await stabiliser(fixture);
    http.expectOne((r) => r.url === '/api/admin/produits/definitions').flush([PUISSANCE]);
    await stabiliser(fixture);

    expect(el.textContent).toContain('Variante « CLIM-15 » supprimée.');
    expect(boutons(el, 'Supprimer cette variante').length).toBe(1);
  });

  it('en cas de refus, affiche les motifs et propose de désactiver la variante', async () => {
    const { fixture, http, el } = await monter();
    await demanderPuisConfirmer(fixture, el);

    http.expectOne('/api/admin/variantes/5').flush(
      { code: 'VARIANTE_NON_SUPPRIMABLE', detail: 'Impossible de supprimer la variante « CLIM-15 » : déjà commandée (2 commandes).', desactivable: true },
      { status: 409, statusText: 'Conflict' });
    await stabiliser(fixture);
    expect(el.querySelector('[role="alert"]')?.textContent).toContain('déjà commandée (2 commandes)');

    boutons(el, 'Désactiver cette variante')[0].click();
    await stabiliser(fixture);
    const patch = http.expectOne('/api/admin/variantes/5');
    expect(patch.request.method).toBe('PATCH');
    expect(patch.request.body).toEqual({ actif: false });
  });

  it('ne propose pas de désactiver la dernière variante en vente d\'un produit publié', async () => {
    const { fixture, http, el } = await monter();
    await demanderPuisConfirmer(fixture, el);

    http.expectOne('/api/admin/variantes/5').flush(
      { code: 'VARIANTE_NON_SUPPRIMABLE', detail: 'C\'est la dernière variante en vente d\'un produit publié : masquez d\'abord le produit.', desactivable: false },
      { status: 409, statusText: 'Conflict' });
    await stabiliser(fixture);
    expect(el.querySelector('[role="alert"]')?.textContent).toContain('masquez d\'abord le produit');
    expect(boutons(el, 'Désactiver cette variante').length).toBe(0);
  });
});

describe('fiche produit du back-office : vente sur commande', () => {
  async function monter(role: string) {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
        { provide: SessionService, useValue: { utilisateur: () => ({ role }) } },
      ],
    });
    const fixture = TestBed.createComponent(FicheProduitAdmin);
    fixture.componentRef.setInput('id', '7');
    fixture.detectChanges();
    const http = TestBed.inject(HttpTestingController);
    http.expectOne('/api/admin/produits/referentiel').flush({ categories: [], marques: [] });
    await stabiliser(fixture);
    http.match('/api/admin/prestations').forEach((r) => r.flush([]));
    http.expectOne('/api/admin/produits/7').flush(PRODUIT);
    await stabiliser(fixture);
    http.expectOne((r) => r.url === '/api/admin/produits/definitions').flush([PUISSANCE]);
    await stabiliser(fixture);
    return { fixture, http, el: fixture.nativeElement as HTMLElement };
  }

  const caseSurCommande = (el: HTMLElement) => [...el.querySelectorAll('label.case')]
    .find((l) => l.textContent?.includes('Vendre sur commande'))!.querySelector<HTMLInputElement>('input')!;
  const champDelai = (el: HTMLElement) => [...el.querySelectorAll('label')]
    .find((l) => l.textContent?.includes("Délai après l'acompte"))?.querySelector<HTMLInputElement>('input') ?? null;

  it("coche la vente sur commande avec son délai et l'envoie (administration)", async () => {
    const { fixture, http, el } = await monter('ADMIN');
    await stabiliser(fixture);
    const caseSc = caseSurCommande(el);
    expect(caseSc.checked).toBe(false);
    expect(champDelai(el)).toBeNull();
    caseSc.click();
    await stabiliser(fixture);
    const delai = champDelai(el)!;
    delai.value = '21';
    delai.dispatchEvent(new Event('input'));
    await stabiliser(fixture);
    expect(el.textContent).toContain('En stock, la variante se vend normalement.');

    [...el.querySelectorAll('button')].find((b) => b.textContent?.includes('Enregistrer cette variante'))!.click();
    await stabiliser(fixture);
    const requete = http.expectOne('/api/admin/produits/7/variantes/5');
    expect(requete.request.body.surCommande).toBe(true);
    expect(requete.request.body.delaiSurCommandeJours).toBe(21);
  });

  it("ne laisse pas la gestion du stock la changer et n'envoie rien", async () => {
    const { fixture, http, el } = await monter('GESTIONNAIRE_STOCK');
    await stabiliser(fixture);
    expect(caseSurCommande(el).disabled).toBe(true);
    [...el.querySelectorAll('button')].find((b) => b.textContent?.includes('Enregistrer cette variante'))!.click();
    await stabiliser(fixture);
    const requete = http.expectOne('/api/admin/produits/7/variantes/5');
    expect('surCommande' in requete.request.body).toBe(false);
  });
});
