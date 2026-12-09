// Captures de la phase E1 à 360, 390, 768 et 1440 px, avec contrôle du défilement horizontal et des erreurs.
//
// Prérequis : pile de développement avec DEMO=1 (http://localhost:8088) et
//   cd infra/scripts/captures && npm install --no-save playwright-core
// Les identifiants de l'administrateur de démonstration sont lus dans le .env de la racine (jamais affichés).
import { chromium } from 'playwright-core';
import { mkdirSync, readFileSync } from 'node:fs';
import { codeTotp } from './totp.mjs';

const BASE = process.env.BASE ?? 'http://localhost:8088';
const SORTIE = process.env.SORTIE ?? './sorties-e1';
const CHROME = process.env.CHROME ?? 'C:/Program Files/Google/Chrome/Application/chrome.exe';
mkdirSync(SORTIE, { recursive: true });

const env = Object.fromEntries(
  readFileSync(new URL('../../../.env', import.meta.url), 'utf8')
    .split(/\r?\n/)
    .filter((l) => /^[A-Z_0-9]+=/.test(l))
    .map((l) => [l.slice(0, l.indexOf('=')), l.slice(l.indexOf('=') + 1)]),
);

let echecs = 0;
const ok = (condition, nom) => {
  if (!condition) {
    echecs++;
    console.log(`KO  ${nom}`);
  }
};

const navigateur = await chromium.launch({ executablePath: CHROME, headless: true });
let session; // session de l'administrateur, réutilisée d'une largeur à l'autre

for (const largeur of [360, 390, 768, 1440]) {
  const mobile = largeur < 768;
  const options = { viewport: { width: largeur, height: mobile ? 780 : 950 }, isMobile: mobile, hasTouch: mobile };
  const contexte = await navigateur.newContext(options);
  const page = await contexte.newPage();
  page.on('pageerror', (e) => ok(false, `${largeur} px — erreur JavaScript : ${e.message}`));

  const capturer = async (nom, entiere = true) => {
    // Les images différées se chargent au défilement : on parcourt la page avant la capture
    await page.evaluate(async () => {
      for (let y = 0; y < document.body.scrollHeight; y += 400) {
        window.scrollTo(0, y);
        await new Promise((r) => setTimeout(r, 40));
      }
      window.scrollTo(0, 0);
    });
    await page.waitForLoadState('networkidle');
    const deborde = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
    ok(deborde <= 0, `${largeur} px — ${nom} : défilement horizontal de ${deborde} px`);
    await page.screenshot({ path: `${SORTIE}/${nom}-${largeur}.png`, fullPage: entiere });
  };
  const aller = async (chemin) => {
    const reponse = await page.goto(`${BASE}${chemin}`, { waitUntil: 'networkidle' });
    ok(reponse.status() === 200, `${largeur} px — ${chemin} : ${reponse.status()}`);
  };

  await aller('/');
  const refus = page.getByRole('button', { name: /^(tout )?refuser/i }).first();
  if (await refus.isVisible()) await refus.click();
  await capturer('accueil');
  await aller('/categorie/climatiseurs');
  await capturer('categorie');
  await aller('/categorie/climatiseurs?f.puissance_cv=1,5');
  await capturer('categorie-filtree', false);
  if (largeur < 1024) {
    await page.getByRole('button', { name: /filtrer et trier/i }).click();
    await page.waitForTimeout(500);
    await page.screenshot({ path: `${SORTIE}/categorie-filtres-${largeur}.png` });
  }
  await aller('/produit/lg-split-dual-inverter');
  await capturer('fiche');
  await aller('/quelle-puissance-climatiseur');
  await page.getByLabel(/Surface/).fill('20');
  await page.getByLabel(/sous la toiture/i).check();
  const resultat = page.locator('.puissance', { hasText: '2 CV' });
  ok(await resultat.waitFor({ timeout: 5000 }).then(() => true, () => false), `${largeur} px — résultat du calculateur`);
  await capturer('calculateur');

  await aller('/produit/lg-split-dual-inverter');
  await page.getByRole('button', { name: /ajouter au panier/i }).first().click();
  await page.waitForTimeout(1500);
  await aller('/panier');
  await capturer('panier');
  await contexte.close();

  const admin = await navigateur.newContext({ ...options, storageState: session });
  const ecran = await admin.newPage();
  if (!session) {
    await ecran.goto(`${BASE}/admin`, { waitUntil: 'networkidle' });
    await ecran.getByLabel(/Adresse e-mail/).fill(env.DEMO_ADMIN_EMAIL);
    await ecran.getByLabel(/Mot de passe/).fill(env.DEMO_ADMIN_MOT_DE_PASSE);
    await ecran.getByRole('button', { name: /continuer/i }).click();
    await ecran.getByLabel(/Code de votre application/).fill(await codeTotp(env.DEMO_ADMIN_TOTP_SECRET));
    await ecran.getByRole('button', { name: /se connecter/i }).click();
    await ecran.waitForURL(`${BASE}/admin`);
  }
  for (const [chemin, nom, preparer] of [
    ['/admin/produits', 'admin-produits'],
    ['/admin/produits/1', 'admin-fiche'],
    ['/admin/parametres', 'admin-calculateur', 'calculateur'],
  ]) {
    await ecran.goto(`${BASE}${chemin}`, { waitUntil: 'networkidle' });
    if (preparer) {
      const choix = ecran.locator('select[name="section"]');
      if (await choix.isVisible()) await choix.selectOption(preparer);
      else await ecran.getByRole('button', { name: 'Calculateur de puissance' }).click();
      await ecran.waitForLoadState('networkidle');
    }
    if (nom === 'admin-fiche') {
      for (const s of await ecran.locator('details.propres summary').all()) await s.click();
    }
    const deborde = await ecran.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
    ok(deborde <= 0, `${largeur} px — ${nom} : défilement horizontal de ${deborde} px`);
    await ecran.screenshot({ path: `${SORTIE}/${nom}-${largeur}.png`, fullPage: true });
  }
  session = await admin.storageState();
  await admin.close();
  console.log(`${largeur} px : captures faites`);
}

await navigateur.close();
console.log(echecs === 0 ? 'Tous les contrôles passent.' : `${echecs} contrôle(s) en échec.`);
process.exit(echecs === 0 ? 0 : 1);
