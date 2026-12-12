import { registerLocaleData } from '@angular/common';
import localeFr from '@angular/common/locales/fr';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, TestRequest, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { SessionService } from '../../noyau/auth/session.service';
import { pomperJusquAuRepos } from '../../test-utils/pomper-jusqu-au-repos';
import { ApiAdminService } from '../noyau/api-admin.service';
import { AvisAdminEcran } from './avis-admin';
import { ClientsAdmin } from './clients-admin';
import { ConversionsAdmin } from './conversions-admin';
import { AvisAdmin, Blocage, DetailSav, FicheClient, LigneClient, LigneSav } from './modeles-relation-client';
import { SavAdmin } from './sav-admin';

registerLocaleData(localeFr);

type Repondeur = (r: TestRequest) => { corps: unknown; statut?: number } | undefined;

async function repos(fixture: ComponentFixture<unknown>, http: HttpTestingController, repondeur: Repondeur, vus: TestRequest[]) {
  await pomperJusquAuRepos({
    fixture,
    repondre: () => {
      const appels = http.match(() => true);
      for (const appel of appels) {
        vus.push(appel);
        const r = repondeur(appel);
        if (r === undefined) throw new Error(`Appel inattendu : ${appel.request.method} ${appel.request.urlWithParams}`);
        appel.flush(r.corps as object, { status: r.statut ?? 200, statusText: 'x' });
      }
      return appels.length;
    },
  });
}

function bouton(el: HTMLElement, texte: string): HTMLButtonElement {
  return [...el.querySelectorAll('button')].find((b) => b.textContent?.trim().startsWith(texte)) as HTMLButtonElement;
}

function saisir(el: HTMLElement, selecteur: string, valeur: string): void {
  const champ = el.querySelector<HTMLInputElement | HTMLTextAreaElement>(selecteur)!;
  champ.value = valeur;
  champ.dispatchEvent(new Event('input'));
}

function preparer(role = 'SERVICE_CLIENT') {
  TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])] });
  const session = TestBed.inject(SessionService) as unknown as { utilisateur: { set?: (v: unknown) => void } };
  session.utilisateur.set?.({ id: 1, role });
}

const page = <T>(elements: T[]) => ({ elements, page: 1, taille: 20, totalElements: elements.length, totalPages: 1 });

// ------------------------------------------------------------------------------------------------ clients

const LIGNE: LigneClient = {
  id: 7, prenom: 'Awa', nom: 'Ndiaye', email: 'awa@exemple.sn', telephone: '+221771234567', dateInscription: '2026-10-01T10:00:00Z',
  actif: true, nombreCommandes: 2, totalCommandes: 250000, consentementMarketing: false, paiementLivraisonBloque: false,
};

function fiche(blocage: Blocage | null = null): FicheClient {
  return {
    id: 7, prenom: 'Awa', nom: 'Ndiaye', email: 'awa@exemple.sn', emailVerifie: true, telephone: '+221771234567',
    dateInscription: '2026-10-01T10:00:00Z', actif: true, consentementMarketing: false, dateConsentement: null, sourceConsentement: null,
    historiqueConsentement: [], nombreCommandes: 2, totalCommandes: 250000,
    commandes: [{ numero: 'CMD-1', statut: 'LIVREE', total: 125000, modePaiement: 'A_LA_LIVRAISON', dateCreation: '2026-10-05T10:00:00Z' }],
    avis: [], sav: [], blocageActif: blocage, historiqueBlocages: blocage ? [blocage] : [],
  };
}

const BLOCAGE: Blocage = {
  id: 4, telephone: '+221771234567', motif: 'Colis refusé deux fois', bloquePar: 'Service client', dateBlocage: '2026-11-01T10:00:00Z',
  leve: false, motifLevee: null, levePar: null, dateLevee: null,
};

