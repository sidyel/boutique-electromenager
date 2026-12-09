import { TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';

import { ApiAdminService } from '../noyau/api-admin.service';
import { DetailCommande, ResultatRetour, corpsRetour } from './modeles-commande';
import { RetourClient, resumeRetour } from './retour-client';

describe('corpsRetour', () => {
  it('n’envoie que les lignes dont la quantité est positive et la remise en stock choisie', () => {
    expect(corpsRetour('  Moteur défectueux ', { 1: 2, 2: 0 }, true)).toEqual({
      motif: 'Moteur défectueux',
      lignes: [{ rang: 1, quantite: 2 }],
      remettreEnStock: true,
    });
  });
  it('« tout rendre » demande l’avoir total, sans liste de lignes', () => {
    expect(corpsRetour('Retour', {}, false, true)).toEqual({ motif: 'Retour', total: true, remettreEnStock: false });
  });
  it('une régularisation d’écart n’envoie jamais de remise en stock', () => {
    expect('remettreEnStock' in corpsRetour('Geste', { 2: 1 }, null)).toBe(false);
  });
});

describe('resumeRetour', () => {
  const base: ResultatRetour = {
    avoir: { numero: 'AV-2026-000001', totalTtc: 22000 },
    remisEnStock: true,
    argentARendre: 22000,
    remboursement: 'PAIEMENT_A_REMBOURSER',
    paiementId: 5,
    ecartRestant: 0,
  };
  it('dit où trouver le paiement à rembourser', () => {
    const t = resumeRetour(base);
    expect(t).toContain('AV-2026-000001');
    expect(t).toContain('Articles remis en stock.');
    expect(t).toContain('22000 FCFA à rembourser');
  });
  it('un paiement encaissé à la livraison se rend en main propre', () => {
    const t = resumeRetour({ ...base, remisEnStock: false, remboursement: 'A_REMETTRE_AU_CLIENT', paiementId: null });
    expect(t).toContain('Aucun article remis en stock.');
    expect(t).toContain('à remettre au client');
  });
});

const detail = (): DetailCommande =>
  ({
    numero: 'CMD-1',
    statut: 'LIVREE',
    ecart: { montant: 2000, regulariseLe: null, perteMontant: null, perteMotif: null, perteLe: null },
    facture: {
      numero: 'FAC-1',
      totalTtc: 12000,
      lignes: [
        { rang: 1, type: 'ARTICLE', designation: 'Sacoche', sku: 'SAC', quantite: 2, deja: 0, restante: 2, prixUnitaireTtc: 5000, totalTtc: 10000 },
        { rang: 2, type: 'LIVRAISON', designation: 'Livraison', sku: null, quantite: 1, deja: 1, restante: 0, prixUnitaireTtc: 2000, totalTtc: 2000 },
      ],
    },
  }) as unknown as DetailCommande;

class ApiFausse {
  appels: { url: string; corps: unknown }[] = [];
  reauthentificationOuverte = () => false;
  async post(url: string, corps: unknown) {
    this.appels.push({ url, corps });
    return url.endsWith('/ecart/avoir')
      ? { numero: 'CMD-1', ecartRestant: 0, regularise: true, avoir: { numero: 'AV-1', totalTtc: 2000 }, surplusARendre: 0 }
      : {
          avoir: { numero: 'AV-1', totalTtc: 10000 },
          remisEnStock: true,
          argentARendre: 10000,
          remboursement: 'PAIEMENT_A_REMBOURSER',
          paiementId: 3,
          ecartRestant: 0,
        };
  }
}

describe('RetourClient', () => {
  async function ouvrir(api: ApiFausse, mode: 'retour' | 'ecart' = 'retour') {
    TestBed.configureTestingModule({ providers: [{ provide: ApiAdminService, useValue: api }] });
    const fixture = TestBed.createComponent(RetourClient);
    fixture.componentRef.setInput('detail', detail());
    fixture.componentRef.setInput('mode', mode);
    fixture.detectChanges();
    await fixture.whenStable(); // ngModel s'enregistre de façon asynchrone dans le formulaire
    fixture.detectChanges();
    return fixture;
  }
  const racine = (f: { nativeElement: unknown }) => f.nativeElement as HTMLElement;
  const saisirMotif = async (f: Awaited<ReturnType<typeof ouvrir>>, texte: string) => {
    const motif = racine(f).querySelector<HTMLTextAreaElement>('textarea[name="motif"]')!;
    motif.value = texte;
    motif.dispatchEvent(new Event('input'));
    await f.whenStable();
    f.detectChanges();
  };

  it('ne propose que les lignes qu’il reste à créditer et la case de remise en stock est cochée par défaut', async () => {
    const f = await ouvrir(new ApiFausse());
    await f.whenStable();
    f.detectChanges();
    expect(racine(f).textContent).toContain('Sacoche');
    expect(racine(f).textContent).not.toContain('Frais de livraison');
    expect(racine(f).querySelector<HTMLInputElement>('input[name="stock"]')!.checked).toBe(true);
  });

  it('le bouton reste inactif tant qu’il n’y a ni quantité ni motif', async () => {
    const f = await ouvrir(new ApiFausse());
    const valider = () => Array.from(racine(f).querySelectorAll('button')).find((b) => b.textContent?.includes('Valider le retour'))!;
    expect(valider().disabled).toBe(true);
    racine(f).querySelector<HTMLButtonElement>('button[aria-label^="Ajouter"]')!.click();
    f.detectChanges();
    expect(valider().disabled).toBe(true);
    await saisirMotif(f, 'Ne convient pas');
    expect(valider().disabled).toBe(false);
  });

  it('envoie les lignes choisies avec la remise en stock et annonce le résultat', async () => {
    const api = new ApiFausse();
    const f = await ouvrir(api);
    const plus = racine(f).querySelector<HTMLButtonElement>('button[aria-label^="Ajouter"]')!;
    plus.click();
    f.detectChanges();
    plus.click();
    f.detectChanges();
    plus.click(); // plafonné à la quantité restante (2)
    f.detectChanges();
    await saisirMotif(f, 'Moteur défectueux');

    let message = '';
    f.componentInstance.termine.subscribe((m) => (message = m));
    Array.from(racine(f).querySelectorAll('button')).find((b) => b.textContent?.includes('Valider le retour'))!.click();
    await f.whenStable();

    expect(api.appels).toEqual([
      { url: '/api/admin/commandes/CMD-1/retour-client', corps: { motif: 'Moteur défectueux', lignes: [{ rang: 1, quantite: 2 }], remettreEnStock: true } },
    ]);
    expect(message).toContain('AV-1');
  });

  it('en mode écart, l’avoir part vers la régularisation, sans remise en stock', async () => {
    const api = new ApiFausse();
    const f = await ouvrir(api, 'ecart');
    expect(racine(f).querySelector('input[name="stock"]')).toBeNull();
    racine(f).querySelector<HTMLButtonElement>('button[aria-label^="Ajouter"]')!.click();
    f.detectChanges();
    await saisirMotif(f, 'Geste commercial');
    Array.from(racine(f).querySelectorAll('button')).find((b) => b.textContent?.includes("Émettre l'avoir"))!.click();
    await f.whenStable();
    expect(api.appels[0].url).toBe('/api/admin/commandes/CMD-1/ecart/avoir');
    expect(api.appels[0].corps).toEqual({ motif: 'Geste commercial', lignes: [{ rang: 1, quantite: 1 }] });
  });
});
