import { provideRouter } from '@angular/router';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, TestRequest, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { pomperJusquAuRepos } from '../../test-utils/pomper-jusqu-au-repos';
import { LigneStock, PageStock } from './modeles-stock';
import { StockAdmin } from './stock-admin';

const LIGNE: LigneStock = {
  varianteId: 5, produitId: 2, produit: 'Haier KGN A15', slug: 'haier-kgn-a15', libelle: '16 L / 512 L', sku: 'HAIER-A15-16',
  gtin: '4711081111111', stock: 8, reserve: 2, physique: 10, seuilAlerte: 2, actif: true, etat: 'NORMAL',
};

function page(lignes: LigneStock[]): PageStock {
  return { lignes, total: lignes.length, page: 0, taille: 30, enRupture: 1, stockFaible: 3 };
}

async function monter() {
  TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])] });
  const fixture = TestBed.createComponent(StockAdmin);
  const http = TestBed.inject(HttpTestingController);
  const el = fixture.nativeElement as HTMLElement;
  fixture.detectChanges();
  await repos(fixture, http, (r) => (r.request.url === '/api/admin/stock' ? page([LIGNE]) : null));
  return { fixture, http, el };
}

/** Répond aux appels en attente jusqu'au repos ; `reponse` renvoie le corps ou null pour laisser l'appel en attente. */
async function repos(fixture: ComponentFixture<unknown>, http: HttpTestingController, reponse: (r: TestRequest) => unknown) {
  await pomperJusquAuRepos({
    fixture,
    repondre: () => {
      const appels = http.match(() => true);
      for (const appel of appels) {
        const corps = reponse(appel);
        if (corps === null) throw new Error(`Appel inattendu : ${appel.request.method} ${appel.request.urlWithParams}`);
        appel.flush(corps as object);
      }
      return appels.length;
    },
  });
}

function bouton(el: HTMLElement, texte: string): HTMLButtonElement {
  return [...el.querySelectorAll('button')].find((b) => b.textContent?.trim().startsWith(texte)) as HTMLButtonElement;
}

function saisir(el: HTMLElement, nom: string, valeur: string): void {
  const champ = el.querySelector<HTMLInputElement>(`input[name=${nom}]`)!;
  champ.value = valeur;
  champ.dispatchEvent(new Event('input'));
}

describe('StockAdmin', () => {
  it('affiche une carte par variante avec ses compteurs, ruptures en tête de filtre', async () => {
    const { el } = await monter();
    expect(el.textContent).toContain('Haier KGN A15');
    expect(el.textContent).toContain('HAIER-A15-16');
    expect(bouton(el, 'Ruptures').textContent).toContain('(1)');
    expect(bouton(el, 'Stock faible').textContent).toContain('(4)');
  });

  it("calcule l'écart d'inventaire net des réservations et refuse un comptage sous le réservé", async () => {
    const { fixture, el } = await monter();
    el.querySelector<HTMLButtonElement>('.ligne')!.click();
    fixture.detectChanges();
    bouton(el, 'Inventaire').click();
    fixture.detectChanges();

    saisir(el, 'quantite', '9');
    fixture.detectChanges();
    expect(el.querySelector('.ecart')!.textContent).toContain('Écart : -1');

    saisir(el, 'quantite', '10');
    fixture.detectChanges();
    expect(el.querySelector('.ecart')!.textContent).toContain('Aucun écart');

    saisir(el, 'quantite', '1');
    fixture.detectChanges();
    expect(el.querySelector('.ecart')!.textContent).toContain('recomptez');
    expect(bouton(el, 'Enregistrer le comptage').disabled).toBe(true);
  });

  it("un ajustement exige un motif et envoie une variation signée", async () => {
    const { fixture, http, el } = await monter();
    el.querySelector<HTMLButtonElement>('.ligne')!.click();
    fixture.detectChanges();
    bouton(el, 'Ajustement').click();
    fixture.detectChanges();

    saisir(el, 'quantite', '2');
    fixture.detectChanges();
    expect(bouton(el, "Enregistrer l'ajustement").disabled).toBe(true);

    bouton(el, 'Casse').click();
    fixture.detectChanges();
    expect(bouton(el, "Enregistrer l'ajustement").disabled).toBe(false);

    bouton(el, "Enregistrer l'ajustement").click();
    let corps: unknown = null;
    await repos(fixture, http, (r) => {
      if (r.request.url === '/api/admin/stock/5/ajustement') {
        corps = r.request.body;
        return { ligne: { ...LIGNE, stock: 6, physique: 8 }, variation: -2, enregistre: true, message: 'Ajustement enregistré : -2.' };
      }
      return r.request.url === '/api/admin/stock' ? page([LIGNE]) : null;
    });
    expect(corps).toEqual({ variation: -2, motif: 'Casse' });
    expect(el.textContent).toContain('Ajustement enregistré : -2.');
  });

  it('une réception envoie la quantité et la référence', async () => {
    const { fixture, http, el } = await monter();
    el.querySelector<HTMLButtonElement>('.ligne')!.click();
    fixture.detectChanges();
    saisir(el, 'quantite', '12');
    saisir(el, 'reference', 'BL-2041');
    fixture.detectChanges();

    bouton(el, 'Enregistrer la réception').click();
    let corps: unknown = null;
    await repos(fixture, http, (r) => {
      if (r.request.url === '/api/admin/stock/5/reception') {
        corps = r.request.body;
        return { ligne: { ...LIGNE, stock: 20, physique: 22 }, variation: 12, enregistre: true, message: 'Entrée enregistrée : +12.' };
      }
      return r.request.url === '/api/admin/stock' ? page([LIGNE]) : null;
    });
    expect(corps).toEqual({ quantite: 12, reference: 'BL-2041' });
    expect(el.querySelector('.ligne__stock')!.textContent).toContain('20');
  });

  it("recharge les chiffres et affiche l'erreur quand le stock a bougé entre-temps (409)", async () => {
    const { fixture, http, el } = await monter();
    el.querySelector<HTMLButtonElement>('.ligne')!.click();
    fixture.detectChanges();
    bouton(el, 'Ajustement').click();
    fixture.detectChanges();
    saisir(el, 'quantite', '8');
    fixture.detectChanges();
    bouton(el, 'Casse').click();
    fixture.detectChanges();
    bouton(el, "Enregistrer l'ajustement").click();

    let relue = false;
    await pomperJusquAuRepos({
      fixture,
      repondre: () => {
        const appels = http.match(() => true);
        for (const a of appels) {
          if (a.request.url === '/api/admin/stock/5/ajustement') {
            a.flush({ code: 'STOCK_INSUFFISANT', detail: 'Le stock vendable est de 3 : on ne peut pas retirer 8.' }, { status: 409, statusText: 'Conflict' });
          } else if (a.request.url === '/api/admin/stock/5') {
            relue = true;
            a.flush({ ...LIGNE, stock: 3, physique: 5 });
          } else {
            a.flush(page([LIGNE]));
          }
        }
        return appels.length;
      },
    });
    expect(el.textContent).toContain('Le stock vendable est de 3');
    expect(relue).toBe(true);
  });

  it("n'offre pas le bouton Scanner quand le navigateur ne lit pas les codes-barres", async () => {
    const { el } = await monter();
    expect(bouton(el, 'Scanner')).toBeUndefined();
  });
});
