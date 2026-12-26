import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { describe, expect, it } from 'vitest';

import { SessionService } from '../../noyau/auth/session.service';
import { ApiAdminService, Moi } from '../noyau/api-admin.service';
import { CadreAdmin } from './cadre-admin';

const moi = (controlesConnexionActifs: boolean): Moi => ({
  id: 1, email: 'admin@exemple.sn', prenom: 'Awa', nom: 'Diop', role: 'ADMIN', secondFacteurActif: true,
  codesSecoursRestants: 10, avertissements: [], controlesConnexionActifs,
});

async function rendre(controlesConnexionActifs: boolean): Promise<HTMLElement> {
  TestBed.configureTestingModule({
    imports: [CadreAdmin],
    providers: [
      provideRouter([]),
      { provide: ApiAdminService, useValue: { reauthentificationOuverte: () => false, get: async () => moi(controlesConnexionActifs) } },
      { provide: SessionService, useValue: { utilisateur: () => ({ role: 'ADMIN' }), deconnecter: async () => undefined } },
    ],
  });
  const fixture = TestBed.createComponent(CadreAdmin);
  fixture.detectChanges();
  await fixture.whenStable();
  fixture.detectChanges();
  return fixture.nativeElement as HTMLElement;
}

describe('CadreAdmin : contrôles de connexion', () => {
  it('affiche le bandeau quand les contrôles de connexion sont coupés', async () => {
    const page = await rendre(false);
    expect(page.textContent).toContain('Contrôles de connexion désactivés : essais en local seulement');
  });

  it('n’affiche rien quand les contrôles sont actifs (cas normal)', async () => {
    const page = await rendre(true);
    expect(page.textContent).not.toContain('Contrôles de connexion désactivés');
  });
});
