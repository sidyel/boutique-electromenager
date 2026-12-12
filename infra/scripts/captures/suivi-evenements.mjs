// Suivi publicitaire de bout en bout, dans le navigateur, après consentement : chaque événement part UNE SEULE FOIS.
//   fiche produit → view_item ; ajout avec installation → add_to_cart ; ajout d'un pack → add_to_cart (référence du pack) ;
//   tunnel → begin_checkout ; commande à la livraison → commande_livraison (JAMAIS purchase : le vrai achat part du serveur
//   à la livraison) et pas de doublon après rechargement ; demande de devis → generate_lead (devis-…).
// Si le pixel Meta est configuré (PIXEL=1, identifiant fictif dans les paramètres du site), chaque événement a son
// équivalent fbq avec le MÊME identifiant d'événement (dédoublonnage avec l'API Conversions) ; sinon cette partie est ignorée.
// Sans consentement, rien ne part. Les identifiants d'articles sont les références (SKU) des flux.
// Usage : node suivi-evenements.mjs   Variables : BASE (http://localhost:8088), CHROME, PIXEL.
// Demande les données de démonstration (DEMO=1) ; crée deux commandes et une demande de devis.
import { chromium } from 'playwright-core';

const BASE = process.env.BASE ?? 'http://localhost:8088';
const CHROME = process.env.CHROME ?? 'C:/Program Files/Google/Chrome/Application/chrome.exe';
const PRODUIT = 'samsung-split-inverter-windfree';
const PACK = 'pack-climatisation-chambre';
const ZONE = 'Banlieue';
const AVEC_PIXEL = process.env.PIXEL === '1';

let echecs = 0;
const ok = (condition, nom, detail = '') => {
  console.log(`${condition ? 'OK ' : 'KO '} ${nom}${condition || !detail ? '' : ` — ${detail}`}`);
  if (!condition) echecs++;
};

const navigateur = await chromium.launch({ executablePath: CHROME, headless: true });

async function lire(chemin) {
  const contexte = await navigateur.newContext({ ignoreHTTPSErrors: true });
  const reponse = await contexte.request.get(BASE + chemin);
  if (!reponse.ok()) throw new Error(`${chemin} : ${reponse.status()}`);
  const corps = await reponse.json();
  await contexte.close();
  return corps;
}

const produit = await lire(`/api/produits/${PRODUIT}`);
const pack = await lire(`/api/packs/${PACK}`);
const zone = (await lire('/api/livraison/zones')).find((z) => z.nom === ZONE);
const skuProduit = produit.variantes[0].sku;

/** Contexte mobile ; le pixel de Meta n'est jamais chargé (requêtes coupées) : on lit la file de `fbq`. */
async function nouveau() {
  const contexte = await navigateur.newContext({ viewport: { width: 360, height: 740 }, isMobile: true, hasTouch: true, ignoreHTTPSErrors: true });
  await contexte.route(/(facebook\.(net|com)|googletagmanager\.com)/, (r) => r.abort());
  const page = await contexte.newPage();
  page.setDefaultTimeout(30_000);
  return { contexte, page };
}

const evenements = (page) => page.evaluate(() => (window.dataLayer ?? []).filter((e) => e && typeof e === 'object' && e.event && !String(e.event).startsWith('gtm.')));
const appelsMeta = (page) =>
  page.evaluate(() => {
    const file = window.fbq?.queue ?? [];
    return file.map((a) => Array.from(a)).filter((a) => a[0] === 'track').map((a) => ({ nom: a[1], id: a[3]?.eventID }));
  });
const compter = (liste, nom) => liste.filter((e) => e.event === nom);
const sku = (e) => e.ecommerce?.items?.map((i) => i.item_id) ?? [];

async function accepter(page) {
  await page.getByRole('button', { name: /Tout accepter/ }).first().click();
  await page.waitForTimeout(500);
}

