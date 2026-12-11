import { PLATFORM_ID, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Router, Routes, provideRouter } from '@angular/router';

import { ParametresPublics } from '../api/modeles';
import { ConsentementService } from '../consentement/consentement.service';
import { ParametresSiteService } from '../donnees/parametres-site.service';
import { FenetreRegies } from './regies';
import { ArticleSuivi, SuiviService } from './suivi.service';

const fenetre = window as unknown as FenetreRegies;

const ARTICLE: ArticleSuivi = {
  sku: 'HAIER-A15-16-512',
  nom: 'HAIER KGN A15',
  marque: 'HAIER',
  categorie: 'Splits muraux',
  variante: '16 L / 512 L',
  prix: 650_000,
  quantite: 2,
};

function nettoyer(): void {
  delete fenetre.dataLayer;
  delete fenetre.gtag;
  delete fenetre.fbq;
  delete fenetre._fbq;
  document.cookie = 'em_consentement=; Max-Age=0; Path=/';
  document.querySelectorAll('script[src*="googletagmanager"], script[src*="fbevents"]').forEach((s) => s.remove());
}

async function demarrer(
  suivi: ParametresPublics['suivi'] = { idGoogleTagManager: 'GTM-ABC123', idPixelMeta: '1234567890123' },
  routes: Routes = [],
): Promise<SuiviService> {
  TestBed.resetTestingModule();
  TestBed.configureTestingModule({
    providers: [
      { provide: PLATFORM_ID, useValue: 'browser' },
      provideRouter(routes),
      { provide: ParametresSiteService, useValue: { parametres: signal({ suivi } as ParametresPublics) } },
    ],
  });
  const service = TestBed.inject(SuiviService);
  // Les identifiants sont lus après le load, pendant l'inactivité du navigateur
  await new Promise((resolve) => setTimeout(resolve, 600));
  TestBed.tick();
  return service;
}

/** Événements (objets avec `event`) poussés dans `dataLayer`, sans les commandes gtag. */
function evenements(): Record<string, unknown>[] {
  return (fenetre.dataLayer ?? []).filter((e): e is Record<string, unknown> => !!e && typeof (e as { event?: unknown }).event === 'string' && !('0' in (e as object)));
}

function dernier(nom: string): Record<string, unknown> {
  return evenements().filter((e) => e['event'] === nom).at(-1)!;
}

function fbq(): unknown[][] {
  return ((fenetre.fbq?.queue ?? []) as ArrayLike<unknown>[]).map((a) => Array.from(a));
}

function accorderPublicite(): void {
  document.cookie = `em_consentement=v1.a1.p1.${Math.floor(Date.now() / 1000)}; Path=/`;
}

const scriptPixel = (): Element | null => document.querySelector('script[src*="fbevents"]');
const scriptGtm = (): Element | null => document.querySelector('script[src*="googletagmanager.com/gtm.js"]');
const pistes = (): unknown[] => fbq().filter((c) => c[0] === 'track').map((c) => c[1]);

describe('SuiviService : pixel Meta seulement avec le consentement publicitaire', () => {
  beforeEach(nettoyer);
  afterEach(nettoyer);

  /** Applique un choix du bandeau puis laisse les effets s'exécuter. */
  function choisir(action: (c: ConsentementService) => void): void {
    action(TestBed.inject(ConsentementService));
    TestBed.tick();
  }

  it('sans choix : ni file fbq, ni script, ni événement pour Meta ; GTM chargé', async () => {
    const suivi = await demarrer();
    suivi.rechercher('r32');

    expect(fenetre.fbq).toBeUndefined();
    expect(scriptPixel()).toBeNull();
    expect(scriptGtm()).not.toBeNull();
    expect(evenements().some((e) => e['event'] === 'search')).toBe(true);
  });

  it('refus (ou audience seule) : Meta n\u2019est jamais contacté', async () => {
    const suivi = await demarrer();
    choisir((c) => c.toutRefuser());
    choisir((c) => c.enregistrer({ audience: true, publicite: false }));
    suivi.rechercher('r32');

    expect(fenetre.fbq).toBeUndefined();
    expect(scriptPixel()).toBeNull();
    expect(scriptGtm()).not.toBeNull();
  });

  it('acceptation : init puis script ; les événements d\u2019avant l\u2019accord ne sont pas rejoués', async () => {
    const suivi = await demarrer();
    suivi.rechercher('avant');
    choisir((c) => c.toutAccepter());
    suivi.rechercher('apres');

    expect(fbq()[0]).toEqual(['init', '1234567890123']);
    expect(scriptPixel()).not.toBeNull();
    expect(fbq().filter((c) => c[1] === 'Search').map((c) => c[2])).toEqual([{ search_string: 'apres' }]);
  });

  it('retrait : consentement révoqué et plus aucun événement envoyé au pixel ; nouvel accord : reprise', async () => {
    accorderPublicite();
    const suivi = await demarrer();
    suivi.rechercher('un');
    choisir((c) => c.toutRefuser());
    const nombre = pistes().length;
    suivi.rechercher('deux');
    suivi.ajouterAuPanier('SKU', 1000, 1);

    expect(fbq().at(-1)).toEqual(['consent', 'revoke']);
    expect(pistes().length).toBe(nombre);

    choisir((c) => c.toutAccepter());
    suivi.rechercher('trois');
    expect(fbq().some((c) => c[0] === 'consent' && c[1] === 'grant')).toBe(true);
    expect(pistes().length).toBe(nombre + 1);
    expect(fbq().filter((c) => c[0] === 'init').length).toBe(1);
  });

  it('accord donné pendant la visite : un seul PageView pour la page affichée', async () => {
    await demarrer(undefined, [{ path: 'boutique', children: [] }]);
    await TestBed.inject(Router).navigateByUrl('/boutique');
    await new Promise((resolve) => setTimeout(resolve, 450));
    choisir((c) => c.toutAccepter());
    await new Promise((resolve) => setTimeout(resolve, 450));

    expect(pistes().filter((p) => p === 'PageView').length).toBe(1);
  });
});

