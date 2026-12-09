import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';

import { ApiAdminService } from '../noyau/api-admin.service';
import { joursEquipe } from './modeles-admin-rdv';
import { RdvCommande } from './rdv-commande';

const FICHE = {
  rendezVous: { statut: 'A_FIXER', date: null, creneau: null, dureeCreneaux: 1, peutChoisir: true },
  livraison: '2026-12-11',
  livraisonFixee: false,
  technicienId: null,
  etape: null,
  creneaux: [{ date: '2026-12-11', creneaux: [{ creneau: 'MATIN', prises: 10, capacite: 10, complet: true, delaiCourt: true }] }],
};

describe('RdvCommande', () => {
  it('demande une confirmation explicite avant de forcer un créneau', async () => {
    const envois: unknown[] = [];
    const api = {
      get: () => Promise.resolve(FICHE),
      put: (_: string, corps: { forcer: boolean }) => {
        envois.push(corps);
        return corps.forcer
          ? Promise.resolve()
          : Promise.reject(
              new HttpErrorResponse({ status: 409, error: { code: 'DEROGATION_REQUISE', detail: 'À confirmer pour ce créneau : dépasse la capacité.' } }),
            );
      },
    };
    TestBed.configureTestingModule({ providers: [{ provide: ApiAdminService, useValue: api }] });
    const fixture = TestBed.createComponent(RdvCommande);
    fixture.componentRef.setInput('numero', 'CMD-1');
    const element = fixture.nativeElement as HTMLElement;
    const cliquer = async (texte: string) => {
      const bouton = [...element.querySelectorAll('button')].find((b) => b.textContent?.includes(texte));
      expect(bouton, texte).toBeTruthy();
      bouton!.click();
      await fixture.whenStable();
    };
    await fixture.whenStable();

    await cliquer('Fixer le rendez-vous');
    await cliquer('Matin');
    await cliquer('Enregistrer :');

    expect(element.textContent).toContain('dépasse la capacité');
    expect(envois).toEqual([{ date: '2026-12-11', creneau: 'MATIN', forcer: false }]);
    await cliquer('Forcer ce créneau');
    expect(envois.at(-1)).toEqual({ date: '2026-12-11', creneau: 'MATIN', forcer: true });
  });

  it('affecte un technicien et ne laisse plus rien changer après l’installation', async () => {
    const envois: unknown[] = [];
    let fiche: object = { ...FICHE, rendezVous: { ...FICHE.rendezVous, statut: 'PREVU', date: '2026-12-11', creneau: 'MATIN' } };
    const api = {
      get: (url: string) => Promise.resolve(url.endsWith('/techniciens') ? [{ id: 3, nom: 'Moussa Fall' }] : fiche),
      put: (url: string, corps: unknown) => Promise.resolve(envois.push([url, corps])),
    };
    TestBed.configureTestingModule({ providers: [{ provide: ApiAdminService, useValue: api }] });
    const fixture = TestBed.createComponent(RdvCommande);
    fixture.componentRef.setInput('numero', 'CMD-1');
    await fixture.whenStable();
    const element = fixture.nativeElement as HTMLElement;
    const liste = element.querySelector('select')!;
    fiche = { ...fiche, etape: 'TERMINEE', technicienId: 3 };
    liste.selectedIndex = 1;
    liste.dispatchEvent(new Event('change'));
    await fixture.whenStable();

    expect(envois).toEqual([['/api/admin/rendez-vous/CMD-1/technicien', { technicienId: 3 }]]);
    expect(element.textContent).toContain('Installation terminée');
    expect(element.querySelector('select')!.disabled).toBe(true);
    expect(element.textContent).not.toContain('Déplacer');
  });

  it('signale à l’équipe les créneaux complets ou trop proches sans les désactiver', () => {
    expect(joursEquipe(FICHE.creneaux as never)[0].creneaux[0]).toEqual({
      creneau: 'MATIN',
      disponible: true,
      mention: 'Complet 10 / 10 · délai court',
    });
  });
});
