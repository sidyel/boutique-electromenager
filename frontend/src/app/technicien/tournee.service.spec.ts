import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, TestRequest, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { etapeAffichee } from './modeles-technicien';
import { STOCKAGE_FILE, StockageMemoire } from './stockage-file';
import { TourneeService } from './tournee.service';

const TOURNEE = { genereLe: '2026-12-09T08:00:00Z', interventions: [], supplements: [], marchands: { wave: null, orangeMoney: null } };

describe('TourneeService : file d’attente hors réseau', () => {
  let service: TourneeService;
  let controleur: HttpTestingController;
  let stockage: StockageMemoire;

  beforeEach(async () => {
    stockage = new StockageMemoire();
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), TourneeService, { provide: STOCKAGE_FILE, useValue: stockage }],
    });
    service = TestBed.inject(TourneeService);
    controleur = TestBed.inject(HttpTestingController);
    const demarrage = service.demarrer(7);
    (await attendre('/api/technicien/interventions')).flush(TOURNEE);
    await demarrage;
  });

  afterEach(() => controleur.verify());

  /** L'envoi enchaîne des lectures du stockage : on attend que la requête parte. */
  function attendre(url: string): Promise<TestRequest> {
    return vi.waitFor(() => {
      const [requete] = controleur.match(url);
      if (!requete) throw new Error(`aucune requête vers ${url}`);
      return requete;
    });
  }

  const couper = (r: TestRequest) => r.error(new ProgressEvent('error'));

  it('hors réseau, l’action reste en attente puis repart avec la même clé', async () => {
    const geste = service.agir(12, { type: 'EN_ROUTE' });
    const premier = await attendre('/api/technicien/interventions/12/actions');
    const cle = premier.request.body.cle;
    couper(premier);
    couper(await attendre('/api/technicien/interventions'));
    await geste;
    expect(service.enAttente()).toBe(1);
    expect(service.horsReseau()).toBe(true);

    const reprise = service.synchroniser();
    const second = await attendre('/api/technicien/interventions/12/actions');
    expect(second.request.body.cle).toBe(cle);
    second.flush({});
    (await attendre('/api/technicien/interventions')).flush(TOURNEE);
    await reprise;
    expect(service.enAttente()).toBe(0);
    expect(service.horsReseau()).toBe(false);
  });

  it('un refus du serveur bloque la suite de la même intervention, pas les autres', async () => {
    const premier = service.agir(12, { type: 'EN_ROUTE' });
    (await attendre('/api/technicien/interventions/12/actions')).flush(
      { code: 'COMMANDE_NON_CONFIRMEE', detail: 'Pas confirmée.' }, { status: 409, statusText: 'Conflict' });
    (await attendre('/api/technicien/interventions')).flush(TOURNEE);
    await premier;
    expect(service.file()[0].echec).toBe('Pas confirmée.');

    const bloque = service.agir(12, { type: 'ARRIVE' });
    (await attendre('/api/technicien/interventions')).flush(TOURNEE);
    await bloque;
    const autre = service.agir(30, { type: 'ARRIVE' });
    (await attendre('/api/technicien/interventions/30/actions')).flush({});
    (await attendre('/api/technicien/interventions')).flush(TOURNEE);
    await autre;
    expect(service.enAttente()).toBe(2);
  });

  it('une photo : signature, envoi au stockage, confirmation', async () => {
    const geste = service.ajouterPhoto(12, 'AVANT', new Blob(['x']), 'avant.jpg');
    const preparation = await attendre('/api/technicien/interventions/12/photos');
    const cle = preparation.request.body.cle;
    preparation.flush({ dejaRecue: false, envoi: { urlEnvoi: 'https://stockage.test/upload', parametres: { type: 'authenticated' } } });
    const envoi = await attendre('https://stockage.test/upload');
    expect((envoi.request.body as FormData).get('type')).toBe('authenticated');
    envoi.flush({});
    (await attendre(`/api/technicien/interventions/12/photos/${cle}/confirmation`)).flush(null);
    (await attendre('/api/technicien/interventions')).flush(TOURNEE);
    await geste;
    expect(service.enAttente()).toBe(0);
  });

  it('un refus du stockage des photos s’affiche au lieu d’attendre en silence', async () => {
    const geste = service.ajouterPhoto(12, 'AVANT', new Blob(['x']), 'avant.jpg');
    (await attendre('/api/technicien/interventions/12/photos')).flush(
      { dejaRecue: false, envoi: { urlEnvoi: 'https://stockage.test/upload', parametres: {} } });
    (await attendre('https://stockage.test/upload')).flush({}, { status: 401, statusText: 'Unauthorized' });
    (await attendre('/api/technicien/interventions')).flush(TOURNEE);
    await geste;
    expect(service.file()[0].echec).toBeTruthy();
  });

  it('accès coupé : la tournée et les coordonnées des clients sont effacées', async () => {
    const reprise = service.synchroniser();
    (await attendre('/api/technicien/interventions')).flush({ code: 'SESSION_INVALIDE' }, { status: 401, statusText: 'Unauthorized' });
    await reprise;
    expect(service.tournee()).toBeNull();
    expect(service.accesCoupe()).toBe(true);
  });

  it('chaque technicien n’envoie que ses propres actions', async () => {
    await stockage.enregistrer({ cle: 'a', technicienId: 99, rendezVousId: 1, ordre: 1, genre: 'ACTION',
      action: { cle: 'a', type: 'ARRIVE', faiteLe: '2026-12-09T08:00:00Z' } });
    const reprise = service.synchroniser();
    (await attendre('/api/technicien/interventions')).flush(TOURNEE);
    await reprise;
    expect(service.enAttente()).toBe(0);
  });

  it('l’étape affichée avance avec les actions en attente, pas avec les refusées', () => {
    expect(etapeAffichee(null, [{ type: 'EN_ROUTE' }, { type: 'ARRIVE' }])).toBe('SUR_PLACE');
    expect(etapeAffichee('SUR_PLACE', [{ type: 'TERMINER', echec: 'refus' }])).toBe('SUR_PLACE');
  });
});
