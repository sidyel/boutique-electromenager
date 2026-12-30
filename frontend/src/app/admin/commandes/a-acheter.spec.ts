import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { vi } from 'vitest';

import { SessionService } from '../../noyau/auth/session.service';
import { ApiAdminService } from '../noyau/api-admin.service';
import { AAcheter, LigneAAcheter } from './a-acheter';

const ligne: LigneAAcheter = {
  ligneId: 7, numero: 'CMD-1', client: 'Awa', telephone: '+221770000001', statut: 'CONFIRMEE', etape: 'ACOMPTE_RECU',
  produit: 'Split 1,5 CV', sku: 'CLIM-1', quantite: 1, delaiJours: 21, prixUnitaire: 452_001,
  acompteRecuLe: '2027-01-01T10:00:00Z', datePromise: '2027-01-22', joursRetard: 3, prixAchat: null, fournisseur: null,
};

describe('AAcheter (à acheter chez le fournisseur)', () => {
  async function afficher(role: string) {
    const api = { get: vi.fn(async () => [ligne]), put: vi.fn(async () => ({})) };
    TestBed.configureTestingModule({
      imports: [AAcheter],
      providers: [
        provideRouter([]),
        { provide: ApiAdminService, useValue: api },
        { provide: SessionService, useValue: { utilisateur: () => ({ role }) } },
      ],
    });
    const fixture = TestBed.createComponent(AAcheter);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    return { element: fixture.nativeElement as HTMLElement, api };
  }

  it('montre le retard ; pas de prix d’achat hors administration', async () => {
    const { element } = await afficher('SERVICE_CLIENT');
    expect(element.textContent).toContain('3 jours de retard');
    expect(element.textContent).toContain('CLIM-1');
    expect(element.querySelector('form')).toBeNull();
  });

  it('administration : saisie du prix d’achat et du fournisseur', async () => {
    const { element, api } = await afficher('ADMIN');
    expect(element.querySelector('form')).not.toBeNull();
    element.querySelector('form')!.dispatchEvent(new Event('submit'));
    await new Promise((r) => setTimeout(r));
    expect(api.put).toHaveBeenCalledWith('/api/admin/sur-commande/lignes/7/achat', { prixAchat: null, fournisseur: null });
  });
});
