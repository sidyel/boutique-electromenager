import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { describe, expect, it } from 'vitest';

import { ApiAdminService } from '../noyau/api-admin.service';
import { AConfirmer } from './a-confirmer';
import { DetailCommande, HistoriqueClient, ResumeCommande, niveauAlerte } from './modeles-commande';

const historique = (p: Partial<HistoriqueClient>): HistoriqueClient => ({
  autres: 0, livrees: 0, annulees: 0, injoignables: 0, faussesAdresses: 0, enCours: 0, recentes: [], ...p,
});

const resume = (numero: string): ResumeCommande => ({
  numero, dateCreation: '2026-11-29T10:00:00Z', expireLe: null, statut: 'EN_ATTENTE_CONFIRMATION', nomClient: 'Awa Diop',
  telephone: '+221771234567', email: null, modeLivraison: 'LIVRAISON', modePaiement: 'A_LA_LIVRAISON', total: 12000,
});

const detail = (numero: string): DetailCommande =>
  ({
    numero, statut: 'EN_ATTENTE_CONFIRMATION', total: 12000, fraisLivraison: 2000, lignes: [], historique: [], adresse: null,
    client: historique({}),
    contact: { telephone: '+221771234567', lienAppel: 'tel:+221771234567', lienWhatsapp: 'https://wa.me/221771234567', messageWhatsapp: 'Bonjour' },
  }) as unknown as DetailCommande;

describe('niveauAlerte', () => {
  it('un numéro sans histoire n’alerte pas', () => {
    expect(niveauAlerte(historique({ autres: 2, livrees: 2 }))).toBe('aucun');
  });
  it('un faux numéro ou deux injoignables signalent un risque', () => {
    expect(niveauAlerte(historique({ autres: 1, annulees: 1, faussesAdresses: 1 }))).toBe('risque');
    expect(niveauAlerte(historique({ autres: 2, annulees: 2, injoignables: 2 }))).toBe('risque');
  });
  it('un injoignable isolé ou plus d’annulations que de livraisons invitent à la prudence', () => {
    expect(niveauAlerte(historique({ autres: 1, annulees: 1, injoignables: 1 }))).toBe('prudence');
    expect(niveauAlerte(historique({ autres: 3, livrees: 1, annulees: 2 }))).toBe('prudence');
  });
});

/** Serveur factice : une file de deux commandes ; les actions et la suivante sont enregistrées. */
class ApiFausse {
  appels: string[] = [];
  file = [resume('CMD-1'), resume('CMD-2')];
  reauthentificationOuverte = () => false;
  async lireSiModifie() {
    return { corps: { elements: this.file, page: 1, taille: 100, totalElements: this.file.length, totalPages: 1 }, etag: 'W/"1"' };
  }
  async get(url: string, params?: Record<string, string>) {
    if (url.endsWith('/a-confirmer/suivante')) {
      this.appels.push(`suivante apres=${params?.['apres']}`);
      return this.file.find((c) => c.numero !== params?.['apres']) ?? null;
    }
    return detail(url.split('/').pop() as string);
  }
  async post(url: string, corps?: unknown) {
    this.appels.push(`POST ${url} ${JSON.stringify(corps ?? null)}`);
    this.file = this.file.filter((c) => !url.includes(c.numero));
    return {};
  }
}

describe('AConfirmer', () => {
  async function ouvrir(api: ApiFausse) {
    TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: ApiAdminService, useValue: api }] });
    const fixture = TestBed.createComponent(AConfirmer);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    return fixture;
  }

  it('affiche la plus ancienne commande puis, après la confirmation, la suivante', async () => {
    const api = new ApiFausse();
    const fixture = await ouvrir(api);
    const texte = () => (fixture.nativeElement as HTMLElement).textContent ?? '';
    expect(texte()).toContain('CMD-1');

    const boutons = Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('button'));
    boutons.find((b) => b.textContent?.includes('Confirmer'))!.click();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(api.appels).toContain('POST /api/admin/commandes/CMD-1/confirmer null');
    expect(api.appels).toContain('suivante apres=CMD-1');
    expect(texte()).toContain('CMD-2');
    expect(texte()).toContain('Commande CMD-1 confirmée.');
  });

  it('l’annulation envoie le motif choisi et la précision', async () => {
    const api = new ApiFausse();
    const fixture = await ouvrir(api);
    const racine = fixture.nativeElement as HTMLElement;
    Array.from(racine.querySelectorAll('button')).find((b) => b.textContent?.trim() === 'Annuler')!.click();
    fixture.detectChanges();

    const instance = fixture.componentInstance as unknown as { motif: string; precision: string; annuler: () => Promise<void> };
    instance.motif = 'AUTRE';
    instance.precision = 'Adresse hors zone';
    await instance.annuler();
    fixture.detectChanges();

    expect(api.appels).toContain('POST /api/admin/commandes/CMD-1/annuler {"motif":"AUTRE","precision":"Adresse hors zone"}');
  });

  it('devis avec acompte : pas de bouton « Confirmer », renvoi vers le versement', async () => {
    const api = new ApiFausse();
    api.get = async (url: string) => ({ ...detail(url.split('/').pop() as string), acompteAttendu: true });
    const racine = (await ouvrir(api)).nativeElement as HTMLElement;
    const boutons = Array.from(racine.querySelectorAll('button')).map((b) => b.textContent?.trim());
    expect(boutons).toContain('Annuler');
    expect(boutons).not.toContain('Confirmer');
    expect(racine.textContent).toContain('acompte attendu');
  });

  it('une file vide affiche le message de fin', async () => {
    const api = new ApiFausse();
    api.file = [];
    const fixture = await ouvrir(api);
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('Plus aucune commande à confirmer');
  });
});
