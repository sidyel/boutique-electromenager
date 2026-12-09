import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, TestRequest, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { ApercuRetrait, ProduitDetail, Remplacant } from './modeles-produit';
import { RetraitProduit } from './retrait-produit';

const APERCU = '/api/admin/produits/7/retrait/apercu';

const REMPLACANT: Remplacant = { id: 9, slug: 'haier-b', nom: 'Haier B', marque: 'Haier', prixMinimum: 389000, vignette: null };

function apercu(remplacant: Remplacant | null): ApercuRetrait {
  return remplacant
    ? {
        ancienneAdresse: '/produit/haier-a', autresAdresses: 1, statutHttp: 301, adresseCible: `/produit/${remplacant.slug}`,
        remplacant, produitsRedirigesVersCeluiCi: 0, explication: 'Redirection définitive (301).',
      }
    : {
        ancienneAdresse: '/produit/haier-a', autresAdresses: 1, statutHttp: 410, adresseCible: null,
        remplacant: null, produitsRedirigesVersCeluiCi: 0, explication: 'Sans remplaçant, la page répondra « produit retiré » (410).',
      };
}

function monter() {
  TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
  const fixture = TestBed.createComponent(RetraitProduit);
  fixture.componentRef.setInput('produitId', 7);
  fixture.componentRef.setInput('nom', 'Haier A');
  const retires: ProduitDetail[] = [];
  fixture.componentInstance.retire.subscribe((p) => retires.push(p));
  fixture.detectChanges();
  return { fixture, http: TestBed.inject(HttpTestingController), retires, el: fixture.nativeElement as HTMLElement };
}

/** Requête d'aperçu pour ce remplaçant (null : sans remplaçant, donc sans paramètre). */
function requeteApercu(http: HttpTestingController, remplacantId: number | null): TestRequest {
  return http.expectOne(
    (r) => r.url === APERCU && (remplacantId === null ? r.params.keys().length === 0 : r.params.get('remplacantId') === String(remplacantId)),
  );
}

/**
 * Laisse les promesses (résultats des appels) se résoudre puis rend la vue. Uniquement des micro-tâches : aucune minuterie réelle,
 * et pas d'attente de stabilité, qui bloquerait tant qu'une requête reste volontairement en attente.
 */
async function stabiliser(fixture: ComponentFixture<RetraitProduit>): Promise<void> {
  for (let i = 0; i < 10; i++) await Promise.resolve();
  fixture.detectChanges();
}

function bouton(el: HTMLElement, texte: string): HTMLButtonElement {
  return [...el.querySelectorAll('button')].find((b) => b.textContent?.includes(texte)) as HTMLButtonElement;
}

async function chercher(fixture: ComponentFixture<RetraitProduit>, el: HTMLElement, http: HttpTestingController, liste: Remplacant[]) {
  const champ = el.querySelector<HTMLInputElement>('input[type=search]')!;
  champ.value = 'haier';
  champ.dispatchEvent(new Event('input'));
  el.querySelector('form')!.dispatchEvent(new Event('submit'));
  http.expectOne((r) => r.url === '/api/admin/produits/7/remplacants' && r.params.get('q') === 'haier').flush(liste);
  await stabiliser(fixture);
}

describe('RetraitProduit', () => {
  afterEach(() => TestBed.inject(HttpTestingController).verify());

  it("annonce dès l'ouverture ce que donne un retrait sans remplaçant (410)", async () => {
    const { fixture, http, el } = monter();
    requeteApercu(http, null).flush(apercu(null));
    await stabiliser(fixture);

    expect(el.querySelector('.apercu__statut')?.textContent).toBe('410');
    expect(el.querySelector('.apercu')?.textContent).toContain('produit retiré');
    expect(bouton(el, 'Confirmer le retrait').disabled).toBe(false);
  });

  it('cherche un remplaçant, montre la redirection 301 qui en résulte et confirme avec son identifiant', async () => {
    const { fixture, http, el, retires } = monter();
    requeteApercu(http, null).flush(apercu(null));
    await stabiliser(fixture);
    await chercher(fixture, el, http, [REMPLACANT]);

    expect(el.querySelectorAll('.choix').length).toBe(1);
    el.querySelector<HTMLButtonElement>('.choix')!.click();
    requeteApercu(http, 9).flush(apercu(REMPLACANT));
    await stabiliser(fixture);

    expect(el.querySelector('.apercu__statut')?.textContent).toBe('301');
    expect(el.querySelector('.apercu')?.textContent).toContain('/produit/haier-b');
    expect(el.querySelector('.choix')?.getAttribute('aria-pressed')).toBe('true');

    bouton(el, 'Confirmer le retrait').click();
    const envoi = http.expectOne('/api/admin/produits/7/retirer');
    expect(envoi.request.body).toEqual({ remplacantId: 9 });
    envoi.flush({ id: 7, retire: true, remplacantId: 9 });
    await stabiliser(fixture);
    expect(retires.length).toBe(1);
    expect(retires[0].remplacantId).toBe(9);
  });

  it("affiche la raison d'un remplaçant refusé (boucle, non publié) et bloque la confirmation", async () => {
    const { fixture, http, el } = monter();
    requeteApercu(http, null).flush(apercu(null));
    await stabiliser(fixture);
    await chercher(fixture, el, http, [REMPLACANT]);

    el.querySelector<HTMLButtonElement>('.choix')!.click();
    requeteApercu(http, 9).flush(
      { code: 'REMPLACANT_CIRCULAIRE', detail: '« Haier B » renvoie déjà vers « Haier A » : boucle de redirections.' },
      { status: 422, statusText: 'Unprocessable' },
    );
    await stabiliser(fixture);

    expect(el.querySelector('[role=alert]')?.textContent).toContain('boucle de redirections');
    expect(el.querySelector('.apercu')).toBeNull();
    expect(bouton(el, 'Confirmer le retrait').disabled).toBe(true);

    // Ne pas choisir de remplaçant rend la confirmation possible : retrait seul, 410
    bouton(el, 'Ne pas en choisir').click();
    requeteApercu(http, null).flush(apercu(null));
    await stabiliser(fixture);
    expect(bouton(el, 'Confirmer le retrait').disabled).toBe(false);
  });

  it("ignore la réponse tardive d'un ancien choix", async () => {
    const { fixture, http, el } = monter();
    const initiale = requeteApercu(http, null); // reste en attente
    await stabiliser(fixture); // ngModel s'initialise en micro-tâche : avant la saisie, sinon il l'écrase
    await chercher(fixture, el, http, [REMPLACANT]);

    el.querySelector<HTMLButtonElement>('.choix')!.click();
    requeteApercu(http, 9).flush(apercu(REMPLACANT));
    await stabiliser(fixture);
    initiale.flush(apercu(null)); // arrive après : ne doit pas écraser le choix actuel
    await stabiliser(fixture);

    expect(el.querySelector('.apercu__statut')?.textContent).toBe('301');
  });
});
