// Poids du premier chargement de l'accueil sur mobile (cache vide, 360 px) : octets réellement transférés (compressés),
// par type de ressource. Objectif du projet : moins de 1 Mo (HTML, JS, CSS, polices, images visibles).
// Variables : BASE (http://localhost:8088), CHROME, PAGE (/), PASSES (3 : la médiane est affichée).
import { chromium } from 'playwright-core';

const BASE = process.env.BASE ?? 'http://localhost:8088';
const CHROME = process.env.CHROME ?? 'C:/Program Files/Google/Chrome/Application/chrome.exe';
const CHEMIN = process.env.PAGE ?? '/';
const PASSES = Number(process.env.PASSES ?? 3);

const navigateur = await chromium.launch({ executablePath: CHROME, headless: true });
const resultats = [];
for (let i = 0; i < PASSES; i++) {
  const contexte = await navigateur.newContext({ viewport: { width: 360, height: 740 }, isMobile: true, hasTouch: true });
  const page = await contexte.newPage();
  const cdp = await contexte.newCDPSession(page);
  await cdp.send('Network.enable');
  await cdp.send('Network.setCacheDisabled', { cacheDisabled: true });
  const requetes = new Map();
  cdp.on('Network.responseReceived', (e) => requetes.set(e.requestId, { type: e.type, url: e.response.url, octets: 0 }));
  cdp.on('Network.loadingFinished', (e) => {
    const r = requetes.get(e.requestId);
    if (r) r.octets = e.encodedDataLength;
  });
  await page.goto(`${BASE}${CHEMIN}`, { waitUntil: 'networkidle' });
  await page.waitForTimeout(1500);
  const parType = {};
  let total = 0;
  for (const r of requetes.values()) {
    parType[r.type] = (parType[r.type] ?? 0) + r.octets;
    total += r.octets;
  }
  resultats.push({ total, parType, nombre: requetes.size });
  await contexte.close();
}
await navigateur.close();

resultats.sort((a, b) => a.total - b.total);
const median = resultats[Math.floor(resultats.length / 2)];
const ko = (o) => `${(o / 1024).toFixed(1)} Ko`;
console.log(`Page ${CHEMIN} — ${PASSES} passes, médiane`);
for (const [type, octets] of Object.entries(median.parType).sort((a, b) => b[1] - a[1])) console.log(`  ${type.padEnd(12)} ${ko(octets)}`);
console.log(`  ${'TOTAL'.padEnd(12)} ${ko(median.total)} (${median.nombre} requêtes) — objectif < 1024 Ko : ${median.total < 1024 * 1024 ? 'OK' : 'DÉPASSÉ'}`);
process.exit(median.total < 1024 * 1024 ? 0 : 1);
