// Restauration de la position de défilement au retour arrière (accueil et catégorie), à 360 px.
// Défile en profondeur, ouvre un produit, revient en arrière : la page doit se retrouver à la même position,
// y compris avec les sections « content-visibility: auto » dont la hauteur n'est connue qu'à l'affichage.
// Usage : node retour-arriere.mjs   Variables : BASE (http://localhost:8088), CHROME, ANCIEN=1 (rejoue le comportement d'avant
// les préchargements de polices et les content-visibility, pour comparer).
import { chromium } from 'playwright-core';

const BASE = process.env.BASE ?? 'http://localhost:8088';
const CHROME = process.env.CHROME ?? 'C:/Program Files/Google/Chrome/Application/chrome.exe';
const navigateur = await chromium.launch({ executablePath: CHROME, headless: true });
let echecs = 0;

// Écart toléré (px). Accueil : restauration exacte. Catégorie : défaut PRÉEXISTANT (même résultat sans les
// content-visibility et sans les préchargements de polices) : le retour s'arrête 330 à 660 px plus haut ; le seuil
// détecte une aggravation (voir docs/ENGAGEMENTS.md).
for (const [chemin, profondeur, lien, toleree] of [
  ['/', 1700, 'a[href^="/produit/"]', 40],
  ['/categorie/climatiseurs', 2300, 'a[href^="/produit/"]', 700],
]) {
  for (const throttle of [1, 4]) {
    const contexte = await navigateur.newContext({ viewport: { width: 360, height: 740 }, isMobile: true, hasTouch: true });
    const page = await contexte.newPage();
    if (process.env.ANCIEN) {
      // Ancien comportement : sans les préchargements de polices ni aucun content-visibility
      await page.route(`${BASE}${chemin}`, async (r) => {
        const rep = await r.fetch();
        const corps = (await rep.text()).replace(/<link rel="preload" href="\/polices\/(space-grotesk|jetbrains-mono)[^>]*>/g, '');
        await r.fulfill({ response: rep, body: corps });
      });
      await page.addInitScript(() =>
        document.addEventListener('DOMContentLoaded', () => {
          const s = document.createElement('style');
          s.textContent = '*{content-visibility:visible !important}';
          document.head.appendChild(s);
        }),
      );
    }
    const cdp = await contexte.newCDPSession(page);
    await cdp.send('Emulation.setCPUThrottlingRate', { rate: throttle });
    await page.goto(BASE + chemin, { waitUntil: 'networkidle' });
    const refus = page.getByRole('button', { name: /^(tout )?refuser/i }).first();
    if (await refus.isVisible().catch(() => false)) await refus.click();
    // Défilement progressif : charge les images et les sections différées comme le ferait un visiteur
    await page.evaluate(async (cible) => {
      for (let y = 0; y <= cible; y += 250) {
        window.scrollTo(0, y);
        await new Promise((r) => setTimeout(r, 60));
      }
    }, profondeur);
    await page.waitForTimeout(800);
    const avant = await page.evaluate(() => Math.round(window.scrollY));
    // Produit profond : sur la catégorie, la 9e carte (mise en page différée), sur l'accueil le dernier lien visible
    const liens = page.locator(lien);
    const cibleLien = chemin === '/' ? liens.filter({ visible: true }).first() : liens.nth(8);
    await cibleLien.scrollIntoViewIfNeeded();
    const positionClic = await page.evaluate(() => Math.round(window.scrollY));
    await cibleLien.click();
    await page.waitForURL(/\/produit\//);
    await page.waitForTimeout(800);
    await page.goBack({ waitUntil: 'load' });
    await page.waitForTimeout(2500);
    const apres = await page.evaluate(() => Math.round(window.scrollY));
    const ecart = Math.abs(apres - positionClic);
    const ok = ecart <= toleree && apres > 300;
    if (!ok) echecs++;
    console.log(`${ok ? 'OK ' : 'KO '} ${chemin.padEnd(26)} CPU ×${throttle} : défilé à ${avant}, clic à ${positionClic}, retour à ${apres} (écart ${ecart} px)`);
    await contexte.close();
  }
}
await navigateur.close();
console.log(echecs === 0 ? 'Restauration de la position : tous les contrôles passent.' : `${echecs} contrôle(s) en échec.`);
process.exit(echecs === 0 ? 0 : 1);
