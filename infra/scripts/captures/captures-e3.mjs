// Contrôle visuel des packs (E3) à 360 et 1280 px contre la pile de démonstration : liste, fiche, rayon, recherche,
// panier, tunnel, suivi, administration (pack, aperçu de la ventilation, commande) et facture PDF.
// Variables : BASE, CHROME, SORTIE, ADMIN_* (voir outils.mjs). Chaque passage crée deux commandes d'essai.
import { chromium } from 'playwright-core';
import { mkdirSync } from 'node:fs';
import { BASE, bilan, mesurer, note, ouvrirAdmin, fermerAdmin } from './outils.mjs';

const SORTIE = process.env.SORTIE ?? './sorties-e3';
const CHROME = process.env.CHROME ?? 'C:/Program Files/Google/Chrome/Application/chrome.exe';
mkdirSync(SORTIE, { recursive: true });
const ETAT = `${SORTIE}/etat-admin.json`;
const FORMATS = [
  { nom: '360', viewport: { width: 360, height: 740 }, isMobile: true, hasTouch: true },
  { nom: '1280', viewport: { width: 1280, height: 900 }, isMobile: false, hasTouch: false },
];
const navigateur = await chromium.launch({ executablePath: CHROME, headless: true });

async function capturer(page, nom, f) {
  await page.evaluate(() => scrollTo(0, 0));
  await page.waitForTimeout(500);
  await page.screenshot({ path: `${SORTIE}/${nom}-${f.nom}.png`, fullPage: true });
  await mesurer(page, nom, f.nom);
}

const commandes = [];
for (const f of FORMATS) {
  const contexte = await navigateur.newContext({ viewport: f.viewport, isMobile: f.isMobile, hasTouch: f.hasTouch });
  const page = await contexte.newPage();
  page.setDefaultTimeout(30_000);
  page.on('pageerror', (e) => note(true, `KO erreur de page : ${e.message}`));
  const aller = async (chemin) => {
    await page.goto(`${BASE}${chemin}`, { waitUntil: 'networkidle' });
    const refus = page.getByRole('button', { name: /^(tout )?refuser/i }).first();
    if (await refus.isVisible().catch(() => false)) await refus.click();
  };
  const continuer = () => page.locator('.etape--ouverte .etape__suite:visible, .barre-mobile button:visible').first().click();

  await aller('/packs');
  await capturer(page, 'liste-packs', f);
  await aller('/categorie/split-mural');
  await capturer(page, 'rayon', f);
  await aller('/recherche?q=cuisine');
  await capturer(page, 'recherche', f);
  await aller('/pack/pack-climatisation-chambre');
  await capturer(page, 'fiche-pack', f);
  const ajout = page.waitForResponse((r) => r.url().includes('/api/panier/packs'));
  await page.getByRole('button', { name: /Ajouter au panier/ }).click();
  await ajout;
  await page.waitForTimeout(800);
  await page.screenshot({ path: `${SORTIE}/tiroir-${f.nom}.png` });
  await aller('/panier');
  await page.locator('bi-ligne-pack').waitFor();
  await capturer(page, 'panier', f);

  await page.locator('a[href="/commande"]:visible').first().click();
  await page.waitForURL(/\/commande/);
  await page.getByLabel(/^\s*Nom complet/).first().fill('Awa Diop');
  await page.getByLabel(/^\s*Téléphone/).first().fill(`77${Math.floor(1_000_000 + Math.random() * 9_000_000)}`);
  await continuer();
  await page.locator('#zone-commande').selectOption({ index: 1 });
  await page.getByLabel(/^\s*Quartier/).first().fill('Médina');
  await page.getByLabel(/^\s*Adresse(?! e-mail)/).first().fill('Rue 10 x 11');
  await page.locator('bi-selecteur-creneau .creneau:not([disabled])').first().click();
  await capturer(page, 'tunnel-livraison', f);
  await continuer();
  await page.locator('input[value="A_LA_LIVRAISON"]').check();
  await continuer();
  const recap = page.locator('.recap__details');
  if (!(await recap.getAttribute('open').then((v) => v !== null))) await recap.locator('summary').click();
  await capturer(page, 'tunnel-confirmation', f);
  await continuer();
  await page.waitForURL(/\/suivi\//);
  await page.locator('.totaux__total dd').waitFor();
  commandes.push({
    numero: (await page.locator('.suivi__numero').first().innerText()).trim(),
    total: (await page.locator('.totaux__total dd').textContent()).replace(/\D/g, ''),
  });
  await capturer(page, 'suivi', f);
  await contexte.close();
}

let i = 0;
for (const f of FORMATS) {
  const { ctx, page } = await ouvrirAdmin(navigateur, ETAT, { viewport: f.viewport, isMobile: f.isMobile, hasTouch: f.hasTouch, acceptDownloads: true });
  page.setDefaultTimeout(30_000);
  await page.goto(`${BASE}/admin/packs`, { waitUntil: 'networkidle' });
  await capturer(page, 'admin-liste', f);
  await page.locator('button.ligne', { hasText: 'Pack climatisation chambre' }).click();
  await page.locator('#titre-apercu').waitFor();
  await capturer(page, 'admin-pack', f);

  const commande = commandes[i++];
  await page.goto(`${BASE}/admin/commandes/${commande.numero}`, { waitUntil: 'networkidle' });
  const confirmer = page.getByRole('button', { name: 'Confirmer', exact: true });
  await confirmer.click();
  await page.getByRole('button', { name: 'Livrer et encaisser' }).click();
  await page.getByLabel(/Montant encaissé/).fill(commande.total);
  await page.getByRole('button', { name: 'Enregistrer la livraison' }).click();
  await page.getByRole('button', { name: 'Télécharger le PDF' }).first().waitFor();
  await capturer(page, 'admin-commande', f);
  if (f.nom === '1280') {
    const attente = page.waitForEvent('download');
    await page.getByRole('button', { name: 'Télécharger le PDF' }).first().click();
    await (await attente).saveAs(`${SORTIE}/facture.pdf`);
  }
  await page.goto(`${BASE}/admin`, { waitUntil: 'networkidle' });
  await page.locator('#t-packs').waitFor();
  await capturer(page, 'tableau-de-bord', f);
  await fermerAdmin(ctx, ETAT);
}

await navigateur.close();
console.log(`${bilan.constats} constat(s), ${bilan.connexions} connexion(s) admin ; commandes ${commandes.map((c) => c.numero).join(', ')}`);
