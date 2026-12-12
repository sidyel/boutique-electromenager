import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { beforeEach, describe, expect, it } from 'vitest';

import { DevisClient } from '../../noyau/devis/modeles-devis';
import { PageMonDevis } from './page-mon-devis';

const DEVIS: DevisClient = {
  numero: 'DEV-2026-000001',
  objet: 'Chambre froide',
  nom: 'Awa Diop',
  statut: 'ENVOYE',
  remplace: false,
  lignes: [],
  remise: 0,
  total: 1_200_000,
  acomptePourcent: 50,
  acompte: 600_000,
  valableJusqua: '2027-01-10',
  conditions: null,
  peutRepondre: true,
  signataire: null,
  commandeNumero: null,
};

async function monter(devis: DevisClient = DEVIS) {
  TestBed.configureTestingModule({ providers: [provideRouter([]), provideHttpClient(), provideHttpClientTesting()] });
  const rendu = TestBed.createComponent(PageMonDevis);
  rendu.componentRef.setInput('jeton', '1.signature');
  const http = TestBed.inject(HttpTestingController);
  // La lecture part après le premier rendu ; whenStable attendrait sa réponse
  TestBed.tick();
  http.expectOne('/api/mon-devis/1.signature').flush(devis);
  // Les réglages du site (SEO, consentement) ne comptent pas ici : sans réponse, la page ne serait jamais stable
  http.match(() => true).forEach((r) => r.flush(null));
  await rendu.whenStable();
  const element = rendu.nativeElement as HTMLElement;
  const valider = async () => {
    element.querySelector('form')!.dispatchEvent(new Event('submit'));
    await rendu.whenStable();
  };
  return { element, http, rendu, valider };
}

// Les cookies du navigateur de test survivent d'un fichier à l'autre dans un même processus : un cookie
// d'attribution posé ailleurs ferait partir des identifiants dans la requête (tests indépendants de l'ordre).
beforeEach(() => {
  for (const cookie of document.cookie.split('; ').filter(Boolean)) {
    document.cookie = `${cookie.split('=')[0]}=; Max-Age=0; Path=/`;
  }
});

describe('Mon devis', () => {
  it('n’envoie l’acceptation qu’avec le nom et la case cochée', async () => {
    const { element, http, rendu, valider } = await monter();

    await valider();
    http.expectNone('/api/mon-devis/1.signature/acceptation');
    expect(element.textContent).toContain('Cochez la case pour accepter le devis.');

    const nom = element.querySelector<HTMLInputElement>('bi-champ input')!;
    nom.value = 'Awa Diop';
    nom.dispatchEvent(new Event('input'));
    element.querySelector<HTMLInputElement>('input[type=checkbox]')!.click();
    await rendu.whenStable();
    element.querySelector('form')!.dispatchEvent(new Event('submit'));

    const requete = http.expectOne('/api/mon-devis/1.signature/acceptation');
    // Sans consentement, aucun identifiant publicitaire ne part
    expect(requete.request.body).toEqual({
      nom: 'Awa Diop',
      accepte: true,
      attribution: null,
    });
  });

  it('ne propose aucune réponse sur une version remplacée', async () => {
    const { element } = await monter({ ...DEVIS, remplace: true, peutRepondre: false });

    expect(element.querySelector('form')).toBeNull();
    expect(element.textContent).toContain('remplacé par une version plus récente');
  });
});
