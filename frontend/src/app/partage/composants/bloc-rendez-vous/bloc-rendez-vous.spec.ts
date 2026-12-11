import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { ParametresSiteService } from '../../../noyau/donnees/parametres-site.service';
import { FicheRendezVous, RendezVous, libelleRendezVous } from '../../../noyau/rendez-vous/modeles-rendez-vous';
import { BlocRendezVous } from './bloc-rendez-vous';

const BASE = '/api/rendez-vous/1.signature';

function fiche(rdv: Partial<RendezVous>): FicheRendezVous {
  return {
    rendezVous: {
      statut: 'A_FIXER', date: null, creneau: null, dureeCreneaux: 1, peutChoisir: true, peutAnnuler: false,
      reportsRestants: 2, blocage: null, message: null, ...rdv,
    },
    creneaux: [
      { date: '2026-12-14', creneaux: [{ creneau: 'MATIN', disponible: false }, { creneau: 'APRES_MIDI', disponible: true }] },
    ],
  };
}

describe('BlocRendezVous', () => {
  let http: HttpTestingController;

  beforeEach(() => {
    const site = {
      parametres: () => null,
      lienTelephone: () => 'tel:+221338000000',
      telephoneAffiche: () => '33 800 00 00',
    };
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), { provide: ParametresSiteService, useValue: site }],
    });
    http = TestBed.inject(HttpTestingController);
  });

  async function rendre(reponse: FicheRendezVous | null) {
    const composant = TestBed.createComponent(BlocRendezVous);
    composant.componentRef.setInput('base', BASE);
    composant.detectChanges();
    http.expectOne(BASE).flush(reponse);
    await composant.whenStable();
    composant.detectChanges();
    return composant;
  }

  const boutons = (racine: HTMLElement) => [...racine.querySelectorAll('button')];

  it('propose les créneaux, marque les complets et enregistre le choix', async () => {
    const composant = await rendre(fiche({}));
    const racine = composant.nativeElement as HTMLElement;
    const [matin, apresMidi] = boutons(racine);
    expect(matin.disabled).toBe(true);
    expect(matin.textContent).toContain('Complet');
    expect(racine.textContent).not.toMatch(/\d+ ?\/ ?\d+/);

    apresMidi.click();
    composant.detectChanges();
    boutons(racine).find((b) => b.textContent?.includes('Confirmer'))!.click();
    const envoi = http.expectOne(BASE);
    expect(envoi.request.method).toBe('PUT');
    expect(envoi.request.body).toEqual({ date: '2026-12-14', creneau: 'APRES_MIDI' });
    envoi.flush(fiche({ statut: 'PREVU', date: '2026-12-14', creneau: 'APRES_MIDI', peutAnnuler: true }));
    await composant.whenStable();
    composant.detectChanges();
    expect(racine.textContent).toContain(libelleRendezVous({ date: '2026-12-14', creneau: 'APRES_MIDI' }, 1));
    expect(racine.textContent).toContain('Changer de date');
  });

  it('renvoie vers le téléphone quand le client ne peut plus modifier en ligne', async () => {
    const composant = await rendre(
      fiche({ statut: 'PREVU', date: '2026-12-14', creneau: 'MATIN', peutChoisir: false, blocage: 'RENDEZ_VOUS_TROP_PROCHE', message: 'Appelez-nous.' }),
    );
    const racine = composant.nativeElement as HTMLElement;
    expect(racine.textContent).toContain('Appelez-nous.');
    expect(boutons(racine)).toHaveLength(0);
    expect(racine.querySelector('a[href^="tel:"]')).not.toBeNull();
  });

  it('devis sans acompte versé : annonce quand la date pourra être choisie, sans bouton ni appel', async () => {
    const message = 'Vous pourrez choisir votre date dès réception de l’acompte.';
    const composant = await rendre(fiche({ peutChoisir: false, blocage: 'ACOMPTE_ATTENDU', message }));
    const racine = composant.nativeElement as HTMLElement;
    expect(racine.textContent).toContain(message);
    expect(racine.textContent).not.toContain('Choisissez la date');
    expect(boutons(racine)).toHaveLength(0);
    expect(racine.querySelector('a')).toBeNull();
  });

  it('n’affiche rien pour une commande sans installation', async () => {
    const composant = await rendre(null);
    expect((composant.nativeElement as HTMLElement).textContent?.trim()).toBe('');
  });
});
