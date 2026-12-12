// Mesure des cibles tactiles < 44 px sur les pages publiques (360 px puis 1280 px) : liste ce qu'il reste à corriger.
// Usage : node cibles-publiques.mjs   Variables : BASE, CHROME. Sort en erreur si une cible < 44 px (ou un débordement) existe à 360 px ; à 1280 px, ce n'est qu'une information (24 px suffisent).
import { chromium } from 'playwright-core';
import { BASE, bilan, mesurer } from './outils.mjs';

const CHROME = process.env.CHROME ?? 'C:/Program Files/Google/Chrome/Application/chrome.exe';
const PAGES = ['/', '/categorie/climatiseurs', '/produit/samsung-split-inverter-windfree', '/packs', '/pack/pack-climatisation-chambre',
  '/panier', '/commande', '/installation', '/faq', '/demande-de-devis', '/contact', '/blog', '/recherche?q=clim', '/connexion', '/inscription',
  '/guide-style'];
let constats360 = 0;
const navigateur = await chromium.launch({ executablePath: CHROME, headless: true });
for (const [nom, vp, mobile] of [['360', { width: 360, height: 740 }, true], ['1280', { width: 1280, height: 900 }, false]]) {
  const ctx = await navigateur.newContext({ viewport: vp, isMobile: mobile, hasTouch: mobile, ignoreHTTPSErrors: true });
  const page = await ctx.newPage();
  for (const chemin of PAGES) {
    await page.goto(BASE + chemin, { waitUntil: 'networkidle' }).catch(() => undefined);
    const refus = page.getByRole('button', { name: /^(tout )?refuser/i }).first();
    if (await refus.isVisible().catch(() => false)) await refus.click().catch(() => undefined);
    await page.waitForTimeout(300);
    await mesurer(page, chemin, nom);
  }
  await ctx.close();
  if (nom === '360') constats360 = bilan.constats;
}
await navigateur.close();
console.log(`${constats360} constat(s) à 360 px, ${bilan.constats - constats360} à 1280 px (information)`);
process.exit(constats360 ? 1 : 0);
