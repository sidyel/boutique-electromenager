// Occupation du fil principal au chargement d'une page, processeur ralenti 4 fois (comme Lighthouse mobile) :
// durée de script, de mise en page, de calcul de style, tâches longues (> 50 ms) et leur excédent (≈ TBT).
// Mesure locale, bon marché, pour comparer deux versions sur la MÊME machine (les chiffres de Lighthouse en CI
// restent la référence : leur indice de machine varie).
// Usage : PAGES='/ /categorie/x' node mesure-fil-principal.mjs   Variables : BASE (http://localhost:8088), PASSES (5), CHROME.
import { chromium } from 'playwright-core';

const BASE = process.env.BASE ?? 'http://localhost:8088';
const CHROME = process.env.CHROME ?? 'C:/Program Files/Google/Chrome/Application/chrome.exe';
const PASSES = Number(process.env.PASSES ?? 5);
const chemins = (process.env.PAGES ?? '/ /categorie/climatiseurs').split(' ');

const mediane = (valeurs) => [...valeurs].sort((a, b) => a - b)[Math.floor(valeurs.length / 2)];
const navigateur = await chromium.launch({ executablePath: CHROME, headless: true });

for (const chemin of chemins) {
  const passes = [];
  for (let i = 0; i < PASSES; i++) {
    const contexte = await navigateur.newContext({ viewport: { width: 412, height: 823 }, isMobile: true, hasTouch: true });
    const page = await contexte.newPage();
    await page.addInitScript(() => {
      window.__tachesLongues = [];
      new PerformanceObserver((liste) => window.__tachesLongues.push(...liste.getEntries().map((e) => e.duration))).observe({
        type: 'longtask',
        buffered: true,
      });
    });
    const cdp = await contexte.newCDPSession(page);
    await cdp.send('Emulation.setCPUThrottlingRate', { rate: 4 });
    await cdp.send('Performance.enable');
    await page.goto(BASE + chemin, { waitUntil: 'load' });
    await page.waitForTimeout(5000);
    const { metrics } = await cdp.send('Performance.getMetrics');
    const m = Object.fromEntries(metrics.map((x) => [x.name, x.value]));
    const taches = await page.evaluate(() => window.__tachesLongues);
    passes.push({
      script: m.ScriptDuration * 1000,
      miseEnPage: m.LayoutDuration * 1000,
      style: m.RecalcStyleDuration * 1000,
      tachesLongues: taches.length,
      excedent: taches.reduce((s, d) => s + Math.max(0, d - 50), 0),
    });
    await contexte.close();
  }
  const ligne = (cle) => Math.round(mediane(passes.map((p) => p[cle])));
  console.log(
    `${chemin.padEnd(26)} script ${ligne('script')} ms | mise en page ${ligne('miseEnPage')} ms | style ${ligne('style')} ms | ` +
      `tâches longues ${ligne('tachesLongues')} (excédent ${ligne('excedent')} ms)  [médiane de ${PASSES}, CPU ×4]`,
  );
}
await navigateur.close();
