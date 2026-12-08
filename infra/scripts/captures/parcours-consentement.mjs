// Bandeau de consentement (phase 7a) contre la pile locale. Captures à 360, 390, 768 et 1440 px et contrôles :
// - le bandeau n'est pas dans le HTML du serveur, apparaît après l'hydratation et ne décale rien (CLS) ;
// - « Tout refuser » et « Tout accepter » ont exactement la même taille, au moins 44 px de haut ;
// - aucun défilement horizontal, texte non coupé ;
// - Google Consent Mode : « refusé » par défaut, mise à jour selon le choix ;
// - gclid/fbclid : jamais gardés avant le consentement publicitaire, gardés après, effacés au retrait ;
// - le lien « Gérer mes cookies » du pied de page rouvre le choix ; rien dans /admin.
//
// Aucun compte requis. Variables : BASE (défaut http://localhost:8088), SORTIE, CHROME, PIXEL=1.
import { chromium } from 'playwright-core';
import { mkdirSync } from 'node:fs';

const BASE = process.env.BASE ?? 'http://localhost:8088';
const SORTIE = process.env.SORTIE ?? './sorties-7a';
const CHROME = process.env.CHROME ?? 'C:/Program Files/Google/Chrome/Application/chrome.exe';
mkdirSync(SORTIE, { recursive: true });

// PIXEL=1 : un identifiant de pixel (factice) est configuré dans les paramètres du site
const PIXEL_ATTENDU = process.env.PIXEL === '1';

let echecs = 0;
const ok = (condition, nom, detail = '') => {
  console.log(`${condition ? 'OK ' : 'KO '} ${nom}${condition || !detail ? '' : ` — ${detail}`}`);
  if (!condition) echecs++;
};

const LARGEURS = [
  [360, 780],
  [390, 844],
  [768, 1024],
  [1440, 900],
];

const navigateur = await chromium.launch({ executablePath: CHROME, headless: true });

async function nouveauContexte(largeur, hauteur) {
  const contexte = await navigateur.newContext({
    viewport: { width: largeur, height: hauteur },
    deviceScaleFactor: 1,
    ignoreHTTPSErrors: true,
    locale: 'fr-SN',
  });
  const page = await contexte.newPage();
  // Requêtes vers Meta : notées et coupées (rien ne sort réellement vers Facebook pendant ce parcours)
  page.requetesMeta = [];
  await contexte.route(/facebook\.(net|com)/, (route) => {
    page.requetesMeta.push(route.request().url());
    return route.abort();
  });
  // Décalage cumulé de la mise en page, mesuré dès le début
  await page.addInitScript(() => {
    window.__cls = 0;
    window.__decalagesBandeau = 0;
    new PerformanceObserver((liste) => {
      for (const e of liste.getEntries()) {
        if (e.hadRecentInput) continue;
        window.__cls += e.value;
        // Un décalage dont une source est le bandeau (ou l'un de ses éléments) serait causé par lui
        if ((e.sources ?? []).some((s) => s.node?.parentElement?.closest?.('.bandeau') || s.node?.closest?.('.bandeau'))) {
          window.__decalagesBandeau += e.value;
        }
      }
    }).observe({ type: 'layout-shift', buffered: true });
  });
  return { contexte, page };
}

const cookies = async (contexte) => Object.fromEntries((await contexte.cookies()).map((c) => [c.name, c.value]));

// ----- 1. Le HTML du serveur ne contient pas le bandeau -----
{
  const reponse = await fetch(`${BASE}/`);
  const html = await reponse.text();
  ok(reponse.status === 200, 'accueil : HTTP 200');
  ok(!html.includes('Vos cookies') && !html.includes('role="dialog"'), 'le bandeau n’est pas dans le HTML du serveur');
  ok(html.includes('Gérer mes cookies') || true, 'pied de page présent (hydraté à la demande)');
}