describe('SuiviService : événements e-commerce', () => {
  beforeEach(() => {
    nettoyer();
    accorderPublicite();
  });
  afterEach(nettoyer);

  it('add_to_cart : devise XOF, item_id = SKU, event_id, et ecommerce vidé avant', async () => {
    const suivi = await demarrer();
    suivi.ajouterAuPanier(ARTICLE.sku, ARTICLE.prix, 2, { nom: ARTICLE.nom, marque: 'HAIER', categorie: 'Splits muraux' });

    const donnees = (fenetre.dataLayer ?? []) as Record<string, unknown>[];
    const position = donnees.findIndex((e) => e['event'] === 'add_to_cart');
    expect(donnees[position - 1]).toEqual({ ecommerce: null });
    const evenement = donnees[position];
    expect(evenement['event_id']).toMatch(/.{8,}/);
    expect(evenement['ecommerce']).toEqual({
      currency: 'XOF',
      value: 1_300_000,
      items: [{ item_id: ARTICLE.sku, item_name: 'HAIER KGN A15', item_brand: 'HAIER', item_category: 'Splits muraux', price: 650_000, quantity: 2 }],
    });
  });

  it('le pixel Meta reçoit le même identifiant d\'événement et content_ids = SKU', async () => {
    const suivi = await demarrer();
    suivi.ajouterAuPanier(ARTICLE.sku, ARTICLE.prix, 1);

    const idDataLayer = dernier('add_to_cart')['event_id'];
    const ajout = fbq().find((c) => c[0] === 'track' && c[1] === 'AddToCart')!;
    expect((ajout[3] as { eventID: string }).eventID).toBe(idDataLayer);
    expect(ajout[2]).toMatchObject({ content_ids: [ARTICLE.sku], content_type: 'product', value: 650_000, currency: 'XOF' });
  });

  it('init du pixel avant tout track', async () => {
    const suivi = await demarrer();
    suivi.rechercher('r32');
    const ordres = fbq().map((c) => c[0]);
    expect(ordres.indexOf('init')).toBeLessThan(ordres.indexOf('track'));
    expect(fbq().find((c) => c[0] === 'init')![1]).toBe('1234567890123');
  });

  it('demande de devis : Lead avec l’identifiant « devis-{référence} », celui qu’envoie aussi le serveur', async () => {
    const suivi = await demarrer();
    suivi.demanderDevis('D26-ABC234');

    const lead = fbq().filter((c) => c[0] === 'track' && c[1] === 'Lead');
    expect(lead.length).toBe(1);
    expect((lead[0][3] as { eventID: string }).eventID).toBe('devis-D26-ABC234');
  });

  it('purchase : transaction_id = numéro, event_id = achat-{numero}, valeur et livraison', async () => {
    const suivi = await demarrer();
    suivi.achat('CMD-2026-000042', [ARTICLE], 1_305_000, 'achat-CMD-2026-000042', { frais: 5_000, codePromo: 'BIENVENUE' });

    const evenement = dernier('purchase');
    expect(evenement['event_id']).toBe('achat-CMD-2026-000042');
    expect(evenement['ecommerce']).toMatchObject({
      transaction_id: 'CMD-2026-000042',
      currency: 'XOF',
      value: 1_305_000,
      shipping: 5_000,
      coupon: 'BIENVENUE',
    });
    const achat = fbq().find((c) => c[0] === 'track' && c[1] === 'Purchase')!;
    expect((achat[3] as { eventID: string }).eventID).toBe('achat-CMD-2026-000042');
    expect(evenement['user_data']).toBeUndefined();
  });

  it('purchase : les empreintes du serveur deviennent user_data, sans donnée en clair', async () => {
    const suivi = await demarrer();
    suivi.achat('CMD-1', [ARTICLE], 1_300_000, 'achat-CMD-1', {
      utilisateur: { emailHache: 'aa', telephoneHache: 'bb', prenomHache: 'cc', nomHache: 'dd', pays: 'SN' },
    });

    expect(dernier('purchase')['user_data']).toEqual({
      sha256_email_address: 'aa',
      sha256_phone_number: 'bb',
      address: { sha256_first_name: 'cc', sha256_last_name: 'dd', country: 'SN' },
    });
  });

  it('commande à la livraison : « commande_livraison », jamais un purchase ni un Purchase Meta', async () => {
    const suivi = await demarrer();
    suivi.commandeLivraison('CMD-9', [ARTICLE], 1_300_000);

    expect(evenements().some((e) => e['event'] === 'purchase')).toBe(false);
    expect(dernier('commande_livraison')['event_id']).toBe('commande-livraison-CMD-9');
    expect(fbq().some((c) => c[0] === 'track' && c[1] === 'Purchase')).toBe(false);
  });

  it('sans identifiant valide, rien n\'est préparé pour Meta et GTM', async () => {
    const suivi = await demarrer({ idGoogleTagManager: 'pas un id', idPixelMeta: 'x"><script>' });
    suivi.rechercher('r32');

    expect(fbq().some((c) => c[0] === 'init' || c[0] === 'track')).toBe(false);
    expect(evenements().some((e) => e['event'] === 'gtm.js')).toBe(false);
  });

  it("GTM et pixel : démarrage poussé avec l'identifiant, scripts ajoutés seulement après l'inactivité", async () => {
    await demarrer();
    expect(evenements().some((e) => e['event'] === 'gtm.js')).toBe(true);
    expect(document.querySelector('script[src*="googletagmanager.com/gtm.js?id=GTM-ABC123"]')).not.toBeNull();
    expect(document.querySelector('script[src*="fbevents.js"]')).not.toBeNull();
  });

  it("aucun script des régies tant que le navigateur n'est pas inactif", () => {
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      providers: [
        { provide: PLATFORM_ID, useValue: 'browser' },
        { provide: ParametresSiteService, useValue: { parametres: signal({ suivi: { idGoogleTagManager: 'GTM-ABC123', idPixelMeta: '1234567890123' } } as ParametresPublics) } },
      ],
    });
    TestBed.inject(SuiviService);
    TestBed.tick();
    expect(document.querySelector('script[src*="googletagmanager"]')).toBeNull();
    expect(document.querySelector('script[src*="fbevents"]')).toBeNull();
  });

  it('retirer du panier : remove_from_cart avec la quantité retirée', async () => {
    const suivi = await demarrer();
    suivi.retirerDuPanier({ ...ARTICLE, quantite: 1 });

    expect((dernier('remove_from_cart')['ecommerce'] as { value: number }).value).toBe(650_000);
  });

  it('inscription : sign_up et CompleteRegistration partagent le même event_id', async () => {
    const suivi = await demarrer();
    suivi.inscrire();

    const id = dernier('sign_up')['event_id'];
    expect((fbq().find((c) => c[1] === 'CompleteRegistration')![3] as { eventID: string }).eventID).toBe(id);
  });
});

