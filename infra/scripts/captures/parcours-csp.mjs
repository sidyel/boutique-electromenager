// Violations de la CSP en observation, contre la pile locale : accueil, catégorie, fiche, panier, commande, compte et
// administration, avec le consentement accepté puis refusé.
//
// Prérequis : un identifiant Google Tag Manager (GTM-TESTCSP1) et un identifiant de pixel FACTICES dans les paramètres
// du site. Un conteneur factice n'existe pas chez Google : gtm.js est remplacé ici par un conteneur SIMULÉ qui charge
// les vraies balises GA4 et Google Ads (gtag.js). Le pixel Meta est chargé réellement.
// Variables : BASE, CHROME, CLIENT_EMAIL, CLIENT_MOT_DE_PASSE, ADMIN_EMAIL, ADMIN_MOT_DE_PASSE, ADMIN_TOTP_SECRET.
import { chromium } from 'playwright-core';
import { codeTotp } from './totp.mjs';

const BASE = process.env.BASE ?? 'http://localhost:8088';
const CHROME = process.env.CHROME ?? 'C:/Program Files/Google/Chrome/Application/chrome.exe';
const env = process.env;

const CONTENEUR_SIMULE = `
  window.dataLayer = window.dataLayer || [];
  function g() { window.dataLayer.push(arguments); }
  var s = document.createElement('script');
  s.async = true;
  s.src = 'https://www.googletagmanager.com/gtag/js?id=G-TESTCSP001';
  document.head.appendChild(s);
  g('js', new Date());
  g('config', 'G-TESTCSP001');
  g('config', 'AW-1000000000');
  g('event', 'conversion', { send_to: 'AW-1000000000/essai', value: 1000, currency: 'XOF' });
  g('event', 'purchase', { transaction_id: 'essai-csp', value: 1000, currency: 'XOF', items: [] });
`;

const violations = new Map();
const hotes = new Map();
const etapes = [];
const navigateur = await chromium.launch({ executablePath: CHROME, headless: true });

async function ouvrir(scenario) {
  const contexte = await navigateur.newContext({
    viewport: { width: 390, height: 844 },
    locale: 'fr-SN',
    // Sans « HeadlessChrome », que certaines balises ignorent
    userAgent: 'Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36',
  });
  await contexte.exposeFunction('__violationCsp', (v) => {
    const cle = `${v.directive} | ${v.bloque}`;
    const e = violations.get(cle) ?? { scenarios: new Set(), pages: new Set(), nombre: 0 };
    e.scenarios.add(scenario);
    e.pages.add(v.page);
    e.nombre++;
    violations.set(cle, e);
  });
  await contexte.addInitScript(() => {
    document.addEventListener('securitypolicyviolation', (e) => {
      let bloque = e.blockedURI;
      try {
        bloque = new URL(e.blockedURI).origin;
      } catch {
        /* « inline », « eval », « data »… */
      }
      window.__violationCsp?.({ directive: e.effectiveDirective, bloque, page: location.pathname.replace(/\/(suivi|retour)\/.*/, '/$1/…') });
    });
  });
  await contexte.route(/googletagmanager\.com\/gtm\.js/, (route) => route.fulfill({ contentType: 'application/javascript', body: CONTENEUR_SIMULE }));
  contexte.on('request', (r) => {
    const u = new URL(r.url());
    if (u.protocol.startsWith('http') && u.hostname !== new URL(BASE).hostname) {
      if (!hotes.has(u.hostname)) hotes.set(u.hostname, new Set());
      hotes.get(u.hostname).add(scenario);
    }
  });
  const page = await contexte.newPage();
  return { contexte, page };
}

// PRODUIT : fiche d'un article assez bon marché pour le paiement à la livraison (plafonné)
async function etape(scenario, nom, action) {
  try {
    await action();
    etapes.push(`OK  ${scenario} : ${nom}`);
  } catch (e) {
    etapes.push(`KO  ${scenario} : ${nom} — ${String(e.message).split('\n')[0]}`);
  }
}

const attendre = (page) => page.waitForTimeout(4000);
const visiter = async (page, chemin) => {
  const reponse = await page.goto(`${BASE}${chemin}`, { waitUntil: 'load' });
  if (!reponse.headers()['content-security-policy-report-only']) throw new Error('pas d’en-tête CSP');
  await attendre(page);
};