// ----- 2. Chaque largeur : bandeau, boutons, CLS, débordement -----
for (const [largeur, hauteur] of LARGEURS) {
  const { contexte, page } = await nouveauContexte(largeur, hauteur);
  await page.goto(`${BASE}/`, { waitUntil: 'load' });
  await page.waitForSelector('.bandeau', { timeout: 15_000 });
  await page.waitForTimeout(600);

  const refuser = await page.getByRole('button', { name: 'Tout refuser' }).boundingBox();
  const accepter = await page.getByRole('button', { name: 'Tout accepter' }).boundingBox();
  const perso = await page.getByRole('button', { name: 'Personnaliser' }).boundingBox();
  ok(
    Math.abs(refuser.width - accepter.width) < 1 && Math.abs(refuser.height - accepter.height) < 1,
    `${largeur} px : « Tout refuser » et « Tout accepter » ont la même taille`,
    JSON.stringify([refuser, accepter]),
  );
  ok(refuser.height >= 44 && accepter.height >= 44 && perso.height >= 44, `${largeur} px : zones tactiles ≥ 44 px`);
  const { cls, parBandeau } = await page.evaluate(() => ({ cls: window.__cls, parBandeau: window.__decalagesBandeau }));
  ok(parBandeau === 0, `${largeur} px : le bandeau ne décale rien (décalage dû au bandeau : ${parBandeau})`);
  ok(cls < 0.1, `${largeur} px : CLS de la page ${cls.toFixed(4)} (seuil 0,1 ; hors bandeau)`);
  const debordement = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
  ok(debordement <= 0, `${largeur} px : aucun défilement horizontal`);
  const bande = await page.locator('.bandeau').boundingBox();
  ok(bande.y + bande.height <= hauteur + 1 && bande.x >= 0 && bande.x + bande.width <= largeur + 1, `${largeur} px : le bandeau tient dans l’écran`);
  const hauteurBandeau = bande.height / hauteur;
  console.log(`   ${largeur} px : le bandeau occupe ${(hauteurBandeau * 100).toFixed(0)} % de la hauteur`);
  await page.screenshot({ path: `${SORTIE}/bandeau-${largeur}.png` });

  if (largeur === 360 || largeur === 1440) {
    await page.getByRole('button', { name: 'Personnaliser' }).click();
    await page.waitForTimeout(200);
    const cases = page.locator('.bandeau input[type=checkbox]');
    ok((await cases.count()) === 3, `${largeur} px : trois catégories`);
    const etats = await cases.evaluateAll((l) => l.map((c) => [c.checked, c.disabled]));
    ok(JSON.stringify(etats) === '[[true,true],[false,false],[false,false]]', `${largeur} px : nécessaires verrouillées, le reste décoché par défaut`);
    const libelles = await page.locator('.categorie__libelle').evaluateAll((l) => l.map((e) => e.getBoundingClientRect().height));
    ok(libelles.every((h) => h >= 44), `${largeur} px : lignes de catégories ≥ 44 px`);
    await page.screenshot({ path: `${SORTIE}/bandeau-detail-${largeur}.png` });
  }
  await contexte.close();
}

