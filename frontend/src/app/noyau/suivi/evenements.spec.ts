import { PLATFORM_ID, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';

import { ParametresPublics } from '../api/modeles';
import { ParametresSiteService } from '../donnees/parametres-site.service';
import { FenetreRegies } from './regies';
import { ArticleSuivi, SuiviService } from './suivi.service';

const fenetre = window as unknown as FenetreRegies;

const ARTICLE: ArticleSuivi = {
  sku: 'ASUS-A15-16-512',
  nom: 'ASUS TUF A15',
  marque: 'ASUS',
  categorie: 'PC portables',
  variante: '16 Go / 512 Go',
  prix: 650_000,
  quantite: 2,
};

function nettoyer(): void {
  delete fenetre.dataLayer;
  delete fenetre.gtag;
  delete fenetre.fbq;
  delete fenetre._fbq;
  document.cookie = 'bi_consentement=; Max-Age=0; Path=/';
  document.querySelectorAll('script[src*="googletagmanager"], script[src*="fbevents"]').forEach((s) => s.remove());
}

async function demarrer(suivi: ParametresPublics['suivi'] = { idGoogleTagManager: 'GTM-ABC123', idPixelMeta: '1234567890123' }): Promise<SuiviService> {
  TestBed.resetTestingModule();
  TestBed.configureTestingModule({
    providers: [
      { provide: PLATFORM_ID, useValue: 'browser' },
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

describe('SuiviService : événements e-commerce', () => {
  beforeEach(nettoyer);
  afterEach(nettoyer);

  it('add_to_cart : devise XOF, item_id = SKU, event_id, et ecommerce vidé avant', async () => {
    const suivi = await demarrer();
    suivi.ajouterAuPanier(ARTICLE.sku, ARTICLE.prix, 2, { nom: ARTICLE.nom, marque: 'ASUS', categorie: 'PC portables' });

    const donnees = (fenetre.dataLayer ?? []) as Record<string, unknown>[];
    const position = donnees.findIndex((e) => e['event'] === 'add_to_cart');
    expect(donnees[position - 1]).toEqual({ ecommerce: null });
    const evenement = donnees[position];
    expect(evenement['event_id']).toMatch(/.{8,}/);
    expect(evenement['ecommerce']).toEqual({
      currency: 'XOF',
      value: 1_300_000,
      items: [{ item_id: ARTICLE.sku, item_name: 'ASUS TUF A15', item_brand: 'ASUS', item_category: 'PC portables', price: 650_000, quantity: 2 }],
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
    suivi.rechercher('ssd');
    const ordres = fbq().map((c) => c[0]);
    expect(ordres.indexOf('init')).toBeLessThan(ordres.indexOf('track'));
    expect(fbq().find((c) => c[0] === 'init')![1]).toBe('1234567890123');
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
    suivi.rechercher('ssd');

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
