import { TestBed } from '@angular/core/testing';
import { vi } from 'vitest';

import { CommandeService, SuiviSurCommande } from '../../../noyau/commande/commande.service';
import { BlocSurCommande } from './bloc-sur-commande';

function etat(champs: Partial<SuiviSurCommande> = {}): SuiviSurCommande {
  return {
    etape: 'A_VERIFIER', paiementComplet: false, premierVersement: 226_001, acompteLimiteLe: null, delaiJours: 21,
    paiementDeclare: false, attendAppareil: true, datePromise: null, peutDemanderAnnulation: false,
    annulationDemandee: false, numeroWave: '771234567', numeroOrangeMoney: null, paiementEnLigne: false,
    lienVersements: null, ...champs,
  };
}

describe('BlocSurCommande (page de suivi)', () => {
  const service = { declarerPaiement: vi.fn(async () => undefined), demanderAnnulation: vi.fn(async () => undefined) };

  async function afficher(e: SuiviSurCommande, statut = 'EN_ATTENTE_PAIEMENT'): Promise<HTMLElement> {
    TestBed.configureTestingModule({ imports: [BlocSurCommande], providers: [{ provide: CommandeService, useValue: service }] });
    const fixture = TestBed.createComponent(BlocSurCommande);
    fixture.componentRef.setInput('etat', e);
    fixture.componentRef.setInput('statut', statut);
    fixture.componentRef.setInput('numero', 'CMD-2026-000042');
    fixture.componentRef.setInput('jeton', 'j'.repeat(43));
    fixture.detectChanges();
    await fixture.whenStable();
    return fixture.nativeElement as HTMLElement;
  }

  beforeEach(() => vi.clearAllMocks());

  it('à vérifier : rien à payer, avec le montant qui sera demandé', async () => {
    const texte = (await afficher(etat())).textContent!.replace(/\s+/g, ' ');
    expect(texte).toContain('Rien à payer pour le moment.');
    expect(texte).toContain('226');
    expect(texte).not.toContain('J’ai payé');
  });

  it('acompte demandé : moyens de paiement, puis « J’ai payé » avec la référence', async () => {
    const element = await afficher(etat({ etape: 'ACOMPTE_DEMANDE', acompteLimiteLe: '2027-01-02T12:00:00Z' }));
    const texte = element.textContent!.replace(/\s+/g, ' ');
    expect(texte).toContain('Acompte à verser');
    expect(texte).toContain('Wave au 771234567');
    expect(texte).toContain('CMD-2026-000042 en référence');
    const champ = element.querySelector<HTMLInputElement>('#reference-paiement')!;
    champ.value = 'WAVE-9';
    champ.dispatchEvent(new Event('input'));
    element.querySelector<HTMLFormElement>('form')!.dispatchEvent(new Event('submit'));
    await new Promise((r) => setTimeout(r));
    expect(service.declarerPaiement).toHaveBeenCalledWith('j'.repeat(43), 'WAVE-9');
  });

  it('après un report : propose l’annulation avec remboursement', async () => {
    const element = await afficher(etat({ etape: 'ACOMPTE_RECU', peutDemanderAnnulation: true }), 'CONFIRMEE');
    const bouton = [...element.querySelectorAll('button')].find((b) => b.textContent!.includes('Demander l’annulation'))!;
    bouton.click();
    await new Promise((r) => setTimeout(r));
    expect(service.demanderAnnulation).toHaveBeenCalled();
  });
});