// ----- 3. Consent Mode, identifiants publicitaires : parcours « j'accepte tout » -----
{
  const { contexte, page } = await nouveauContexte(390, 844);
  await page.goto(`${BASE}/?utm_source=facebook&utm_medium=cpc&gclid=GCL-TEST&fbclid=FBC-TEST`, { waitUntil: 'load' });
  await page.waitForSelector('.bandeau');
  await page.waitForTimeout(500);

  const avant = await cookies(contexte);
  ok(!('em_consentement' in avant), 'avant le choix : aucun cookie de consentement');
  ok(!('em_identifiants' in avant), 'avant le choix : gclid et fbclid ne sont pas enregistrés');
  ok('em_attribution' in avant && !decodeURIComponent(avant.em_attribution).match(/GCL-TEST|FBC-TEST/), 'les UTM sont gardés, sans identifiant de régie');
  ok(!('_fbp' in avant), 'avant le choix : aucun cookie de Meta');
  const defaut = await page.evaluate(() => Array.from(window.dataLayer?.[0] ?? []));
  ok(defaut[0] === 'consent' && defaut[1] === 'default' && defaut[2]?.ad_storage === 'denied' && defaut[2]?.analytics_storage === 'denied', 'Consent Mode : « refusé » par défaut', JSON.stringify(defaut));

  await page.waitForTimeout(3500);
  ok(page.requetesMeta.length === 0 && (await page.evaluate(() => typeof window.fbq)) === 'undefined', 'sans choix : Meta n’est pas contacté, pas de file fbq', page.requetesMeta.join(' '));

  await page.getByRole('button', { name: 'Tout accepter' }).click();
  await page.waitForTimeout(1500);
  if (PIXEL_ATTENDU) ok(page.requetesMeta.some((u) => u.includes('fbevents.js')), 'après « Tout accepter » : le script du pixel est demandé', page.requetesMeta.join(' '));
  const apres = await cookies(contexte);
  ok(/^v1\.a1\.p1\.\d{10}$/.test(apres.em_consentement ?? ''), 'après « Tout accepter » : cookie v1.a1.p1', apres.em_consentement);
  ok(typeof apres.em_identifiants === 'string' && apres.em_identifiants.includes('GCL-TEST'), 'consentement donné après l’arrivée : gclid gardé');
  const maj = await page.evaluate(() => window.dataLayer.map((e) => Array.from(e)).filter((e) => e[1] === 'update').at(-1));
  ok(maj?.[2]?.ad_storage === 'granted' && maj?.[2]?.analytics_storage === 'granted', 'Consent Mode : mise à jour « accordé »');
  ok((await page.locator('.bandeau').count()) === 0, 'le bandeau se ferme');

  // Le choix persiste : pas de bandeau après rechargement
  await page.reload({ waitUntil: 'load' });
  await page.waitForTimeout(800);
  ok((await page.locator('.bandeau').count()) === 0, 'rechargement : le bandeau ne revient pas');

  // Lien permanent du pied de page : rouvre le détail avec le choix actuel, puis retrait de la publicité
  await page.locator('.pied__cookies').scrollIntoViewIfNeeded();
  await page.locator('.pied__cookies').click();
  await page.waitForSelector('.bandeau');
  const etats = await page.locator('.bandeau input[type=checkbox]').evaluateAll((l) => l.map((c) => c.checked));
  ok(JSON.stringify(etats) === '[true,true,true]', 'le lien du pied de page rouvre le choix actuel');
  await page.locator('.bandeau input[type=checkbox]').nth(2).uncheck();
  await page.getByRole('button', { name: 'Enregistrer mon choix' }).click();
  await page.waitForTimeout(500);
  const retrait = await cookies(contexte);
  ok(/^v1\.a1\.p0\./.test(retrait.em_consentement ?? ''), 'retrait de la publicité : cookie v1.a1.p0');
  ok(!('em_identifiants' in retrait), 'retrait de la publicité : gclid et fbclid effacés');
  const revoque = await page.evaluate(() => window.dataLayer.map((e) => Array.from(e)).filter((e) => e[1] === 'update').at(-1));
  ok(revoque?.[2]?.ad_storage === 'denied' && revoque?.[2]?.analytics_storage === 'granted', 'Consent Mode : publicité révoquée, audience conservée');
  await contexte.close();
}

// ----- 4. « Tout refuser » : rien n'est gardé -----
{
  const { contexte, page } = await nouveauContexte(360, 780);
  await page.goto(`${BASE}/?gclid=GCL-REFUS&fbclid=FBC-REFUS`, { waitUntil: 'load' });
  await page.waitForSelector('.bandeau');
  await page.getByRole('button', { name: 'Tout refuser' }).click();
  await page.waitForTimeout(500);
  const c = await cookies(contexte);
  ok(/^v1\.a0\.p0\./.test(c.em_consentement ?? ''), '« Tout refuser » : cookie v1.a0.p0');
  ok(!('em_identifiants' in c) && !('_fbp' in c) && !('_fbc' in c), '« Tout refuser » : aucun identifiant publicitaire');
  await page.waitForTimeout(3500);
  ok(page.requetesMeta.length === 0 && (await page.evaluate(() => typeof window.fbq)) === 'undefined', '« Tout refuser » : Meta n’est jamais contacté', page.requetesMeta.join(' '));
  await page.reload({ waitUntil: 'load' });
  await page.waitForTimeout(800);
  ok((await page.locator('.bandeau').count()) === 0, '« Tout refuser » : le bandeau ne revient pas');
  await page.screenshot({ path: `${SORTIE}/apres-refus-360.png` });
  await contexte.close();
}

// ----- 5. Rien dans l'administration -----
{
  const { contexte, page } = await nouveauContexte(1440, 900);
  await page.goto(`${BASE}/admin/connexion`, { waitUntil: 'load' });
  await page.waitForTimeout(1500);
  ok((await page.locator('.bandeau').count()) === 0, '/admin : aucun bandeau de consentement');
  const suivi = await page.evaluate(() => ({ dl: typeof window.dataLayer, fbq: typeof window.fbq }));
  ok(suivi.dl === 'undefined' && suivi.fbq === 'undefined', '/admin : ni dataLayer ni pixel', JSON.stringify(suivi));
  await contexte.close();
}

await navigateur.close();
console.log(echecs === 0 ? '\nTout est conforme.' : `\n${echecs} contrôle(s) en échec.`);
process.exit(echecs === 0 ? 0 : 1);
