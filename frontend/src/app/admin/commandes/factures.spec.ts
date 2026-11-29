import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { describe, expect, it } from 'vitest';

import { ApiAdminService } from '../noyau/api-admin.service';
import { Factures, adressePdf, parametresRecherche } from './factures';

describe('parametresRecherche', () => {
  it('n’envoie que les champs renseignés', () => {
    expect(parametresRecherche('  ', '', '', 'TOUS', 1)).toEqual({ page: '1', taille: '20' });
    expect(parametresRecherche(' Awa ', '2026-11-01', '2026-11-30', 'AVOIR', 2)).toEqual({
      page: '2',
      taille: '20',
      q: 'Awa',
      du: '2026-11-01',
      au: '2026-11-30',
      type: 'AVOIR',
    });
  });
});

describe('adressePdf', () => {
  it('la facture et l’avoir n’ont pas la même route', () => {
    expect(adressePdf({ type: 'FACTURE', numero: 'FAC-2026-000001' })).toBe('/api/admin/factures/FAC-2026-000001/pdf');
    expect(adressePdf({ type: 'AVOIR', numero: 'AV-2026-000001' })).toBe('/api/admin/avoirs/AV-2026-000001/pdf');
  });
});

class ApiFausse {
  telechargements: { url: string; params?: Record<string, string> }[] = [];
  reauthentificationOuverte = () => false;
  async get() {
    return { elements: [], page: 1, taille: 20, totalElements: 0, totalPages: 0, totalFactures: 0, totalAvoirs: 0 };
  }
  async telecharger(url: string, params?: Record<string, string>) {
    this.telechargements.push({ url, params });
  }
}

describe('Factures', () => {
  it('l’export CSV exige une période puis demande le fichier de cette période', async () => {
    const api = new ApiFausse();
    TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: ApiAdminService, useValue: api }] });
    const f = TestBed.createComponent(Factures);
    f.detectChanges();
    await f.whenStable();
    f.detectChanges();
    const racine = f.nativeElement as HTMLElement;
    const exporter = () => Array.from(racine.querySelectorAll('button')).find((b) => b.textContent?.includes('Exporter'))!;
    expect(exporter().disabled).toBe(true);

    const instance = f.componentInstance as unknown as { du: string; au: string; exporter: () => Promise<void> };
    instance.du = '2026-11-01';
    instance.au = '2026-11-30';
    await instance.exporter();
    expect(api.telechargements).toEqual([{ url: '/api/admin/factures/export.csv', params: { du: '2026-11-01', au: '2026-11-30' } }]);
  });
});
