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

  it('propose les techniciens, demande confirmation sans la compétence, et fige après l’installation', async () => {
    const envois: unknown[] = [];
    let fiche: object = { ...FICHE, rendezVous: { ...FICHE.rendezVous, statut: 'PREVU', date: '2026-12-11', creneau: 'MATIN' } };
    const candidat = { couvreZone: true, interventionsDuJour: 0, absent: false, occupePar: null, competencesManquantes: [], propose: true };
    const suggestions = [
      { ...candidat, id: 3, nom: 'Moussa Fall', competencesManquantes: ['Cassette'], propose: false },
      { ...candidat, id: 4, nom: 'Awa Ndiaye', occupePar: 'CMD-9', propose: false },
    ];
    const api = {
      get: (url: string) => Promise.resolve(url.endsWith('/suggestions') ? suggestions : fiche),
      put: (url: string, corps: { forcer: boolean }) => {
        envois.push([url, corps]);
        if (!corps.forcer) {
          return Promise.reject(
            new HttpErrorResponse({ status: 409, error: { code: 'COMPETENCE_MANQUANTE', detail: 'Moussa Fall n’a pas la compétence : Cassette.' } }),
          );
        }
        fiche = { ...fiche, etape: 'TERMINEE', technicienId: 3 };
        return Promise.resolve();
      },
    };
    TestBed.configureTestingModule({ providers: [{ provide: ApiAdminService, useValue: api }] });
    const fixture = TestBed.createComponent(RdvCommande);
    fixture.componentRef.setInput('numero', 'CMD-1');
    const element = fixture.nativeElement as HTMLElement;
    const bouton = (texte: string) =>
      [...element.querySelectorAll('button')].find((b) => (b.getAttribute('aria-label') ?? b.textContent ?? '').includes(texte));
    await fixture.whenStable();
    await fixture.whenStable();
    expect(element.textContent).toContain('Déjà pris sur ce créneau (CMD-9)');
    expect(bouton('Affecter Awa Ndiaye')).toBeFalsy();

    bouton('Affecter Moussa Fall')!.click();
    await fixture.whenStable();
    expect(element.textContent).toContain('n’a pas la compétence');
    bouton('Affecter quand même')!.click();
    await fixture.whenStable();
    await fixture.whenStable();

    expect(envois).toEqual([
      ['/api/admin/rendez-vous/CMD-1/technicien', { technicienId: 3, forcer: false }],
      ['/api/admin/rendez-vous/CMD-1/technicien', { technicienId: 3, forcer: true }],
    ]);
    expect(element.textContent).toContain('Installation terminée');
    expect(element.textContent).toContain('le technicien ne change plus');
    expect(bouton('Retirer')).toBeFalsy();
    expect(element.textContent).not.toContain('Awa Ndiaye');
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
