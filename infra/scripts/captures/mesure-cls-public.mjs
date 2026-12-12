// CLS des pages publiques : accueil, catégorie, fiche produit, puis après acceptation du bandeau (navigation interne).
// Sert à vérifier que le micro-cache ne change rien à la mise en page. Usage : node mesure-cls-public.mjs  (BASE, CHROME)
import { chromium } from 'playwright-core';

const BASE = process.env.BASE ?? 'http://localhost:8088';
const CHROME = process.env.CHROME ?? 'C:/Program Files/Google/Chrome/Application/chrome.exe';
const pages = ['/', '/categorie/climatiseurs', '/produit/samsung-split-inverter-windfree'];

const navigateur = await chromium.launch({ executablePath: CHROME, headless: true });
const contexte = await navigateur.newContext({ viewport: { width: 360, height: 740 }, isMobile: true, hasTouch: true });
const page = await contexte.newPage();
await page.addInitScript(() => {
  window.__cls = 0;
  new PerformanceObserver((liste) => {
    for (const e of liste.getEntries()) if (!e.hadRecentInput) window.__cls += e.value;
  }).observe({ type: 'layout-shift', buffered: true });
});
let pire = 0;
const mesure = async (libelle) => {
  await page.waitForTimeout(1500);
  const cls = await page.evaluate(() => window.__cls);
  pire = Math.max(pire, cls);
  console.log(`${cls <= 0.1 ? 'OK ' : 'KO '} ${libelle} : CLS ${cls.toFixed(4)}`);
};
for (const chemin of pages) {
  const r = await page.goto(BASE + chemin, { waitUntil: 'networkidle' });
  await mesure(`${chemin} (premier passage, x-cache ${r.headers()['x-cache']})`);
  if (chemin === '/') {
    await page.getByRole('button', { name: /tout accepter/i }).click();
    await mesure('accueil, après acceptation du bandeau');
  }
}
for (const chemin of pages) {
  const r = await page.goto(BASE + chemin, { waitUntil: 'networkidle' });
  await mesure(`${chemin} (bandeau accepté, x-cache ${r.headers()['x-cache']})`);
}
await navigateur.close();
if (pire > 0.1) { console.log('CLS trop élevé.'); process.exit(1); }
console.log('Aucun décalage notable.');