describe('ClientsAdmin', () => {
  async function monter(role = 'SERVICE_CLIENT') {
    preparer(role);
    const fixture = TestBed.createComponent(ClientsAdmin);
    const http = TestBed.inject(HttpTestingController);
    const vus: TestRequest[] = [];
    let bloque = false;
    const repondeur: Repondeur = (r) => {
      const { method, url } = r.request;
      if (url.startsWith('/api/parametres')) return { corps: { nomSite: 'Boutique' } };
      if (method === 'GET' && url === '/api/admin/clients') return { corps: page([{ ...LIGNE, paiementLivraisonBloque: bloque }]) };
      if (method === 'GET' && url === '/api/admin/clients/7') return { corps: fiche(bloque ? BLOCAGE : null) };
      if (method === 'POST' && url === '/api/admin/blocages-telephone') {
        bloque = true;
        return { corps: BLOCAGE, statut: 201 };
      }
      if (method === 'POST' && url === '/api/admin/blocages-telephone/4/lever') {
        bloque = false;
        return { corps: { ...BLOCAGE, leve: true } };
      }
      return undefined;
    };
    fixture.detectChanges();
    await repos(fixture, http, repondeur, vus);
    return { fixture, http, vus, repondeur, el: fixture.nativeElement as HTMLElement };
  }

  it('liste les clients et affiche la fiche en lecture seule, sans bouton de modification', async () => {
    const { fixture, http, vus, repondeur, el } = await monter();
    expect(el.querySelector('.ligne__nom')?.textContent).toContain('Awa Ndiaye');
    el.querySelector<HTMLButtonElement>('.ligne')!.click();
    await repos(fixture, http, repondeur, vus);
    expect(el.querySelector('article')?.textContent).toContain('CMD-1');
    expect(bouton(el, 'Modifier')).toBeUndefined();
  });

  it('bloquer exige un motif, puis débloquer exige aussi un motif', async () => {
    const { fixture, http, vus, repondeur, el } = await monter();
    el.querySelector<HTMLButtonElement>('.ligne')!.click();
    await repos(fixture, http, repondeur, vus);
    await fixture.whenStable();
    fixture.detectChanges();
    expect(bouton(el, 'Bloquer le paiement').disabled).toBe(true);
    saisir(el, '[name=motifBlocage]', 'Colis refusé deux fois');
    fixture.detectChanges();
    bouton(el, 'Bloquer le paiement').click();
    await repos(fixture, http, repondeur, vus);
    const envoi = vus.find((r) => r.request.method === 'POST' && r.request.url === '/api/admin/blocages-telephone')!;
    expect(envoi.request.body).toEqual({ telephone: '+221771234567', motif: 'Colis refusé deux fois' });
    expect(el.querySelector('.pastille')?.textContent).toContain('Livraison bloquée');

    await fixture.whenStable();
    fixture.detectChanges();
    expect(bouton(el, 'Débloquer').disabled).toBe(true);
    saisir(el, '[name=motifLevee]', 'Client rappelé');
    fixture.detectChanges();
    bouton(el, 'Débloquer').click();
    await repos(fixture, http, repondeur, vus);
    expect(
      vus.some((r) => r.request.url === '/api/admin/blocages-telephone/4/lever' && (r.request.body as { motif: string }).motif === 'Client rappelé'),
    ).toBe(true);
    expect(el.textContent).toContain('de nouveau payer');
  });

  it('l’export n’est proposé qu’à l’administration', async () => {
    expect(bouton((await monter('SERVICE_CLIENT')).el, 'Exporter')).toBeUndefined();
    TestBed.resetTestingModule();
    expect(bouton((await monter('ADMIN')).el, 'Exporter')).toBeDefined();
  });
});

// ------------------------------------------------------------------------------------------------ avis

