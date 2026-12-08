// Correction rapide sur téléphone (360 px, phase 6c) : changer un prix, changer un texte alternatif, masquer puis publier
// à nouveau un produit, avec contrôle de l'effet sur le site public. Tout est remis dans l'état d'origine à la fin.
// Mêmes prérequis et variables que parcours-produits.mjs.
import { chromium } from 'playwright-core';
import { createHmac } from 'node:crypto';
import { mkdirSync } from 'node:fs';

const BASE = process.env.BASE ?? 'http://localhost:8088';
const SORTIE = process.env.SORTIE ?? './sorties';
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
function codeTotp() {
  const compteur = Buffer.alloc(8);
  compteur.writeBigUInt64BE(BigInt(Math.floor(Date.now() / 30000)));
  const h = createHmac('sha1', base32(SECRET)).update(compteur).digest();
  const o = h[h.length - 1] & 0x0f;
  return String((h.readUInt32BE(o) & 0x7fffffff) % 1_000_000).padStart(6, '0');
}

const navigateur = await chromium.launch({ executablePath: CHROME, headless: true });
const contexte = await navigateur.newContext({ viewport: { width: 360, height: 740 }, isMobile: true, hasTouch: true });
const page = await contexte.newPage();
const photo = (nom) => page.screenshot({ path: `${SORTIE}/correction-${nom}-360.png` });
const attendreMessage = async (motif) => {
  await page.locator('.adm-info', { hasText: motif }).waitFor({ timeout: 15000 });
};
const statutPublic = async (slug) => (await page.request.get(`${BASE}/api/produits/${slug}`)).status();

// Connexion
await page.goto(`${BASE}/admin/connexion`, { waitUntil: 'networkidle' });
await page.getByLabel(/Adresse e-mail/).fill(EMAIL);
await page.getByLabel(/Mot de passe/).fill(MDP);
await page.getByRole('button', { name: /continuer/i }).click();
await page.getByLabel(/Code de votre application/).waitFor();
await page.getByLabel(/Code de votre application/).fill(codeTotp());
await page.getByRole('button', { name: /se connecter/i }).click();
await page.waitForURL(`${BASE}/admin`);

// Un produit publié qui a une image (donc un texte alternatif à corriger)
await page.goto(`${BASE}/admin/produits?statut=PUBLIE`, { waitUntil: 'networkidle' });
await page.locator('select[name=statut]').selectOption('PUBLIE');
await page.locator('article.fiche img.fiche__vignette').first().waitFor();
const carte = page.locator('article.fiche').filter({ has: page.locator('img.fiche__vignette') }).first();
const nom = (await carte.locator('.fiche__nom').innerText()).trim();
const lien = await carte.locator('.fiche__nom').getAttribute('href');
console.log(`Produit d'essai : ${nom} (${lien})`);

// 1. Prix
await page.goto(`${BASE}${lien}`, { waitUntil: 'networkidle' });
const slug = await page.locator('input[name=slug]').inputValue();
ok((await statutPublic(slug)) === 200, 'le produit est visible sur le site avant correction');
const champPrix = page.getByLabel('Prix (FCFA)').first();
await champPrix.scrollIntoViewIfNeeded();
const ancien = await champPrix.inputValue();
const nouveau = String(Number(ancien) + 1000);
await champPrix.fill(nouveau);
await photo('1-prix-saisi');
await page.getByRole('button', { name: 'Enregistrer cette variante' }).first().click();
await attendreMessage('enregistrée');
await photo('2-prix-enregistre');
await page.reload({ waitUntil: 'networkidle' });
ok((await page.getByLabel('Prix (FCFA)').first().inputValue()) === nouveau, `prix enregistré (${ancien} → ${nouveau})`);
const fiche = await (await page.request.get(`${BASE}/api/produits/${slug}`)).json();
ok(JSON.stringify(fiche).includes(nouveau), 'le nouveau prix est visible dans l’API publique (cache invalidé)');
await page.getByLabel('Prix (FCFA)').first().fill(ancien);
await page.getByRole('button', { name: 'Enregistrer cette variante' }).first().click();
await attendreMessage('enregistrée');

// 2. Texte alternatif
await page.goto(`${BASE}${lien}/medias`, { waitUntil: 'networkidle' });
const champAlt = page.getByLabel('Texte alternatif').first();
await champAlt.waitFor();
const ancienAlt = await champAlt.inputValue();
await champAlt.fill(`${ancienAlt} — vue de face`);
await photo('3-texte-alternatif-saisi');
await page.getByRole('button', { name: 'Enregistrer le texte' }).first().click();
await attendreMessage('Texte alternatif enregistré');
await photo('4-texte-alternatif-enregistre');
await page.reload({ waitUntil: 'networkidle' });
ok((await page.getByLabel('Texte alternatif').first().inputValue()) === `${ancienAlt} — vue de face`, 'texte alternatif enregistré');
await page.getByLabel('Texte alternatif').first().fill(ancienAlt);
await page.getByRole('button', { name: 'Enregistrer le texte' }).first().click();
await attendreMessage('Texte alternatif enregistré');

// 3. Masquer puis publier depuis la liste, sans ouvrir la fiche
await page.goto(`${BASE}/admin/produits`, { waitUntil: 'networkidle' });
await page.locator('input[type=search]').fill(nom);
await page.getByRole('button', { name: 'Chercher' }).click();
const cible = page.locator('article.fiche').filter({ hasText: nom }).first();
await cible.getByRole('button', { name: 'Masquer' }).waitFor();
await cible.getByRole('button', { name: 'Masquer' }).click();
await attendreMessage('masqué');
await photo('5-masque');
ok((await statutPublic(slug)) === 404, 'masqué : la page produit répond 404 sur le site');
await page.locator('article.fiche').filter({ hasText: nom }).first().getByRole('button', { name: 'Publier' }).click();
await attendreMessage('publié');
await photo('6-republie');
ok((await statutPublic(slug)) === 200, 'republié : la page produit répond de nouveau 200');

await navigateur.close();
console.log(echecs === 0 ? 'Tous les contrôles passent.' : `${echecs} contrôle(s) en échec.`);
process.exit(echecs === 0 ? 0 : 1);
