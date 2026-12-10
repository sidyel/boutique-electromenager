import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { describe, expect, it } from 'vitest';

import { ApiAdminService } from '../noyau/api-admin.service';
import { CaisseTechniciens } from './caisse-techniciens';

const VUE = {
  totalNonRemis: 50_000,
  caisses: [{ technicienId: 3, technicien: 'Moussa Fall', attendu: 50_000, encaissements: [] }],
  remises: [],
  aVerifier: [] as unknown[],
};

describe('CaisseTechniciens', () => {
  it('calcule l’écart et exige un motif avant d’enregistrer', async () => {
    const envois: unknown[] = [];
    const api = { get: () => Promise.resolve(VUE), post: (_: string, corps: unknown) => Promise.resolve(envois.push(corps)) };
    TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: ApiAdminService, useValue: api }] });
    const fixture = TestBed.createComponent(CaisseTechniciens);
    await fixture.whenStable();
    const element = fixture.nativeElement as HTMLElement;
    const saisir = async (index: number, valeur: string) => {
      const champ = element.querySelectorAll('input')[index];
      champ.value = valeur;
      champ.dispatchEvent(new Event('input'));
      await fixture.whenStable();
    };
    const bouton = () => element.querySelector('button')!;

    expect(bouton().disabled).toBe(true);
    await saisir(0, '48000');
    expect(element.textContent).toContain('Il manque');
    expect(bouton().disabled).toBe(true);
    await saisir(1, 'Monnaie manquante');
    bouton().click();
    await fixture.whenStable();

    expect(envois).toEqual([{ montantAttendu: 50_000, montantRemis: 48_000, motif: 'Monnaie manquante' }]);
  });

  it('rapproche un paiement mobile seulement avec sa référence', async () => {
    const envois: unknown[] = [];
    const vue = { ...VUE, caisses: [], aVerifier: [{ id: 9, technicien: 'Moussa Fall', numero: 'CMD-1', nature: 'COMMANDE',
      montant: 40_000, moyen: 'WAVE_LIVREUR', date: '2026-12-10T09:00:00Z' }] };
    const api = { get: () => Promise.resolve(vue), post: (url: string, corps: unknown) => Promise.resolve(envois.push([url, corps])) };
    TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: ApiAdminService, useValue: api }] });
    const fixture = TestBed.createComponent(CaisseTechniciens);
    await fixture.whenStable();
    const element = fixture.nativeElement as HTMLElement;
    const bouton = element.querySelector('button')!;
    expect(bouton.disabled).toBe(true);

    const champ = element.querySelector('input')!;
    champ.value = ' TX-42 ';
    champ.dispatchEvent(new Event('input'));
    await fixture.whenStable();
    bouton.click();
    await fixture.whenStable();

    expect(envois).toEqual([['/api/admin/caisse/encaissements/9/rapprochement', { reference: 'TX-42' }]]);
  });
});
