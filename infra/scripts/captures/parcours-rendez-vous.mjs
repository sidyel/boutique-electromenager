// Contrôle visuel des rendez-vous (E2b) à 360 et 1280 px : tunnel (« plus tard » et créneau choisi), page de suivi,
// lien des e-mails, compte client, e-mail de rappel (Mailpit), planning admin, listes et réglage des capacités.
// Variables : BASE, MAILPIT, CHROME, SORTIE, CLIENT_EMAIL, CLIENT_MOT_DE_PASSE, ADMIN_* (voir outils.mjs),
// ETAPE=parcours (défaut) ou rappel (après avoir activé la tâche de rappel, voir lancer-rendez-vous.sh).
import { chromium } from 'playwright-core';
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { BASE, bilan, mesurer, ouvrirAdmin, fermerAdmin } from './outils.mjs';

const MAILPIT = process.env.MAILPIT ?? 'http://localhost:8035';
const SORTIE = process.env.SORTIE ?? './sorties-e2b';
const CHROME = process.env.CHROME ?? 'C:/Program Files/Google/Chrome/Application/chrome.exe';
const CLIENT = process.env.CLIENT_EMAIL ?? '';
const MDP_CLIENT = process.env.CLIENT_MOT_DE_PASSE ?? '';
const ETAPE = process.env.ETAPE ?? 'parcours';
mkdirSync(SORTIE, { recursive: true });
const ETAT = `${SORTIE}/etat-admin.json`;
const COMMANDES = `${SORTIE}/commandes.json`;

const FORMATS = [
  { nom: '360', viewport: { width: 360, height: 740 }, isMobile: true, hasTouch: true },
  { nom: '1280', viewport: { width: 1280, height: 900 }, isMobile: false, hasTouch: false },
];
const navigateur = await chromium.launch({ executablePath: CHROME, headless: true });
const contexteDe = (f) => ({ viewport: f.viewport, isMobile: f.isMobile, hasTouch: f.hasTouch });

async function capturer(page, nom, f, plein = true) {
  await page.evaluate(() => scrollTo(0, 0));
  await page.waitForTimeout(300);
  await page.screenshot({ path: `${SORTIE}/${nom}-${f.nom}.png`, fullPage: plein });
  await mesurer(page, nom, f.nom);
}

async function refuserCookies(page) {
  const refus = page.getByRole('button', { name: /^(tout )?refuser/i }).first();
  if (await refus.isVisible().catch(() => false)) await refus.click();
}