for (const [scenario, bouton] of [['accepté', 'Tout accepter'], ['refusé', 'Tout refuser']]) {
  const { contexte, page } = await ouvrir(scenario);
  await etape(scenario, 'accueil et choix du consentement', async () => {
    await visiter(page, '/?gclid=essai&fbclid=essai');
    await page.getByRole('button', { name: bouton }).click();
    await attendre(page);
  });
  await etape(scenario, 'catégorie', () => visiter(page, '/categorie/pc-portables'));
  await etape(scenario, 'recherche', () => visiter(page, '/recherche?q=asus'));
  await etape(scenario, 'fiche et ajout au panier', async () => {
    await visiter(page, process.env.PRODUIT ?? '/produit/asus-vivobook-15-x1504va');
    await page.getByRole('button', { name: /ajouter au panier/i }).first().click();
    await attendre(page);
  });
  await etape(scenario, 'panier', () => visiter(page, '/panier'));
  await etape(scenario, 'commande jusqu’à la confirmation', async () => {
    await visiter(page, '/commande');
    // Sur mobile, l'action principale est dans la barre du bas
    const continuer = async () => {
      await page.locator('.barre-mobile button').click();
      await page.waitForTimeout(700);
    };
    await page.getByLabel(/^\s*Nom complet/).fill('Essai Politique');
    await page.getByLabel(/^\s*Téléphone/).fill(`78 ${String(Math.floor(Math.random() * 9_000_000) + 1_000_000)}`);
    await page.getByLabel(/^\s*Adresse e-mail/).fill('essai-csp@exemple.sn');
    await continuer();
    await page.locator('#zone-commande').selectOption({ index: 1 });
    await page.getByLabel(/^\s*Ville/).fill('Dakar');
    await page.getByLabel(/^\s*Quartier/).fill('Mermoz');
    await page.locator('input[name=repere]').fill('En face de la pharmacie');
    await continuer();
    await page.locator('input[name=paiement][value=A_LA_LIVRAISON]').check();
    await continuer();
    await continuer();
    await page.waitForURL((u) => !u.pathname.endsWith('/commande'), { timeout: 20_000 });
    await attendre(page);
  });
  await etape(scenario, 'compte (connexion, tableau, commandes)', async () => {
    await visiter(page, '/connexion');
    await page.getByLabel(/^\s*Adresse e-mail/).fill(env.CLIENT_EMAIL);
    await page.getByLabel(/^\s*Mot de passe/).fill(env.CLIENT_MOT_DE_PASSE);
    await page.getByRole('button', { name: /se connecter/i }).click();
    await page.waitForURL(/\/compte/);
    await attendre(page);
    await visiter(page, '/compte/commandes');
  });
  await contexte.close();
}

// Administration : aucun suivi ni bandeau, un seul passage
{
  const scenario = 'admin';
  const { contexte, page } = await ouvrir(scenario);
  await etape(scenario, 'connexion', async () => {
    await visiter(page, '/admin/connexion');
    await page.getByLabel(/Adresse e-mail/).fill(env.ADMIN_EMAIL);
    await page.getByLabel(/Mot de passe/).fill(env.ADMIN_MOT_DE_PASSE);
    await page.getByRole('button', { name: /continuer/i }).click();
    await page.getByLabel(/Code de votre application/).fill(await codeTotp(env.ADMIN_TOTP_SECRET));
    await page.getByRole('button', { name: /se connecter/i }).click();
    await page.waitForURL(`${BASE}/admin`);
    await attendre(page);
  });
  let produit = null;
  await etape(scenario, 'liste des produits', async () => {
    await visiter(page, '/admin/produits');
    const liens = await page.locator('a[href^="/admin/produits/"]').evaluateAll((l) => l.map((a) => a.getAttribute('href')));
    produit = liens.map((h) => h.match(/^\/admin\/produits\/(\d+)/)?.[1]).find(Boolean);
  });
  for (const chemin of ['/admin/stock', '/admin/commandes', '/admin/bannieres', '/admin/categories', '/admin/parametres', '/admin/conversions', '/admin/factures', '/admin/mon-compte']) {
    await etape(scenario, chemin, () => visiter(page, chemin));
  }
  await etape(scenario, 'médias d’un produit', () => visiter(page, `/admin/produits/${produit}/medias`));
  await contexte.close();
}

await navigateur.close();
console.log(etapes.join('\n'));
console.log('\n== Hôtes externes contactés (scénarios)');
for (const [h, s] of [...hotes].sort()) console.log(`  ${h}  [${[...s].join(', ')}]`);
console.log(`\n== Violations de la CSP : ${violations.size} combinaison(s) directive | origine`);
for (const [cle, e] of [...violations].sort()) console.log(`  ${cle}  x${e.nombre}  [${[...e.scenarios].join(', ')}]  pages : ${[...e.pages].join(' ')}`);
