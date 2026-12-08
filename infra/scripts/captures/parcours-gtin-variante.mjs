// GTIN et MPN par variante (V39) contre la pile locale : saisie dans l'administration, affichage sur la fiche
// publique et données structurées. Captures à 360, 390, 768 et 1440 px.
//
// Prérequis : pile de développement avec un compte administrateur de démonstration.
// Variables : BASE, CHROME, SORTIE, ADMIN_EMAIL, ADMIN_MOT_DE_PASSE, ADMIN_TOTP_SECRET, PRODUIT, SLUG, VARIANTE.
// Le script enregistre un GTIN et un MPN sur la variante : à effacer ensuite sur une base à conserver.
import { chromium } from 'playwright-core';
import { createHmac } from 'node:crypto';
import { mkdirSync, readFileSync } from 'node:fs';

const BASE = process.env.BASE ?? 'http://localhost:8088';
const SORTIE = process.env.SORTIE ?? './sorties-7e';
const CHROME = process.env.CHROME ?? 'C:/Program Files/Google/Chrome/Application/chrome.exe';
const EMAIL = process.env.ADMIN_EMAIL ?? 'admin@exemple.sn';
const MDP = process.env.ADMIN_MOT_DE_PASSE ?? '';
const SECRET = process.env.ADMIN_TOTP_SECRET ?? '';
if (!MDP || !SECRET) throw new Error('ADMIN_MOT_DE_PASSE et ADMIN_TOTP_SECRET sont requis');
mkdirSync(SORTIE, { recursive: true });

let echecs = 0;
const ok = (condition, nom) => {
  console.log(`${condition ? 'OK ' : 'KO '} ${nom}`);
  if (!condition) echecs++;
};

function base32(texte) {
  const alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';
  let bits = '';
  for (const c of texte.replace(/=+$/, '').toUpperCase()) bits += alphabet.indexOf(c).toString(2).padStart(5, '0');
  const octets = [];
  for (let i = 0; i + 8 <= bits.length; i += 8) octets.push(parseInt(bits.slice(i, i + 8), 2));
  return Buffer.from(octets);
}
let dernierPas = 0;
async function codeTotp() {
  let pas = Math.floor(Date.now() / 30000);
  if (pas <= dernierPas) {
    await new Promise((r) => setTimeout(r, (dernierPas + 1) * 30000 - Date.now() + 500));
    pas = Math.floor(Date.now() / 30000);
  }
  dernierPas = pas;
  const compteur = Buffer.alloc(8);
  compteur.writeBigUInt64BE(BigInt(pas));
  const h = createHmac('sha1', base32(SECRET)).update(compteur).digest();
  const o = h[h.length - 1] & 0x0f;
  return String((h.readUInt32BE(o) & 0x7fffffff) % 1_000_000).padStart(6, '0');
}

const navigateur = await chromium.launch({ executablePath: CHROME, headless: true });
const contexte = await navigateur.newContext({ viewport: { width: 1440, height: 900 }, acceptDownloads: true });
const page = await contexte.newPage();

await page.goto(`${BASE}/admin/connexion`, { waitUntil: 'networkidle' });
await page.getByLabel(/Adresse e-mail/).fill(EMAIL);
await page.getByLabel(/Mot de passe/).fill(MDP);
await page.getByRole('button', { name: /continuer/i }).click();
await page.getByLabel(/Code de votre application/).fill(await codeTotp());
await page.getByRole('button', { name: /se connecter/i }).click();
await page.waitForURL(`${BASE}/admin`);

/** Navigation sans rechargement (la session reste en mémoire). */
async function aller(chemin) {
  await page.evaluate((c) => {
    history.pushState({}, '', c);
    dispatchEvent(new PopStateEvent('popstate'));
  }, chemin);
  await page.waitForLoadState('networkidle');
  await page.waitForTimeout(600);
}

async function controles(largeur, nom, zone) {
  const debordement = await page.evaluate(() => document.documentElement.scrollWidth > document.documentElement.clientWidth);
  ok(!debordement, `${largeur} px — ${nom} : aucun défilement horizontal`);
  const petits = await zone.locator('button, input, select').evaluateAll((l) =>
    l.filter((e) => e.type !== 'checkbox' && e.getBoundingClientRect().height > 0 && e.getBoundingClientRect().height < 43.5)
      .map((e) => `${e.name || e.textContent.trim()} (${Math.round(e.getBoundingClientRect().height)} px)`),
  );
  ok(petits.length === 0, `${largeur} px — ${nom} : zones tactiles ≥ 44 px ${petits.join(', ')}`);
}

const { PRODUIT, SLUG, VARIANTE } = process.env;
const GTIN = '4006381333931';

// 1. Formulaire de variante : GTIN et MPN propres
await aller(`/admin/produits/${PRODUIT}`);
const carte = page.locator('article.variante').first();
await carte.waitFor({ timeout: 15000 });
await carte.getByLabel(/GTIN de cette variante/).fill(GTIN);
await carte.getByLabel(/MPN de cette variante/).fill('X1504VA-BQ512');
await carte.getByRole('button', { name: 'Enregistrer cette variante' }).click();
await page.getByText(/enregistrée\./).first().waitFor({ timeout: 15000 });
for (const [l, h] of [[360, 780], [390, 844], [768, 1024], [1440, 900]]) {
  await page.setViewportSize({ width: l, height: h });
  await page.waitForTimeout(300);
  await controles(l, 'variante', carte);
  await carte.screenshot({ path: `${SORTIE}/variante-${l}.png` });
}

// 2. Fiche publique : références de la variante choisie
const visiteur = await navigateur.newPage();
for (const [l, h] of [[360, 780], [390, 844], [768, 1024], [1440, 900]]) {
  await visiteur.setViewportSize({ width: l, height: h });
  await visiteur.goto(`${BASE}/produit/${SLUG}?variante=${VARIANTE}`, { waitUntil: 'networkidle' });
  const deplier = visiteur.locator('button.deplier');
  if (await deplier.isVisible()) await deplier.click();
  const table = visiteur.locator('table.tableau').last();
  ok((await table.innerText()).includes(GTIN), `${l} px — fiche : GTIN de la variante affiché`);
  ok(!(await visiteur.evaluate(() => document.documentElement.scrollWidth > document.documentElement.clientWidth)), `${l} px — fiche : aucun défilement horizontal`);
  await table.screenshot({ path: `${SORTIE}/fiche-references-${l}.png` });
}
const html = await (await fetch(`${BASE}/produit/${SLUG}`)).text();
ok(html.includes(`"gtin":"${GTIN}"`), 'JSON-LD rendu par le serveur : GTIN de la variante');

await navigateur.close();
console.log(echecs ? `\n${echecs} contrôle(s) en échec.` : '\nTous les contrôles passent.');
process.exit(echecs ? 1 : 0);