function avis(surcharge: Partial<AvisAdmin> = {}): AvisAdmin {
  return {
    id: 11, version: 0, produitId: 1, produitNom: 'Évier 27 pouces', produitSlug: 'evier-27', clientId: 7, signature: 'Awa N.', note: 4,
    titre: 'Très bien', commentaire: 'Livraison rapide', photos: [], achatVerifie: true, statut: 'EN_ATTENTE', motifRejet: null,
    reponseBoutique: null, dateReponse: null, dateCreation: '2026-11-20T10:00:00Z', dateModeration: null, ...surcharge,
  };
}

describe('AvisAdminEcran', () => {
  async function monter() {
    preparer();
    const fixture = TestBed.createComponent(AvisAdminEcran);
    const http = TestBed.inject(HttpTestingController);
    const vus: TestRequest[] = [];
    const repondeur: Repondeur = (r) => {
      const { method, url } = r.request;
      if (url.startsWith('/api/parametres')) return { corps: { nomSite: 'Boutique' } };
      if (method === 'GET' && url === '/api/admin/avis') return { corps: page([avis()]) };
      if (method === 'POST' && url === '/api/admin/avis/11/approuver') return { corps: avis({ statut: 'APPROUVE' }) };
      if (method === 'POST' && url === '/api/admin/avis/11/rejeter') return { corps: avis({ statut: 'REJETE' }) };
      return undefined;
    };
    fixture.detectChanges();
    await repos(fixture, http, repondeur, vus);
    return { fixture, http, vus, repondeur, el: fixture.nativeElement as HTMLElement };
  }

  it('montre la signature publique et demande « À modérer » par défaut', async () => {
    const { vus, el } = await monter();
    expect(vus.find((r) => r.request.url === '/api/admin/avis')!.request.params.get('statut')).toBe('EN_ATTENTE');
    expect(el.textContent).toContain('« Awa N. »');
  });

  it('approuve avec la version lue', async () => {
    const { fixture, http, vus, repondeur, el } = await monter();
    bouton(el, 'Approuver').click();
    await repos(fixture, http, repondeur, vus);
    expect(vus.find((r) => r.request.url.endsWith('/approuver'))!.request.body).toEqual({ version: 0 });
  });

  it('rejeter exige un motif', async () => {
    const { fixture, http, vus, repondeur, el } = await monter();
    bouton(el, 'Rejeter').click();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(bouton(el, 'Rejeter l’avis').disabled).toBe(true);
    saisir(el, '[name=texte]', 'Propos injurieux');
    fixture.detectChanges();
    bouton(el, 'Rejeter l’avis').click();
    await repos(fixture, http, repondeur, vus);
    expect(vus.find((r) => r.request.url.endsWith('/rejeter'))!.request.body).toEqual({ version: 0, motif: 'Propos injurieux' });
  });
});

// ------------------------------------------------------------------------------------------------ SAV

const LIGNE_SAV: LigneSav = {
  id: 5, commandeNumero: 'CMD-9', clientNom: 'Awa Ndiaye', motif: 'DEFECTUEUX', statut: 'OUVERTE', nombreMessages: 1,
  creeeParEquipe: true, dateCreation: '2026-11-25T10:00:00Z', dateModification: '2026-11-25T10:00:00Z',
  objet: 'APPAREIL', payante: false, garantie: null,
};

function detail(surcharge: Partial<DetailSav> = {}): DetailSav {
  return {
    id: 5, version: 1, commandeId: 9, commandeNumero: 'CMD-9', commandeStatut: 'LIVREE', clientId: 7, clientNom: 'Awa Ndiaye',
    clientEmail: 'awa@exemple.sn', clientTelephone: '+221771234567', ligne: null, motif: 'DEFECTUEUX', description: 'Appareil qui clignote',
    photos: [], statut: 'OUVERTE', creeeParEquipe: true,
    messages: [{ id: 1, nomAuteur: 'Service client', deLaBoutique: true, noteInterne: true, contenu: 'Saisie par téléphone', date: '2026-11-25T10:00:00Z' }],
    dateCreation: '2026-11-25T10:00:00Z', dateModification: '2026-11-25T10:00:00Z',
    objet: 'APPAREIL', garantie: null, garantieJusquAu: null, payante: false, montantEstime: 0, motifRefus: null, photosClient: [], passage: null,
    ...surcharge,
  };
}

