import { PLATFORM_ID } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { ConsentementService } from '../../noyau/consentement/consentement.service';
import { BandeauConsentement } from './bandeau-consentement';

describe('BandeauConsentement', () => {
  let fixture: ComponentFixture<BandeauConsentement>;
  let consentement: ConsentementService;

  function bouton(texte: string): HTMLButtonElement {
    const trouve = Array.from(fixture.nativeElement.querySelectorAll('button') as NodeListOf<HTMLButtonElement>).find(
      (b) => b.textContent?.trim() === texte,
    );
    if (!trouve) throw new Error(`Bouton « ${texte} » introuvable`);
    return trouve;
  }

  function monter(): void {
    document.cookie = 'bi_consentement=; Max-Age=0; Path=/';
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      imports: [BandeauConsentement],
      providers: [provideRouter([]), { provide: PLATFORM_ID, useValue: 'browser' }],
    });
    consentement = TestBed.inject(ConsentementService);
    fixture = TestBed.createComponent(BandeauConsentement);
    fixture.detectChanges();
  }

  beforeEach(monter);
  afterEach(() => (document.cookie = 'bi_consentement=; Max-Age=0; Path=/'));

  it('n’affiche rien avant l’hydratation', () => {
    expect(fixture.nativeElement.querySelector('.bandeau')).toBeNull();
  });

  it('propose « Tout refuser » et « Tout accepter » avec exactement le même poids visuel', () => {
    consentement.initialiser();
    fixture.detectChanges();

    const refuser = bouton('Tout refuser');
    const accepter = bouton('Tout accepter');
    // Même variante, même taille : mêmes classes
    expect(refuser.className).toBe(accepter.className);
    expect(refuser.className).toContain('bouton--principal');
    expect(bouton('Personnaliser')).toBeTruthy();
  });

  it('« Tout refuser » enregistre le refus et ferme le bandeau', () => {
    consentement.initialiser();
    fixture.detectChanges();
    bouton('Tout refuser').click();
    fixture.detectChanges();

    expect(consentement.choix()).toEqual({ audience: false, publicite: false });
    expect(fixture.nativeElement.querySelector('.bandeau')).toBeNull();
  });

  it('« Personnaliser » montre les trois catégories, décochées, les nécessaires verrouillées', () => {
    consentement.initialiser();
    fixture.detectChanges();
    bouton('Personnaliser').click();
    fixture.detectChanges();

    const cases = Array.from(fixture.nativeElement.querySelectorAll('input[type=checkbox]') as NodeListOf<HTMLInputElement>);
    expect(cases.map((c) => [c.checked, c.disabled])).toEqual([
      [true, true],
      [false, false],
      [false, false],
    ]);

    cases[2].click();
    fixture.detectChanges();
    bouton('Enregistrer mon choix').click();
    expect(consentement.choix()).toEqual({ audience: false, publicite: true });
  });

  it('rouvert depuis le pied de page, il affiche le choix actuel et « Retour » le referme sans rien changer', () => {
    consentement.initialiser();
    consentement.enregistrer({ audience: true, publicite: false });
    consentement.rouvrir();
    fixture.detectChanges();

    const cases = Array.from(fixture.nativeElement.querySelectorAll('input[type=checkbox]') as NodeListOf<HTMLInputElement>);
    expect(cases.map((c) => c.checked)).toEqual([true, true, false]);

    bouton('Retour').click();
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('.bandeau')).toBeNull();
    expect(consentement.choix()).toEqual({ audience: true, publicite: false });
  });
});