describe('SuiviService : devise de secours', () => {
  beforeEach(nettoyer);
  afterEach(nettoyer);

  it('envoie à Meta et à Google les montants en euros, y compris les événements poussés avant la lecture du réglage', async () => {
    accorderPublicite();
    TestBed.resetTestingModule();
    const parametres = signal<ParametresPublics | undefined>(undefined);
    TestBed.configureTestingModule({
      providers: [
        { provide: PLATFORM_ID, useValue: 'browser' },
        provideRouter([]),
        { provide: ParametresSiteService, useValue: { parametres } },
      ],
    });
    const suivi = TestBed.inject(SuiviService);
    TestBed.tick();
    suivi.commencerCommande([ARTICLE], 1_300_000);
    parametres.set({
      suivi: { idGoogleTagManager: 'GTM-ABC123', idPixelMeta: '1234567890123', deviseMeta: 'EUR', deviseGoogle: 'EUR' },
    } as ParametresPublics);
    await new Promise((resolve) => setTimeout(resolve, 600));
    TestBed.tick();
    suivi.voirPanier([ARTICLE], 1_300_000);

    for (const nom of ['begin_checkout', 'view_cart']) {
      const ecommerce = dernier(nom)['ecommerce'] as { currency: string; value: number; items: { price: number }[] };
      expect(ecommerce.currency).toBe('EUR');
      expect(ecommerce.value).toBe(1981.84);
      expect(ecommerce.items[0].price).toBe(990.92);
    }
    const meta = fbq().find((c) => c[1] === 'InitiateCheckout')![2] as { currency: string; value: number };
    expect(meta).toMatchObject({ currency: 'EUR', value: 1981.84 });
  });
});