/** L'identifiant de l'événement du dataLayer est repris par Meta (pixel configuré seulement). */
async function memeIdentifiantMeta(page, evenement, nomMeta, libelle) {
  if (!AVEC_PIXEL) return;
  const meta = (await appelsMeta(page)).filter((a) => a.nom === nomMeta);
  ok(meta.length === 1, `${libelle} : ${nomMeta} envoyé une seule fois au pixel`, `${meta.length}`);
  ok(meta[0]?.id === evenement.event_id, `${libelle} : même identifiant pour le dataLayer et le pixel`, `${meta[0]?.id} / ${evenement.event_id}`);
}

// ----- 1. Sans consentement : aucun événement n'est envoyé à Meta, le dataLayer ne porte que le consentement -----
{
  const { contexte, page } = await nouveau();
  await page.goto(`${BASE}/produit/${PRODUIT}`, { waitUntil: 'networkidle' });
  const refus = page.getByRole('button', { name: /^(tout )?refuser/i }).first();
  if (await refus.isVisible().catch(() => false)) await refus.click();
  await page.getByRole('button', { name: /Ajouter au panier/ }).first().click();
  await page.waitForTimeout(1500);
  ok((await appelsMeta(page)).length === 0, 'sans consentement : aucun événement du pixel Meta');
  await contexte.close();
}

