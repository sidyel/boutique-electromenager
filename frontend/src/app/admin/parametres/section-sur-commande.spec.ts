import { TestBed } from '@angular/core/testing';

import { ParametresSiteAdmin } from './modeles-parametres';
import { SectionSurCommande } from './section-sur-commande';

function parametres(encaissable: boolean): ParametresSiteAdmin {
  return {
    surCommande: {
      active: false, acomptePourcent: 50, quantiteMax: 2, delaiVerificationHeures: 24, delaiAcompteHeures: 48,
      delaiAnnulationHeures: 24, acompteEncaissable: encaissable,
    },
  } as ParametresSiteAdmin;
}

describe('SectionSurCommande', () => {
  async function afficher(encaissable: boolean) {
    TestBed.configureTestingModule({ imports: [SectionSurCommande] });
    const fixture = TestBed.createComponent(SectionSurCommande);
    fixture.componentRef.setInput('p', parametres(encaissable));
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    return fixture;
  }

  it('coupée par défaut : rien ne change pour le client', async () => {
    const fixture = await afficher(true);
    const element = fixture.nativeElement as HTMLElement;
    expect(element.querySelector<HTMLInputElement>('input[name="active"]')!.checked).toBe(false);
    expect(element.textContent).toContain('Rien ne change');
  });

  it('sans moyen d’encaisser l’acompte : alerte, et un devis au lieu du panier une fois activée', async () => {
    const fixture = await afficher(false);
    const element = fixture.nativeElement as HTMLElement;
    expect(element.textContent).toContain('Aucun moyen d\'encaisser l\'acompte');
    const caseActive = element.querySelector<HTMLInputElement>('input[name="active"]')!;
    caseActive.click();
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(element.textContent).toContain('Demander un devis');
  });

  it('enregistre la section « sur-commande » avec les réglages saisis', async () => {
    const fixture = await afficher(true);
    const envois: unknown[] = [];
    fixture.componentInstance.sauver.subscribe((d) => envois.push(d));
    (fixture.nativeElement as HTMLElement).querySelector('form')!.dispatchEvent(new Event('submit'));
    expect(envois).toEqual([{ section: 'sur-commande', corps: expect.objectContaining({ active: false, acomptePourcent: 50, delaiAcompteHeures: 48 }) }]);
  });
});
