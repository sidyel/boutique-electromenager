// Captures du tunnel « Payer en plusieurs fois » (E7) à 360 et 1280 px contre la pile de démonstration : choix du mode de
// paiement avec le détail des versements, récapitulatif, page de suivi de la commande créée (échéancier, premier versement).
// Contrôle aussi : aucun défilement horizontal, zones tactiles d'au moins 44 px à 360 px, une offre au moins proposée.
// Variables : BASE, CHROME, SORTIE. Demande les données de démonstration (DEMO=1, échéancier ouvert) ; crée une commande par format.
import { chromium } from 'playwright-core';
import { mkdirSync } from 'node:fs';

const BASE = process.env.BASE ?? 'http://localhost:8088';
const CHROME = process.env.CHROME ?? 'C:/Program Files/Google/Chrome/Application/chrome.exe';
const SORTIE = process.env.SORTIE ?? './sorties-e7';
const PRODUIT = process.env.PRODUIT ?? 'samsung-split-inverter-windfree';
const ZONE = 'Banlieue';
mkdirSync(SORTIE, { recursive: true });

const FORMATS = [
  { nom: '360', viewport: { width: 360, height: 740 }, isMobile: true, hasTouch: true },
  { nom: '1280', viewport: { width: 1280, height: 900 }, isMobile: false, hasTouch: false },
];

let echecs = 0;
const ok = (condition, nom, detail = '') => {
  console.log(`${condition ? 'OK ' : 'KO '} ${nom}${condition || !detail ? '' : ` — ${detail}`}`);
  if (!condition) echecs++;
};

const navigateur = await chromium.launch({ executablePath: CHROME, headless: true });
const contexteApi = await navigateur.newContext({ ignoreHTTPSErrors: true });
const zones = await (await contexteApi.request.get(`${BASE}/api/livraison/zones`)).json();
const zone = zones.find((z) => z.nom === ZONE) ?? zones[0];
await contexteApi.close();

async function controles(page, f, nom) {
  const debordement = await page.evaluate(() => document.documentElement.scrollWidth > document.documentElement.clientWidth);
  ok(!debordement, `${f.nom} px — ${nom} : aucun défilement horizontal`);
  if (f.nom !== '360') return;
  const petits = await page.locator('button:visible, input:visible, select:visible, a.bouton:visible').evaluateAll((l) =>
    l.filter((e) => !['checkbox', 'radio', 'hidden'].includes(e.type) && e.getBoundingClientRect().height < 43.5)
      .map((e) => `${e.name || e.textContent.trim().slice(0, 30)} (${Math.round(e.getBoundingClientRect().height)} px)`),
  );
  ok(petits.length === 0, `360 px — ${nom} : zones tactiles ≥ 44 px`, petits.join(', '));
}

async function capturer(page, f, nom) {
  await page.evaluate(() => scrollTo(0, 0));
  await page.waitForTimeout(400);
  await page.screenshot({ path: `${SORTIE}/${nom}-${f.nom}.png`, fullPage: true });
  await controles(page, f, nom);
}

for (const f of FORMATS) {
  const contexte = await navigateur.newContext({ viewport: f.viewport, isMobile: f.isMobile, hasTouch: f.hasTouch, ignoreHTTPSErrors: true });
  const page = await contexte.newPage();
  page.setDefaultTimeout(30_000);
  page.on('pageerror', (e) => ok(false, `${f.nom} px — erreur de page`, e.message));
  const continuer = () => page.locator('.etape--ouverte .etape__suite:visible, .barre-mobile button:visible').first().click();

  await page.goto(`${BASE}/produit/${PRODUIT}`, { waitUntil: 'networkidle' });
  const refus = page.getByRole('button', { name: /^(tout )?refuser/i }).first();
  if (await refus.isVisible().catch(() => false)) await refus.click();
  const ajout = page.waitForResponse((r) => r.url().includes('/api/panier') && r.request().method() === 'POST');
  await page.getByRole('button', { name: /Ajouter au panier/ }).first().click();
  await ajout;
  await page.goto(`${BASE}/panier`, { waitUntil: 'networkidle' });
  await page.locator('a[href="/commande"]:visible').first().click();
  await page.waitForURL(/\/commande/);

  await page.getByLabel(/^\s*Nom complet/).first().fill('Awa Diop');
  await page.getByLabel(/^\s*Téléphone/).first().fill(`77${Math.floor(1_000_000 + Math.random() * 9_000_000)}`);
  await continuer();
  await page.locator('#zone-commande').selectOption({ value: String(zone.id) });
  await page.getByLabel(/^\s*Quartier/).first().fill('Pikine');
  await page.getByLabel(/^\s*Adresse(?! e-mail)/).first().fill('Rue 10');
  await continuer();

  // Étape de paiement : les offres en plusieurs fois, avec leurs versements
  await page.getByText('Payer en plusieurs fois').waitFor();
  const offres = page.locator('.choix__option').filter({ has: page.locator('ol.versements') });
  ok((await offres.count()) >= 1, `${f.nom} px — au moins une offre de paiement en plusieurs fois`);
  await capturer(page, f, 'paiement-plusieurs-fois');

  await offres.first().locator('input[type=radio]').check();
  await continuer();
  await page.locator('.recap__total dd').first().waitFor({ state: 'attached' });
  await capturer(page, f, 'recapitulatif');

  const creation = page.waitForResponse((r) => /\/api\/commandes$/.test(r.url()) && r.request().method() === 'POST');
  await continuer();
  const reponse = await creation;
  ok(reponse.ok(), `${f.nom} px — commande en plusieurs fois créée`, `${reponse.status()}`);
  if (reponse.ok()) {
    await page.waitForURL(/\/suivi\/|\/commande\/retour\//, { timeout: 60_000 }).catch(() => undefined);
    await page.waitForTimeout(1500);
    await capturer(page, f, 'suivi-plusieurs-fois');
  }
  await contexte.close();
}

await navigateur.close();
console.log(echecs === 0 ? 'Tout est conforme.' : `${echecs} constat(s).`);
process.exit(echecs === 0 ? 0 : 1);