describe('SavAdmin', () => {
  async function monter() {
    preparer();
    const fixture = TestBed.createComponent(SavAdmin);
    const http = TestBed.inject(HttpTestingController);
    const vus: TestRequest[] = [];
    const repondeur: Repondeur = (r) => {
      const { method, url } = r.request;
      if (url.startsWith('/api/parametres')) return { corps: { nomSite: 'Boutique' } };
      if (method === 'GET' && url === '/api/admin/techniciens') return { corps: { techniciens: [{ id: 3, nom: 'Moussa Fall', actif: true }] } };
      if (method === 'GET' && url === '/api/admin/sav') return { corps: page([LIGNE_SAV]) };
      if (method === 'GET' && url === '/api/admin/sav/5') return { corps: detail() };
      if (method === 'POST' && url === '/api/admin/sav/5/messages') return { corps: detail({ version: 2, statut: 'EN_COURS' }) };
      if (method === 'POST' && url === '/api/admin/sav') return { corps: detail(), statut: 201 };
      if (method === 'PUT' && url === '/api/admin/sav/5/statut') return { corps: detail({ version: 3, statut: 'RESOLUE' }) };
      if (method === 'GET' && url === '/api/admin/sav/commandes') {
        return {
          corps: [
            { id: 9, numero: 'CMD-9', statut: 'LIVREE', nomClient: 'Awa Ndiaye', telephone: '+221771234567', dateCreation: '2026-11-20T10:00:00Z', eligible: true,
              lignes: [{ id: 31, nomProduit: 'Évier 27 pouces', sku: 'ECR-27', quantite: 1 }] },
            { id: 10, numero: 'CMD-10', statut: 'EN_ATTENTE_CONFIRMATION', nomClient: 'Awa Ndiaye', telephone: '+221771234567', dateCreation: '2026-11-21T10:00:00Z', eligible: false, lignes: [] },
          ],
        };
      }
      if (method === 'DELETE' && url.startsWith('/api/admin/sav/5/photos')) return { corps: { url: 'https://exemple.sn/p1.png', total: 0 } };
      return undefined;
    };
    fixture.detectChanges();
    await repos(fixture, http, repondeur, vus);
    return { fixture, http, vus, repondeur, el: fixture.nativeElement as HTMLElement };
  }

  it('exige un motif pour refuser une demande et le transmet', async () => {
    const { fixture, http, vus, repondeur, el } = await monter();
    el.querySelector<HTMLButtonElement>('.ligne')!.click();
    await repos(fixture, http, repondeur, vus);
    const choix = el.querySelector<HTMLSelectElement>('[name=statutDemande]')!;
    choix.value = 'REFUSEE';
    choix.dispatchEvent(new Event('change'));
    await repos(fixture, http, repondeur, vus);
    expect(vus.some((r) => r.request.method === 'PUT')).toBe(false);
    expect(bouton(el, 'Refuser la demande').disabled).toBe(true);
    saisir(el, '[name=motifRefus]', 'Dommage esthétique non couvert');
    fixture.detectChanges();
    bouton(el, 'Refuser la demande').click();
    await repos(fixture, http, repondeur, vus);
    expect(vus.find((r) => r.request.method === 'PUT')!.request.body).toEqual({
      version: 1, statut: 'REFUSEE', motif: 'Dommage esthétique non couvert',
    });
  });

  it('affiche les demandes actives et distingue la note interne dans le fil', async () => {
    const { fixture, http, vus, repondeur, el } = await monter();
    expect(vus.find((r) => r.request.url === '/api/admin/sav')!.request.params.get('statut')).toBe('ACTIVES');
    el.querySelector<HTMLButtonElement>('.ligne')!.click();
    await repos(fixture, http, repondeur, vus);
    expect(el.querySelector('.message--interne')?.textContent).toContain('invisible du client');
  });

  it('répond au client avec la version courante et la case note interne décochée', async () => {
    const { fixture, http, vus, repondeur, el } = await monter();
    el.querySelector<HTMLButtonElement>('.ligne')!.click();
    await repos(fixture, http, repondeur, vus);
    await fixture.whenStable();
    fixture.detectChanges();
    saisir(el, '[name=contenu]', 'Nous prenons en charge le remplacement.');
    fixture.detectChanges();
    bouton(el, 'Répondre au client').click();
    await repos(fixture, http, repondeur, vus);
    expect(vus.find((r) => r.request.url === '/api/admin/sav/5/messages')!.request.body).toEqual({
      version: 1,
      contenu: 'Nous prenons en charge le remplacement.',
      noteInterne: false,
    });
  });

  it('crée une demande en retrouvant la commande par son numéro, sans saisir d’identifiant interne', async () => {
    const { fixture, http, vus, repondeur, el } = await monter();
    bouton(el, 'Saisir une demande').click();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(el.querySelector('[name=commandeId]')).toBeNull();
    saisir(el, '[name=rechercheCommande]', 'CMD-9');
    fixture.detectChanges();
    el.querySelector<HTMLButtonElement>('.recherche-commande button')!.click();
    await repos(fixture, http, repondeur, vus);
    expect(vus.find((r) => r.request.url === '/api/admin/sav/commandes')!.request.params.get('q')).toBe('CMD-9');
    const propositions = [...el.querySelectorAll<HTMLButtonElement>('[aria-label="Commandes trouvées"] button')];
    expect(propositions.map((b) => b.disabled)).toEqual([false, true]);
    expect(el.textContent).toContain('doit être expédiée ou livrée');
    propositions[0].click();
    await fixture.whenStable();
    fixture.detectChanges();
    saisir(el, '[name=description]', 'Appareil qui clignote');
    fixture.detectChanges();
    bouton(el, 'Créer la demande').click();
    await repos(fixture, http, repondeur, vus);
    const envoi = vus.find((r) => r.request.method === 'POST' && r.request.url === '/api/admin/sav')!;
    expect(envoi.request.body).toMatchObject({ commandeId: 9, ligneCommandeId: null, motif: 'DEFECTUEUX', description: 'Appareil qui clignote' });
  });

  it('refuse une recherche de commande trop courte sans appeler le serveur', async () => {
    const { fixture, vus, el } = await monter();
    bouton(el, 'Saisir une demande').click();
    await fixture.whenStable();
    fixture.detectChanges();
    saisir(el, '[name=rechercheCommande]', 'ab');
    fixture.detectChanges();
    el.querySelector<HTMLButtonElement>('.recherche-commande button')!.click();
    fixture.detectChanges();
    expect(vus.some((r) => r.request.url === '/api/admin/sav/commandes')).toBe(false);
    expect(el.textContent).toContain('au moins 3 caractères');
  });

  it('envoie une photo HEIC d’iPhone et affiche sous le champ le message du serveur en cas d’échec', async () => {
    const { fixture, http, vus, repondeur, el } = await monter();
    el.querySelector<HTMLButtonElement>('.ligne')!.click();
    await repos(fixture, http, repondeur, vus);
    const champ = el.querySelector<HTMLInputElement>('input[type=file]')!;
    expect(champ.accept).toContain('image/heic');
    const message = 'Cette photo HEIC n’a pas pu être convertie. Sur l’iPhone : « Le plus compatible ».';
    const refus: Repondeur = (r) =>
      r.request.method === 'POST' && r.request.url === '/api/admin/sav/5/photos'
        ? { corps: { detail: message, code: 'CONVERSION_HEIC_IMPOSSIBLE' }, statut: 422 }
        : repondeur(r);
    Object.defineProperty(champ, 'files', { value: [new File(['x'], 'IMG_0001.HEIC')] });
    champ.dispatchEvent(new Event('change'));
    await repos(fixture, http, refus, vus);
    fixture.detectChanges();
    expect(champ.parentElement!.querySelector('[role=alert]')?.textContent).toContain('Le plus compatible');
  });

  it('retire une photo après confirmation', async () => {
    const { fixture, http, vus, repondeur, el } = await monter();
    vi.stubGlobal('confirm', () => true);
    vi.spyOn(window, 'confirm').mockReturnValue(true);
    el.querySelector<HTMLButtonElement>('.ligne')!.click();
    await repos(fixture, http, repondeur, vus);
    // la fiche simulée n'a pas de photo : on en injecte une en rejouant la lecture avec une photo
    const detailAvecPhoto = detail({ photos: ['https://exemple.sn/p1.png'] });
    const ancien = repondeur;
    const repondeurPhoto: Repondeur = (r) => (r.request.method === 'GET' && r.request.url === '/api/admin/sav/5' ? { corps: detailAvecPhoto } : ancien(r));
    el.querySelectorAll<HTMLButtonElement>('.ligne')[0].click();
    await repos(fixture, http, repondeurPhoto, vus);
    bouton(el, 'Retirer').click();
    await repos(fixture, http, repondeurPhoto, vus);
    const suppression = vus.find((r) => r.request.method === 'DELETE')!;
    expect(suppression.request.urlWithParams).toBe('/api/admin/sav/5/photos?url=https%3A%2F%2Fexemple.sn%2Fp1.png');
  });
});