/** Passe une commande avec installation par l'interface ; choisit un créneau ou « plus tard ». */
async function commander(page, f, choisirUnCreneau) {
  await page.goto(`${BASE}/produit/samsung-split-inverter-windfree`, { waitUntil: 'networkidle' });
  await refuserCookies(page);
  await page.locator('.installation__saisie').first().check();
  await page.getByRole('button', { name: /Ajouter au panier/ }).first().click();
  await page.waitForTimeout(1200);
  await page.goto(`${BASE}/commande`, { waitUntil: 'networkidle' });
  // sur mobile, l'action principale est dans la barre du bas
  const continuer = () => page.locator('.etape--ouverte .etape__suite:visible, .barre-mobile button:visible').first().click();
  const remplir = async (libelle, valeur) => {
    const champ = page.getByLabel(libelle).first();
    await champ.fill(valeur);
  };
  await remplir(/^\s*Nom complet/, 'Awa Diop');
  // un numéro par commande : les commandes à la livraison non confirmées sont limitées par numéro
  await remplir(/^\s*Téléphone/, `77${Math.floor(1_000_000 + Math.random() * 9_000_000)}`);
  await remplir(/^\s*Adresse e-mail/, CLIENT);
  await continuer();
  await page.locator('#zone-commande').selectOption({ value: '1' });
  await remplir(/^\s*Quartier/, 'Médina');
  await remplir(/^\s*Adresse(?! e-mail)/, 'Rue 10 x 11');
  await page.locator('bi-selecteur-creneau .creneau').first().waitFor();
  await capturer(page, 'tunnel-plus-tard', f);
  if (choisirUnCreneau) {
    await page.locator('bi-selecteur-creneau .creneau:not([disabled])').nth(1).click();
    await capturer(page, 'tunnel-creneau-choisi', f);
  }
  await continuer();
  await page.locator('input[value="A_LA_LIVRAISON"]').check();
  await continuer();
  await capturer(page, choisirUnCreneau ? 'tunnel-recap-creneau' : 'tunnel-recap-plus-tard', f);
  await continuer();
  await page.waitForURL(/\/suivi\//, { timeout: 30000 });
  await page.locator('bi-bloc-rendez-vous .rdv').waitFor();
  const numero = (await page.locator('.suivi__numero').first().innerText()).trim();
  return { numero, suivi: page.url().split('?')[0] };
}

if (ETAPE === 'parcours') {
  const commandes = {};
  for (const f of FORMATS) {
    const contexte = await navigateur.newContext(contexteDe(f));
    const page = await contexte.newPage();
    await page.goto(`${BASE}/connexion`, { waitUntil: 'networkidle' });
    await refuserCookies(page);
    await page.getByLabel(/^\s*Adresse e-mail/).fill(CLIENT);
    await page.getByLabel(/^\s*Mot de passe/).fill(MDP_CLIENT);
    await page.getByRole('button', { name: /se connecter/i }).click();
    await page.waitForURL(/\/compte/);

    const choisie = await commander(page, f, true);
    await capturer(page, 'suivi-prevu', f);
    const plusTard = await commander(page, f, false);
    await capturer(page, 'suivi-a-fixer', f);
    commandes[f.nom] = { choisie: choisie.numero, plusTard: plusTard.numero };
    console.log(`${f.nom} px : ${choisie.numero} (créneau choisi), ${plusTard.numero} (plus tard)`);

    await page.goto(`${BASE}/compte/commandes/${choisie.numero}`, { waitUntil: 'networkidle' });
    await page.locator('bi-bloc-rendez-vous .rdv').waitFor();
    await capturer(page, 'compte-prevu', f);
    await page.getByRole('button', { name: 'Changer de date' }).click();
    await capturer(page, 'compte-changer', f);
    await contexte.close();

    const { ctx, page: admin } = await ouvrirAdmin(navigateur, ETAT, contexteDe(f));
    await admin.goto(`${BASE}/admin/rendez-vous`, { waitUntil: 'networkidle' });
    await capturer(admin, 'admin-planning', f);
    await admin.getByRole('button', { name: 'Déplacer ou annuler' }).first().click();
    await admin.locator('bi-rdv-commande').getByRole('button', { name: /^(Déplacer|Fixer le rendez-vous)$/ }).click();
    await admin.waitForTimeout(500);
    await capturer(admin, 'admin-deplacer', f);
    await admin.getByRole('button', { name: /^À fixer/ }).click();
    await capturer(admin, 'admin-a-fixer', f);
    await admin.goto(`${BASE}/admin/commandes/${plusTard.numero}`, { waitUntil: 'networkidle' });
    await admin.locator('bi-rdv-commande').getByRole('button', { name: 'Fixer le rendez-vous' }).click();
    await capturer(admin, 'admin-commande-fixer', f);
    // le premier créneau proposé à l'équipe est sous les 48 h : confirmation demandée (on ne force pas)
    await admin.locator('bi-rdv-commande bi-selecteur-creneau .creneau').first().click();
    await admin.locator('bi-rdv-commande').getByRole('button', { name: /^Enregistrer :/ }).click();
    await admin.getByRole('button', { name: 'Forcer ce créneau' }).waitFor();
    await capturer(admin, 'admin-forcer', f);

    await admin.goto(`${BASE}/admin/disponibilites`, { waitUntil: 'networkidle' });
    const demain = new Date(Date.now() + (f.nom === '360' ? 5 : 6) * 86_400_000).toISOString().slice(0, 10);
    await admin.locator('input[name=date]').fill(demain);
    await admin.locator('input[name=capacite]').fill('4');
    await admin.locator('input[name=motif]').fill('Deux techniciens absents');
    await admin.getByRole('button', { name: /Enregistrer l’exception/ }).click();
    await admin.getByText('Exception enregistrée.').waitFor();
    await admin.locator('input[name=dateFermee]').fill('2027-05-16');
    await admin.locator('input[name=libelle]').fill(`Tabaski (essai ${f.nom})`);
    await admin.getByRole('button', { name: 'Fermer ce jour' }).click();
    await admin.getByText('Jour fermé.').waitFor();
    await capturer(admin, 'admin-capacites', f);
    await fermerAdmin(ctx, ETAT);
  }
  writeFileSync(COMMANDES, JSON.stringify(commandes));
} else {
  // L'e-mail de rappel tel que reçu (Mailpit), et la liste « à appeler »
  const attendue = JSON.parse(readFileSync(COMMANDES, 'utf8'))['360'].choisie;
  let message = null;
  for (let i = 0; i < 90 && !message; i++) {
    const liste = await (await fetch(`${MAILPIT}/api/v1/search?query=${encodeURIComponent(`subject:"installation demain : commande ${attendue}"`)}`)).json();
    message = liste.messages?.[0] ?? null;
    if (!message) await new Promise((r) => setTimeout(r, 2000));
  }
  if (!message) throw new Error('Aucun e-mail de rappel dans Mailpit');
  const detail = await (await fetch(`${MAILPIT}/api/v1/message/${message.ID}`)).json();
  const lien = detail.HTML.match(/https?:\/\/[^"'\s<>]*\/rendez-vous\/[0-9]+\.[A-Za-z0-9_-]+/)?.[0];
  console.log(`Rappel : « ${detail.Subject} » ; lien de rendez-vous ${lien ? 'présent' : 'ABSENT'}`);
  for (const f of FORMATS) {
    const contexte = await navigateur.newContext(contexteDe(f));
    const page = await contexte.newPage();
    await page.setContent(detail.HTML, { waitUntil: 'load' });
    await capturer(page, 'email-rappel', f);
    if (lien) {
      await page.goto(lien.replace(/^https?:\/\/[^/]+/, BASE), { waitUntil: 'networkidle' });
      await page.locator('bi-bloc-rendez-vous .rdv').waitFor();
      await capturer(page, 'lien-email', f);
    }
    await contexte.close();
    const { ctx, page: admin } = await ouvrirAdmin(navigateur, ETAT, contexteDe(f));
    await admin.goto(`${BASE}/admin/rendez-vous`, { waitUntil: 'networkidle' });
    await admin.getByRole('button', { name: /^À appeler/ }).click();
    await capturer(admin, 'admin-a-appeler', f);
    await fermerAdmin(ctx, ETAT);
  }
}
await navigateur.close();
console.log(`${bilan.connexions} connexion(s) admin consommée(s) ; ${bilan.constats} constat(s) à examiner.`);
