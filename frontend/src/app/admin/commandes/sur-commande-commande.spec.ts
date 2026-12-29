import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { vi } from 'vitest';

import { ApiAdminService } from '../noyau/api-admin.service';
import { EtatSurCommande, SurCommandeCommande } from './sur-commande-commande';

function etat(champs: Partial<EtatSurCommande> = {}): EtatSurCommande {
  return {
    numero: 'CMD-1', statut: 'EN_ATTENTE_PAIEMENT', etape: 'ACOMPTE_DEMANDE', paiementComplet: false, total: 452_001,
    premierVersement: 226_001, verse: 0, verifieeLe: null, acompteDemandeLe: null, acompteLimiteLe: '2027-01-02T12:00:00Z',
    expireLe: '2027-01-03T12:00:00Z', paiementAVerifierLe: null, paiementAVerifierPar: null, paiementDeclareReference: null,
    annulationDemandeeLe: null, delaiJours: 21, attendAppareil: true, datePromise: null, dateLivraison: null,
    peutDemanderAnnulation: false, numeroWave: '771234567', numeroOrangeMoney: null, paiementEnLigne: false,
    lignes: [{ ligneId: 1, sku: 'CLIM-1', nom: 'Split 1,5 CV', quantite: 1, delaiJours: 21, enAttente: true }],
    messageAcompte: 'Bonne nouvelle : versez l’acompte',
    ...champs,
  };
}

describe('SurCommandeCommande (fiche de la commande)', () => {
  async function afficher(reponse: Promise<unknown>): Promise<HTMLElement> {
    TestBed.configureTestingModule({
      imports: [SurCommandeCommande],
      providers: [{ provide: ApiAdminService, useValue: { get: vi.fn(() => reponse), post: vi.fn() } }],
    });
    const fixture = TestBed.createComponent(SurCommandeCommande);
    fixture.componentRef.setInput('numero', 'CMD-1');
    fixture.componentRef.setInput('telephone', '+221 77 000 00 01');
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  it('acompte demandé : lien WhatsApp avec le message prêt et « Paiement à vérifier »', async () => {
    const element = await afficher(Promise.resolve(etat()));
    const lien = [...element.querySelectorAll('a')].find((a) => a.textContent!.includes('WhatsApp'))!;
    expect(lien.getAttribute('href')).toBe(`https://wa.me/221770000001?text=${encodeURIComponent('Bonne nouvelle : versez l’acompte')}`);
    expect(element.textContent).toContain('Paiement à vérifier');
  });

  it('commande ordinaire (404) : rien n’est affiché', async () => {
    const element = await afficher(Promise.reject(new HttpErrorResponse({ status: 404 })));
    expect(element.textContent!.trim()).toBe('');
  });
});
