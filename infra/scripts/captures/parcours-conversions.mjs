// Conversions publicitaires dans l'administration (phase 7c) contre la pile locale : réglage du nom de la conversion
// Google Ads, écran des conversions, export du fichier d'import (code TOTP). Captures à 360, 390, 768 et 1440 px,
// contrôle de débordement et des zones tactiles.
//
// Prérequis : pile de développement avec DEMO_ADMIN_MOT_DE_PASSE et DEMO_ADMIN_TOTP_SECRET.
// Variables : BASE, CHROME, SORTIE, ADMIN_EMAIL, ADMIN_MOT_DE_PASSE, ADMIN_TOTP_SECRET.
// Le script enregistre un nom de conversion dans les paramètres : à effacer ensuite sur une base à conserver.
import { chromium } from 'playwright-core';
import { createHmac } from 'node:crypto';
import { mkdirSync, readFileSync } from 'node:fs';

const BASE = process.env.BASE ?? 'http://localhost:8088';
const SORTIE = process.env.SORTIE ?? './sorties-7c';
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

// 1. Réglage du nom de la conversion (avec la devise et le délai d'alerte)
await aller('/admin/parametres');
const champ = page.getByLabel(/nom de la conversion importée/);
await page.locator('.menu button', { hasText: /suivi/i }).click();
await champ.waitFor({ timeout: 15000 });
await champ.fill('Achat à la livraison');
await page.getByRole('button', { name: 'Enregistrer le suivi' }).click();
await page.waitForTimeout(1200);
const dialogue = page.getByRole('dialog');
if (await dialogue.isVisible().catch(() => false)) {
  await dialogue.getByLabel('Code à 6 chiffres').fill(await codeTotp());
  await dialogue.getByRole('button', { name: 'Confirmer' }).click();
  await page.waitForTimeout(1200);
}
for (const [l, h] of [[360, 780], [390, 844], [768, 1024], [1440, 900]]) {
  await page.setViewportSize({ width: l, height: h });
  await page.waitForTimeout(300);
  const section = page.locator('bi-section-suivi');
  await controles(l, 'réglages de suivi', section);
  await section.screenshot({ path: `${SORTIE}/reglages-suivi-${l}.png` });
}

// 2. Compteur du tableau de bord
await aller('/admin');
const compteur = page.locator('[data-code="CONVERSIONS_EN_ECHEC"]');
await compteur.waitFor({ timeout: 15000 });
for (const [l, h] of [[360, 780], [390, 844], [768, 1024], [1440, 900]]) {
  await page.setViewportSize({ width: l, height: h });
  await page.waitForTimeout(300);
  await controles(l, 'tableau de bord', page.locator('bi-tableau-de-bord .compteurs'));
  await page.locator('bi-tableau-de-bord .compteurs').screenshot({ path: `${SORTIE}/tableau-de-bord-${l}.png` });
}

// 3. Écran des conversions et export
await aller('/admin/conversions');
await page.getByRole('heading', { name: 'Conversions publicitaires' }).waitFor({ timeout: 15000 });
for (const [l, h] of [[360, 780], [390, 844], [768, 1024], [1440, 900]]) {
  await page.setViewportSize({ width: l, height: h });
  await page.waitForTimeout(300);
  await controles(l, 'conversions', page.locator('bi-conversions-admin'));
  await page.screenshot({ path: `${SORTIE}/conversions-${l}.png`, fullPage: true });
}
const aujourdhui = new Date().toISOString().slice(0, 10);
const debut = new Date(Date.now() - 30 * 86400000).toISOString().slice(0, 10);
await page.locator('input[name="du"]').fill(debut);
await page.locator('input[name="au"]').fill(aujourdhui);
const telechargement = page.waitForEvent('download', { timeout: 60000 });
await page.getByRole('button', { name: 'Télécharger le fichier' }).click();
if (await dialogue.waitFor({ timeout: 5000 }).then(() => true).catch(() => false)) {
  await dialogue.getByLabel('Code à 6 chiffres').fill(await codeTotp());
  await dialogue.getByRole('button', { name: 'Confirmer' }).click();
}
const fichier = await telechargement;
const contenu = readFileSync(await fichier.path(), 'utf8').split('\r\n');
ok(/^conversions-google-ads-.*\.csv$/.test(fichier.suggestedFilename()), `export téléchargé (${fichier.suggestedFilename()})`);
ok(contenu[0] === 'Parameters:TimeZone=Africa/Dakar' && contenu[1].startsWith('Google Click ID,Conversion Name,Conversion Time'), 'en-tête du fichier conforme');
console.log(contenu.slice(0, 4).join('\n'));

await navigateur.close();
console.log(echecs === 0 ? 'Tous les contrôles passent.' : `${echecs} contrôle(s) en échec.`);
process.exit(echecs === 0 ? 0 : 1);
