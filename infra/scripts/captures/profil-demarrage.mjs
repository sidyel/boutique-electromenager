// Profil CPU du démarrage d'une page (processeur ralenti 4 fois, comme Lighthouse mobile) : fonctions qui
// consomment le plus de temps. Sert à comprendre une hausse du TBT. Usage : node profil-demarrage.mjs /chemin [passages]
import { chromium } from 'playwright-core';

const BASE = process.env.BASE ?? 'http://localhost:8088';
const CHROME = process.env.CHROME ?? 'C:/Program Files/Google/Chrome/Application/chrome.exe';
const chemin = process.argv[2] ?? '/';
const passages = Number(process.argv[3] ?? 3);

const navigateur = await chromium.launch({ executablePath: CHROME, headless: true });
const total = new Map();
for (let i = 0; i < passages; i++) {
  const contexte = await navigateur.newContext({ viewport: { width: 412, height: 823 } });
  const page = await contexte.newPage();
  const cdp = await contexte.newCDPSession(page);
  await cdp.send('Emulation.setCPUThrottlingRate', { rate: 4 });
  await cdp.send('Profiler.enable');
  await cdp.send('Profiler.setSamplingInterval', { interval: 200 });
  await cdp.send('Profiler.start');
  await page.goto(BASE + chemin, { waitUntil: 'load' });
  await page.waitForTimeout(6000);
  const { profile } = await cdp.send('Profiler.stop');
  const parId = new Map(profile.nodes.map((n) => [n.id, n]));
  const dt = profile.timeDeltas;
  profile.samples.forEach((id, k) => {
    const n = parId.get(id);
    const cf = n.callFrame;
    const nom = `${cf.functionName || '(anonyme)'} ${cf.url.split('/').pop() || ''}:${cf.lineNumber}`;
    total.set(nom, (total.get(nom) ?? 0) + (dt[k] ?? 0) / 1000 / passages);
  });
  await contexte.close();
}
await navigateur.close();
const lignes = [...total.entries()].filter(([n]) => !n.startsWith('(idle)') && !n.startsWith('(program)') && !n.startsWith('(root)'));
lignes.sort((a, b) => b[1] - a[1]);
console.log(`Profil ${chemin} (CPU ×4, moyenne de ${passages} passages) — temps propre en ms`);
for (const [n, ms] of lignes.slice(0, 25)) console.log(`${ms.toFixed(0).padStart(6)} ms  ${n}`);