// ------------------------------------------------------------------------------------------------ conversions

describe('ConversionsAdmin', () => {
  it('affiche le résumé et la liste en lecture seule ; l’export Google Ads demande la période', async () => {
    preparer('ADMIN');
    const fixture = TestBed.createComponent(ConversionsAdmin);
    const http = TestBed.inject(HttpTestingController);
    const vus: TestRequest[] = [];
    const repondeur: Repondeur = (r) => {
      if (r.request.url.startsWith('/api/parametres')) return { corps: { nomSite: 'Boutique' } };
      if (r.request.url === '/api/admin/conversions') {
        return {
          corps: {
            ...page([
              {
                id: 1, commandeNumero: 'CMD-1', plateforme: 'META', evenement: 'Purchase', idEvenement: 'evt-1', statut: 'ECHOUEE',
                nombreTentatives: 3, prochaineTentative: null, reponse: 'Erreur 500', dateCreation: '2026-11-20T10:00:00Z',
                dateModification: '2026-11-20T10:00:00Z',
              },
            ]),
            resume: { enAttente: 1, envoyees: 5, echouees: 2, abandonnees: 0 },
          },
        };
      }
      return undefined;
    };
    fixture.detectChanges();
    await repos(fixture, http, repondeur, vus);
    const el = fixture.nativeElement as HTMLElement;
    expect(el.querySelector('.resume')?.textContent).toContain('5');
    expect(el.textContent).toContain('evt-1');
    // Journal en lecture seule : seuls l'export Google Ads et la pagination ont un bouton
    expect([...el.querySelectorAll('button')].map((b) => b.textContent?.trim())).toEqual(['Télécharger le fichier', 'Précédent', 'Suivant']);

    const telecharger = vi.spyOn(TestBed.inject(ApiAdminService), 'telecharger').mockResolvedValue();
    saisir(el, 'input[name=du]', '2026-11-01');
    saisir(el, 'input[name=au]', '2026-11-30');
    bouton(el, 'Télécharger').closest('form')!.dispatchEvent(new Event('submit'));
    expect(telecharger).toHaveBeenCalledWith(
      '/api/admin/conversions/export-google-ads.csv',
      { du: '2026-11-01', au: '2026-11-30' },
      'conversions-google-ads.csv',
    );
  });
});
