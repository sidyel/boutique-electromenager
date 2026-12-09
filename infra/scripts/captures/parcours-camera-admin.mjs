// Caméra et rechargement de l'administration, contre la pile locale : connexion de l'équipe depuis la page PUBLIQUE,
// un seul rechargement (jamais de boucle), caméra permise sur /admin et bloquée sur les pages publiques.
// Variables : BASE, CHROME, ADMIN_EMAIL, ADMIN_MOT_DE_PASSE, ADMIN_TOTP_SECRET.
import { chromium } from 'playwright-core';
import { codeTotp } from './totp.mjs';

const BASE = process.env.BASE ?? 'http://localhost:8088';
const CHROME = process.env.CHROME ?? 'C:/Program Files/Google/Chrome/Application/chrome.exe';
const env = process.env;

let echecs = 0;
const ok = (condition, nom, detail = '') => {
  console.log(`${condition ? 'OK ' : 'KO '} ${nom}${detail ? ` — ${detail}` : ''}`);
  if (!condition) echecs++;
};

// Caméra factice et autorisation du visiteur accordée d'avance : seul l'en-tête du serveur peut refuser
const navigateur = await chromium.launch({
  executablePath: CHROME,
  headless: true,
  args: ['--use-fake-device-for-media-stream', '--use-fake-ui-for-media-stream'],
});
const contexte = await navigateur.newContext({ viewport: { width: 390, height: 844 } });
await contexte.grantPermissions(['camera'], { origin: BASE });
const page = await contexte.newPage();

const documents = [];
page.on('request', (r) => {
  if (r.isNavigationRequest() && r.frame() === page.mainFrame()) documents.push(new URL(r.url()).pathname);
});

const camera = () =>
  page.evaluate(async () => {
    const politique = document.featurePolicy.allowsFeature('camera');
    try {
      const flux = await navigator.mediaDevices.getUserMedia({ video: true });
      flux.getTracks().forEach((p) => p.stop());
      return { politique, resultat: 'flux obtenu' };
    } catch (e) {
      return { politique, resultat: e.name };
    }
  });
const bloquee = (c) => !c.politique && c.resultat === 'NotAllowedError';
const permise = (c) => c.politique && c.resultat === 'flux obtenu';

for (const chemin of ['/', '/categorie/climatiseurs', '/panier', '/connexion']) {
  await page.goto(`${BASE}${chemin}`, { waitUntil: 'networkidle' });
  const c = await camera();
  ok(bloquee(c), `page publique ${chemin} : caméra bloquée`, `${c.politique} / ${c.resultat}`);
}

// Connexion de l'équipe depuis la page publique
documents.length = 0;
await page.getByLabel(/^\s*Adresse e-mail/).fill(env.ADMIN_EMAIL);
await page.getByLabel(/^\s*Mot de passe/).fill(env.ADMIN_MOT_DE_PASSE);
await page.getByRole('button', { name: /se connecter/i }).click();
await page.getByLabel(/Code de votre application/).waitFor();
ok(documents.length === 0, 'passage à /admin/connexion sans chargement de page', documents.join(' '));
await page.getByLabel(/Code de votre application/).fill(await codeTotp(env.ADMIN_TOTP_SECRET));
await page.getByRole('button', { name: /se connecter/i }).click();
await page.waitForURL(`${BASE}/admin`);
// Assez long pour voir une boucle de rechargement
await page.waitForTimeout(12_000);
ok(documents.length === 1 && documents[0] === '/admin', 'exactement un rechargement, aucune boucle', `documents chargés : ${JSON.stringify(documents)}`);
ok(new URL(page.url()).pathname === '/admin', 'toujours connecté après le rechargement', page.url().replace(BASE, ''));
let c = await camera();
ok(permise(c), '/admin après connexion publique : caméra permise', `${c.politique} / ${c.resultat}`);

// Navigation interne : aucun nouveau chargement
documents.length = 0;
for (const lien of ['/admin/stock', '/admin/commandes']) {
  const cible = page.locator(`a[href="${lien}"]`).first();
  if (await cible.count()) {
    await cible.click({ force: true });
    await page.waitForTimeout(2000);
  }
}
ok(documents.length === 0, 'navigation dans l’administration : aucun rechargement', JSON.stringify(documents));

// Ouverture directe d'une adresse /admin (session reprise) : aucun rechargement
documents.length = 0;
await page.goto(`${BASE}/admin/stock`, { waitUntil: 'load' });
await page.waitForTimeout(8000);
ok(documents.length === 1, 'adresse /admin ouverte directement : aucun rechargement', JSON.stringify(documents));
c = await camera();
ok(permise(c), '/admin/stock : caméra permise', `${c.politique} / ${c.resultat}`);

// Retour sur le site public par un chargement de page
await page.goto(`${BASE}/`, { waitUntil: 'networkidle' });
c = await camera();
ok(bloquee(c), 'retour sur / par chargement de page : caméra bloquée', `${c.politique} / ${c.resultat}`);

// Liens de l'administration vers le site public : s'ils ne rechargent pas, la politique du document /admin reste
await page.goto(`${BASE}/admin`, { waitUntil: 'networkidle' });
const sortants = await page.locator('a[href]').evaluateAll((l) =>
  l.filter((a) => /^\/(?!admin)/.test(a.getAttribute('href'))).map((a) => `${a.getAttribute('href')}${a.target ? ' (nouvel onglet)' : ''}`),
);
console.log(`info liens du tableau de bord vers le site public : ${sortants.length ? [...new Set(sortants)].join(', ') : 'aucun'}`);

await navigateur.close();
console.log(echecs === 0 ? '\nTout est conforme.' : `\n${echecs} contrôle(s) en échec.`);
process.exit(echecs === 0 ? 0 : 1);