// ----- 2. Produit avec installation, paiement à la livraison -----
async function parcoursCommande(avecPack) {
  const libelle = avecPack ? 'pack' : 'produit avec installation';
  const { contexte, page } = await nouveau();
  await page.goto(`${BASE}/${avecPack ? 'pack' : 'produit'}/${avecPack ? PACK : PRODUIT}`, { waitUntil: 'networkidle' });
  await accepter(page);
  await page.waitForTimeout(800);
  let liste = await evenements(page);
  const vue = compter(liste, 'view_item');
  ok(vue.length === 1, `${libelle} : view_item une seule fois`, `${vue.length}`);
  ok(sku(vue[0] ?? {}).join() === (avecPack ? pack.sku : skuProduit), `${libelle} : item_id = référence des flux`, sku(vue[0] ?? {}).join());
  if (vue[0]) await memeIdentifiantMeta(page, vue[0], 'ViewContent', libelle);

  if (!avecPack) await page.locator('.installation__saisie').first().check();
  const ajout = page.waitForResponse((r) => r.url().includes('/api/panier') && r.request().method() === 'POST');
  await page.getByRole('button', { name: /Ajouter au panier/ }).first().click();
  await ajout;
  await page.waitForTimeout(800);
  liste = await evenements(page);
  const ajouts = compter(liste, 'add_to_cart');
  ok(ajouts.length === 1, `${libelle} : add_to_cart une seule fois`, `${ajouts.length}`);
  ok(sku(ajouts[0] ?? {}).join() === (avecPack ? pack.sku : skuProduit), `${libelle} : add_to_cart porte la référence de l'article`, sku(ajouts[0] ?? {}).join());
  if (ajouts[0]) await memeIdentifiantMeta(page, ajouts[0], 'AddToCart', libelle);

  await page.goto(`${BASE}/panier`, { waitUntil: 'networkidle' });
  await page.locator('a[href="/commande"]:visible').first().click();
  await page.waitForURL(/\/commande/);
  await page.getByLabel(/^\s*Nom complet/).first().fill('Awa Diop');
  await page.waitForTimeout(500);
  liste = await evenements(page);
  const debuts = compter(liste, 'begin_checkout');
  ok(debuts.length === 1, `${libelle} : begin_checkout une seule fois`, `${debuts.length}`);
  if (debuts[0]) await memeIdentifiantMeta(page, debuts[0], 'InitiateCheckout', libelle);

  const continuer = () => page.locator('.etape--ouverte .etape__suite:visible, .barre-mobile button:visible').first().click();
  await page.getByLabel(/^\s*Téléphone/).first().fill(`77${Math.floor(1_000_000 + Math.random() * 9_000_000)}`);
  await continuer();
  await page.locator('#zone-commande').selectOption({ value: String(zone.id) });
  await page.getByLabel(/^\s*Quartier/).first().fill('Pikine');
  await page.getByLabel(/^\s*Adresse(?! e-mail)/).first().fill('Rue 10');
  await page.getByRole('radio', { name: /Je choisirai plus tard/ }).check();
  await continuer();
  await page.locator('input[value="A_LA_LIVRAISON"]').check();
  await continuer();
  const creation = page.waitForResponse((r) => /\/api\/commandes$/.test(r.url()) && r.request().method() === 'POST');
  await continuer();
  ok((await creation).ok(), `${libelle} : commande à la livraison créée`);
  await page.waitForURL(/\/suivi\//);
  await page.locator('.totaux__total dd').waitFor();
  await page.waitForTimeout(1500);

  liste = await evenements(page);
  ok(compter(liste, 'purchase').length === 0, `${libelle} : aucun purchase du navigateur à la livraison (le vrai achat part du serveur)`);
  const commandes = compter(liste, 'commande_livraison');
  ok(commandes.length === 1, `${libelle} : commande_livraison une seule fois`, `${commandes.length}`);
  ok(debuts.length === 1 && compter(liste, 'begin_checkout').length === 1, `${libelle} : begin_checkout toujours unique après la commande`);
  if (AVEC_PIXEL) ok((await appelsMeta(page)).every((a) => a.nom !== 'Purchase'), `${libelle} : aucun Purchase du pixel à la livraison`);

  // Rechargement de la page de suivi : le serveur n'accorde l'événement qu'une fois
  await page.reload({ waitUntil: 'networkidle' });
  await page.waitForTimeout(1500);
  const apres = compter(await evenements(page), 'commande_livraison');
  ok(apres.length === 0, `${libelle} : rechargement du suivi, aucun deuxième commande_livraison`, `${apres.length}`);
  await contexte.close();
}
await parcoursCommande(false);
await parcoursCommande(true);

// ----- 3. Demande de devis : un seul Lead, identifiant devis-{référence} -----
{
  const { contexte, page } = await nouveau();
  await page.goto(`${BASE}/demande-de-devis`, { waitUntil: 'networkidle' });
  await accepter(page);
  const selection = page.locator('select[formcontrolname="typeProjet"]');
  const options = await selection.locator('option').evaluateAll((l) => l.map((o) => o.value).filter(Boolean));
  await selection.selectOption(options[0]);
  const volume = page.getByLabel(/Ou le volume/);
  if (await volume.isVisible().catch(() => false)) await volume.fill('30');
  await page.locator('select[formcontrolname="zoneId"]').selectOption({ index: 1 });
  await page.getByLabel(/^\s*Quartier/).first().fill('Pikine');
  await page.getByLabel(/^\s*Nom/).first().fill('Essai suivi');
  await page.getByLabel(/^\s*Téléphone/).first().fill(`77${Math.floor(1_000_000 + Math.random() * 9_000_000)}`);
  await page.getByLabel(/^\s*E-mail/).first().fill('essai-suivi@exemple.sn');
  const envoi = page.waitForResponse((r) => /\/api\/demandes-devis$/.test(r.url()) && r.request().method() === 'POST');
  await page.getByRole('button', { name: /Envoyer ma demande/ }).click();
  const reponse = await envoi;
  ok(reponse.ok(), 'devis : demande envoyée', `${reponse.status()}`);
  await page.waitForTimeout(1500);
  const leads = compter(await evenements(page), 'generate_lead');
  ok(leads.length === 1, 'devis : generate_lead une seule fois', `${leads.length}`);
  ok(/^devis-/.test(leads[0]?.event_id ?? ''), 'devis : identifiant « devis-{référence} », partagé avec l’API Conversions', leads[0]?.event_id);
  if (leads[0]) await memeIdentifiantMeta(page, leads[0], 'Lead', 'devis');
  ok(compter(await evenements(page), 'purchase').length === 0, 'devis : jamais de purchase du navigateur');
  await contexte.close();
}

await navigateur.close();
console.log(echecs === 0 ? 'Suivi conforme : chaque événement part une seule fois.' : `${echecs} constat(s).`);
process.exit(echecs === 0 ? 0 : 1);
