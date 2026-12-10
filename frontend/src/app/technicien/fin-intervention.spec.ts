import { TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';

import { FinIntervention, FinSaisie } from './fin-intervention';
import { Intervention } from './modeles-technicien';

const INTERVENTION = { id: 1, aEncaisser: 120_000 } as Intervention;

async function monter(marchands = { wave: null as string | null, orangeMoney: null as string | null }) {
  const rendu = TestBed.createComponent(FinIntervention);
  rendu.componentRef.setInput('intervention', INTERVENTION);
  rendu.componentRef.setInput('catalogue', [{ id: 4, nom: 'Mètre de liaison', unite: 'mètre', prix: 5_000 }]);
  rendu.componentRef.setInput('marchands', marchands);
  const saisies: FinSaisie[] = [];
  rendu.componentInstance.termine.subscribe((s) => saisies.push(s));
  await rendu.whenStable();
  const element = rendu.nativeElement as HTMLElement;
  const saisir = async (selecteur: string, valeur: string) => {
    const champ = element.querySelector<HTMLInputElement>(selecteur)!;
    champ.value = valeur;
    champ.dispatchEvent(new Event('input'));
    await rendu.whenStable();
  };
  const valider = async () => {
    element.querySelector('form')!.dispatchEvent(new Event('submit'));
    await rendu.whenStable();
  };
  const cocher = async () => {
    element.querySelector<HTMLInputElement>('input[name=atteste]')!.click();
    await rendu.whenStable();
  };
  return { element, saisies, saisir, valider, cocher };
}

describe('Fin d’intervention', () => {
  it('exige le nom et l’attestation, puis propose les montants dus', async () => {
    const { element, saisies, saisir, valider, cocher } = await monter();
    await saisir('.tec-quantite input', '2');
    await valider();
    expect(saisies).toHaveLength(0);
    expect(element.textContent).toContain('Le client doit saisir son nom');

    await saisir('input[name=signataire]', 'Awa Diop');
    await valider();
    expect(element.textContent).toContain('cocher l’attestation');

    await cocher();
    await valider();
    expect(saisies[0]).toMatchObject({ type: 'TERMINER', atteste: true, signataire: 'Awa Diop', montantCommande: 120_000,
      montantSupplements: 10_000, moyen: 'ESPECES', supplements: [{ supplementId: 4, quantite: 2 }] });
    expect(saisies[0].motifEcart).toBeUndefined();
  });

  it('ne propose que les numéros marchands de la boutique', async () => {
    const sans = await monter();
    expect(sans.element.querySelectorAll('select[name=moyen] option')).toHaveLength(1);

    TestBed.resetTestingModule();
    const { element } = await monter({ wave: '77 000 11 22', orangeMoney: null });
    const liste = element.querySelector<HTMLSelectElement>('select[name=moyen]')!;
    expect(Array.from(liste.options, (o) => o.textContent?.trim())).toEqual(['Espèces', 'Wave']);
    liste.value = liste.options[1].value;
    liste.dispatchEvent(new Event('change'));
    await new Promise((suite) => setTimeout(suite));
    expect(element.textContent).toContain('numéro de la boutique : 77 000 11 22');
  });

  it('exige un motif quand il manque de l’argent', async () => {
    const { element, saisies, saisir, valider, cocher } = await monter();
    await saisir('input[name=montantCommande]', '100000');
    await saisir('input[name=signataire]', 'Awa Diop');
    await cocher();
    await valider();
    expect(saisies).toHaveLength(0);
    expect(element.textContent).toContain('pourquoi il manque');
  });
});
