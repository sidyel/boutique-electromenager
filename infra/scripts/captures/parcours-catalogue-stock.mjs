// Catalogue et stock de l'administration (phase 6d) contre la pile locale : stock (réception, inventaire, ajustement, stocks
// faibles, recherche d'un code), catégories, marques, caractéristiques, collections. Captures à 360, 390, 768 et 1440 px ;
// contrôle de l'absence de défilement horizontal, des zones tactiles (44 px) et des champs (16 px) sur mobile.
// Le parcours de stock à 360 px modifie le stock d'une variante puis le remet exactement comme avant (réception +1 puis
// ajustement −1 motivé, inventaire sans écart).
//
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

// Chaque chargement de page renouvelle la session (jeton de rafraîchissement), limité à 30 par minute et par IP
// (`limitation.rafraichir-ip`) : on espace les chargements au lieu de vider Redis.
let dernierChargement = 0;
async function aller(url, options) {
  const attente = dernierChargement + 2200 - Date.now();
  if (attente > 0) await new Promise((r) => setTimeout(r, attente));
  dernierChargement = Date.now();
  return page.goto(url, options);
}

const navigateur = await chromium.launch({ executablePath: CHROME, headless: true });
const LARGEURS = [
  { nom: '360', largeur: 360, hauteur: 740, mobile: true },
  { nom: '390', largeur: 390, hauteur: 844, mobile: true },
  { nom: '768', largeur: 768, hauteur: 1024, mobile: false },
  { nom: '1440', largeur: 1440, hauteur: 900, mobile: false },
];
const ECRANS = [
  { nom: 'tableau-de-bord', chemin: '/admin', titre: 'Tableau de bord' },
  { nom: 'stock', chemin: '/admin/stock', titre: 'Stock' },
  { nom: 'categories', chemin: '/admin/categories', titre: 'Catégories' },
  { nom: 'marques', chemin: '/admin/marques', titre: 'Marques' },
  { nom: 'caracteristiques', chemin: '/admin/caracteristiques', titre: 'Caractéristiques techniques' },
  { nom: 'collections', chemin: '/admin/collections', titre: 'Collections' },
  { nom: 'codes-promo', chemin: '/admin/codes-promo', titre: 'Codes promo' },
  { nom: 'bannieres', chemin: '/admin/bannieres', titre: 'Bannières' },
  { nom: 'pages', chemin: '/admin/pages', titre: 'Pages' },
  { nom: 'articles', chemin: '/admin/articles', titre: 'Articles' },
  { nom: 'clients', chemin: '/admin/clients', titre: 'Clients' },
  { nom: 'avis', chemin: '/admin/avis', titre: 'Avis clients' },
  { nom: 'sav', chemin: '/admin/sav', titre: 'Après-vente' },
  { nom: 'conversions', chemin: '/admin/conversions', titre: 'Conversions publicitaires' },
];

// Une seule connexion pour tout le script : la session (cookie de rafraîchissement) est reprise d'un contexte au suivant.
// Le jeton de rafraîchissement tourne à chaque usage : on reprend toujours l'état du contexte qui vient de finir, jamais
// l'état d'origine (un ancien jeton serait pris pour un rejeu et révoquerait la session).
let session = null;
let connecte = false;

// Deux contextes seulement (mobile, puis ordinateur) : les largeurs d'un même type changent par setViewportSize, ce qui
// limite les relais de session (chacun fait tourner le jeton de rafraîchissement).
let contexte = null;
let page = null;
let typeCourant = null;

for (const v of LARGEURS) {
  if (typeCourant !== v.mobile) {
    if (contexte) {
      session = await contexte.storageState();
      await contexte.close();
    }
    contexte = await navigateur.newContext({
      viewport: { width: v.largeur, height: v.hauteur },
      isMobile: v.mobile,
      hasTouch: v.mobile,
      ...(session ? { storageState: session } : {}),
    });
    page = await contexte.newPage();
    typeCourant = v.mobile;
  } else {
    await page.setViewportSize({ width: v.largeur, height: v.hauteur });
  }
  const capturer = (nom) => page.screenshot({ path: `${SORTIE}/catalogue-${nom}-${v.nom}.png`, fullPage: false });
  const verifier = async (nom) => {
    const deborde = await page.evaluate(() => document.documentElement.scrollWidth > document.documentElement.clientWidth);
    if (deborde) {
      const fautifs = await page.evaluate(() => [...document.querySelectorAll('body *')]
        .filter((e) => !e.closest('.cadre__nav') && e.getBoundingClientRect().right > document.documentElement.clientWidth + 0.5)
        .slice(0, 5).map((e) => `${e.tagName}.${e.className} droite=${Math.round(e.getBoundingClientRect().right)}`));
      console.log(`   éléments qui dépassent : ${fautifs.join(' ; ')}`);
    }
    ok(!deborde, `${v.nom} px — ${nom} : aucun défilement horizontal`);
    if (!v.mobile) return;
    const defauts = await page.evaluate(() => {
      const visibles = (e) => {
        const r = e.getBoundingClientRect();
        const s = getComputedStyle(e);
        return r.width > 0 && r.height > 0 && s.visibility !== 'hidden' && s.display !== 'none';
      };
      const dansTiroir = (e) => !!e.closest('main, [role=dialog]');
      const trop_petits = [...document.querySelectorAll('main button, [role=dialog] button, main a[biBouton], main input:not([type=checkbox]), [role=dialog] input:not([type=checkbox]), main select, [role=dialog] select, main textarea')]
        .filter((e) => visibles(e) && dansTiroir(e))
        .filter((e) => e.getBoundingClientRect().height < 43.5)
        .map((e) => e.outerHTML.slice(0, 90));
      const polices = [...document.querySelectorAll('main input, [role=dialog] input, main select, [role=dialog] select, main textarea')]
        .filter(visibles)
        .filter((e) => e.type !== 'file' && parseFloat(getComputedStyle(e).fontSize) < 16)
        .map((e) => e.outerHTML.slice(0, 90));
      return { trop_petits, polices };
    });
    ok(defauts.trop_petits.length === 0, `${v.nom} px — ${nom} : zones tactiles ≥ 44 px ${defauts.trop_petits.join(' | ')}`);
    ok(defauts.polices.length === 0, `${v.nom} px — ${nom} : champs en 16 px minimum ${defauts.polices.join(' | ')}`);
  };

  if (!session && !connecte) {
    await aller(`${BASE}/admin/connexion`, { waitUntil: 'networkidle' });
    await page.getByLabel(/Adresse e-mail/).fill(EMAIL);
    await page.getByLabel(/Mot de passe/).fill(MDP);
    await page.getByRole('button', { name: /continuer/i }).click();
    await page.getByLabel(/Code de votre application/).waitFor();
    await page.getByLabel(/Code de votre application/).fill(await codeTotp());
    await page.getByRole('button', { name: /se connecter/i }).click();
    await page.waitForURL(`${BASE}/admin`);
    connecte = true;
  } else {
    await aller(`${BASE}/admin`, { waitUntil: 'networkidle' });
    ok(!page.url().includes('/connexion'), `${v.nom} px — session reprise sans nouvelle connexion`);
  }

  for (const e of ECRANS) {
    await aller(`${BASE}${e.chemin}`, { waitUntil: 'networkidle' });
    const affiche = await page.getByRole('heading', { name: e.titre, exact: true }).isVisible();
    if (!affiche) console.log(`   page actuelle : ${page.url()}`);
    ok(affiche, `${v.nom} px — ${e.nom} : écran affiché`);
    if (e.nom === 'caracteristiques') {
      // Une catégorie qui a des caractéristiques (la première de la liste qui en propose au moins une)
      const options = await page.locator('select[name=categorie] option').all();
      for (const option of options.slice(1)) {
        await page.locator('select[name=categorie]').selectOption({ value: await option.getAttribute('value') });
        await page.waitForLoadState('networkidle');
        if ((await page.locator('.def').count()) > 0) break;
      }
    }
    await capturer(e.nom);
    await verifier(e.nom);
    if (e.nom === 'tableau-de-bord') {
      // Compteurs : visibles, assez grands pour le doigt, sans texte qui déborde de sa carte
      await page.locator('a.compteur').first().waitFor();
      const cartes = await page.locator('a.compteur').evaluateAll((els) => els.map((el) => {
        const r = el.getBoundingClientRect();
        const debordes = [...el.querySelectorAll('*')].some((f) => f.getBoundingClientRect().right > r.right + 0.5 || f.scrollWidth > f.clientWidth + 1);
        return { l: Math.round(r.width), h: Math.round(r.height), debordes };
      }));
      ok(cartes.length >= 4, `${v.nom} px — tableau de bord : ${cartes.length} compteurs affichés`);
      ok(cartes.every((c) => c.l >= 44 && c.h >= 44), `${v.nom} px — tableau de bord : compteurs d'au moins 44 × 44 px`);
      ok(cartes.every((c) => !c.debordes), `${v.nom} px — tableau de bord : aucun texte ne déborde d'un compteur`);
      const graphiques = await page.locator('svg.graphique').count();
      ok(graphiques === 2, `${v.nom} px — tableau de bord : graphiques SVG dessinés (${graphiques})`);
      await page.locator('svg.graphique').first().scrollIntoViewIfNeeded();
      await capturer('tableau-de-bord-graphiques');
    }
  }

  // Fiches ouvertes : catégorie, marque, collection (premier élément de chaque liste)
  await aller(`${BASE}/admin/categories`, { waitUntil: 'networkidle' });
  if (await page.locator('.noeud__ouvrir').count()) {
    await page.locator('.noeud__ouvrir').first().click();
    await page.getByRole('heading', { name: /Modifier/ }).waitFor();
    await capturer('categorie-fiche');
    await verifier('fiche catégorie');
  }
  await aller(`${BASE}/admin/marques`, { waitUntil: 'networkidle' });
  if (await page.locator('.marque').count()) {
    await page.locator('.marque').first().click();
    await page.getByRole('heading', { name: /Modifier/ }).waitFor();
    await capturer('marque-fiche');
    await verifier('fiche marque');
  }
  await aller(`${BASE}/admin/collections`, { waitUntil: 'networkidle' });
  await page.getByRole('button', { name: 'Nouvelle collection' }).click();
  await page.getByRole('heading', { name: 'Nouvelle collection', level: 2 }).waitFor();
  await capturer('collection-fiche');
  await verifier('fiche collection');

  // Marketing (6f-1) : formulaires ouverts
  await aller(`${BASE}/admin/codes-promo`, { waitUntil: "networkidle" });
  await page.getByRole("button", { name: "Nouveau code" }).click();
  await page.getByRole("heading", { name: "Nouveau code promo", level: 2 }).waitFor();
  await capturer("code-promo-fiche");
  await verifier("fiche code promo");
  await aller(`${BASE}/admin/bannieres`, { waitUntil: "networkidle" });
  await page.getByRole("button", { name: "Nouvelle bannière" }).click();
  await page.getByRole("heading", { name: "Nouvelle bannière", level: 2 }).waitFor();
  await capturer("banniere-fiche");
  await verifier("fiche bannière");

  // Contenu (6f-2) : éditeur de page et d'article ouverts, aperçu Google visible
  await aller(`${BASE}/admin/pages`, { waitUntil: "networkidle" });
  await page.getByRole("button", { name: "Nouvelle page" }).click();
  await page.getByRole("heading", { name: "Nouvelle page", level: 2 }).waitFor();
  await capturer("page-fiche");
  await verifier("fiche page");
  await aller(`${BASE}/admin/articles`, { waitUntil: "networkidle" });
  await page.getByRole("button", { name: "Nouvel article" }).click();
  await page.getByRole("heading", { name: "Nouvel article", level: 2 }).waitFor();
  await capturer("article-fiche");
  await verifier("fiche article");

  // Relation client (6f-3) : fiche client ouverte (blocage), saisie d'une demande après-vente
  await aller(`${BASE}/admin/clients`, { waitUntil: "networkidle" });
  const premierClient = page.locator(".ligne").first();
  if (await premierClient.count()) {
    await premierClient.click();
    await page.getByRole("heading", { name: "Paiement à la livraison", level: 3 }).waitFor();
    await capturer("client-fiche");
    await verifier("fiche client");
  }
  await aller(`${BASE}/admin/sav`, { waitUntil: "networkidle" });
  await page.getByRole("button", { name: "Saisir une demande" }).click();
  await page.getByRole("heading", { name: /Saisir une demande au nom/ }).waitFor();
  await capturer("sav-nouvelle-demande");
  await verifier("saisie SAV");
  // Recherche de la commande par numéro : résultats affichés (la démo a une commande livrée)
  await page.getByLabel(/Retrouver la commande/).fill("CMD-");
  await page.locator(".recherche-commande button").click();
  await page.getByRole("list", { name: "Commandes trouvées" }).waitFor();
  await page.getByRole("list", { name: "Commandes trouvées" }).scrollIntoViewIfNeeded();
  await capturer("sav-recherche-commande");
  await verifier("recherche commande SAV");
  // Cartes remplies (données de démonstration) : liste des avis à modérer, fiche d'une demande avec photos
  await aller(`${BASE}/admin/avis`, { waitUntil: "networkidle" });
  await page.locator(".avis").first().waitFor();
  await capturer("avis-remplis");
  await verifier("avis remplis");
  await aller(`${BASE}/admin/sav`, { waitUntil: "networkidle" });
  await page.locator(".ligne").first().click();
  await page.getByRole("heading", { name: "Échanges", level: 3 }).waitFor();
  await capturer("sav-fiche");
  await verifier("fiche SAV");

  // Paramètres (6e) : chaque section sans débordement, puis un enregistrement réel (délai de livraison) remis en l'état
  await aller(`${BASE}/admin/parametres`, { waitUntil: 'networkidle' });
  ok(await page.getByRole('heading', { name: 'Paramètres du site', exact: true }).isVisible(), `${v.nom} px — paramètres : écran affiché`);
  ok(await page.getByRole('heading', { name: "Avant l'ouverture en production" }).isVisible(), `${v.nom} px — paramètres : ce qui manque pour la production est affiché`);
  await capturer('parametres');
  await verifier('paramètres');
  const SECTIONS = [
    ['identite', 'Identité'], ['coordonnees', 'Coordonnées'], ['boutique-physique', 'Boutique physique'], ['facturation', 'Facturation et TVA'],
    ['retours', 'Politique de retour'], ['livraison', 'Livraison (délai affiché)'], ['zones', 'Zones et tarifs'],
    ['paiement-livraison', 'Paiement à la livraison'], ['promesses', 'Promesses et confiance'], ['fiche-produit', 'Fiche produit'],
    ['messages', "Messages de l'équipe"], ['suivi', 'Suivi publicitaire'],
  ];
  const allerSection = async ([cle, libelle]) => {
    const choix = page.locator('select[name=section]');
    if (await choix.isVisible()) await choix.selectOption(cle);
    else await page.locator('.menu button', { hasText: libelle }).click();
    await page.waitForLoadState('networkidle');
  };
  for (const section of SECTIONS) {
    await allerSection(section);
    await page.locator('.section').evaluate((e) => e.scrollIntoView());
    await capturer(`parametres-${section[0]}`);
    await verifier(`paramètres — ${section[1]}`);
  }
  await allerSection(SECTIONS[5]);
  const delai = page.locator('input[name=delai]');
  const ancien = await delai.inputValue();
  await delai.fill('Livré à Dakar en 24 h (essai)');
  await page.getByRole('button', { name: 'Enregistrer le délai' }).click();
  await page.getByText('Paramètres enregistrés.').waitFor();
  ok(true, `${v.nom} px — paramètres : enregistrement d'une section`);
  await allerSection(SECTIONS[5]);
  await page.locator('input[name=delai]').fill(ancien);
  await page.getByRole('button', { name: 'Enregistrer le délai' }).click();
  await page.getByText('Paramètres enregistrés.').waitFor();

  // Parcours de stock au téléphone : réception, ajustement motivé, inventaire, puis retour à l'état d'origine
  if (v.nom === '360') {
    await aller(`${BASE}/admin/stock`, { waitUntil: 'networkidle' });
    const premiere = page.locator('.ligne').first();
    ok(await premiere.isVisible(), '360 px — stock : une variante est listée');
    const avant = Number((await premiere.locator('.ligne__stock').innerText()).split('\n')[0]);
    await premiere.click();
    const tiroir = page.getByRole('dialog');
    await tiroir.waitFor();
    await capturer('stock-tiroir');
    await verifier('stock — tiroir');

    // Réception de 1
    await tiroir.locator('input[name=quantite]').fill('1');
    await tiroir.getByRole('button', { name: 'Enregistrer la réception' }).click();
    await tiroir.getByText('Entrée enregistrée').waitFor();
    ok(true, '360 px — stock : réception enregistrée');
    await capturer('stock-reception');

    // Ajustement de −1 avec motif
    await tiroir.getByRole('button', { name: 'Ajustement', exact: true }).click();
    await tiroir.locator('input[name=quantite]').fill('1');
    await tiroir.getByRole('button', { name: 'Retirer', exact: true }).click();
    ok(await tiroir.getByRole('button', { name: "Enregistrer l'ajustement" }).isDisabled(), '360 px — stock : sans motif, le bouton reste inactif');
    await tiroir.getByRole('button', { name: 'Erreur de saisie' }).click();
    await tiroir.getByRole('button', { name: "Enregistrer l'ajustement" }).click();
    await tiroir.getByText('Ajustement enregistré').waitFor();
    ok(true, '360 px — stock : ajustement motivé enregistré');

    // Inventaire sans écart : on compte exactement ce que le système attend sur l'étagère
    await tiroir.getByRole('button', { name: 'Inventaire', exact: true }).click();
    const physique = Number((await tiroir.locator('.chiffres dd').nth(2).innerText()).trim());
    await tiroir.locator('input[name=quantite]').fill(String(physique));
    await tiroir.getByText('Aucun écart').waitFor();
    await capturer('stock-inventaire');
    await tiroir.getByRole('button', { name: 'Enregistrer le comptage' }).click();
    await tiroir.getByText('rien à corriger').waitFor();
    ok(true, '360 px — stock : inventaire sans écart, aucun mouvement créé');

    // Historique et retour à l'état d'origine
    await tiroir.getByRole('button', { name: "Voir l'historique" }).click();
    await tiroir.locator('.histo li').first().waitFor();
    await capturer('stock-historique');
    await tiroir.getByRole('button', { name: 'Fermer', exact: true }).click();
    const apres = Number((await page.locator('.ligne').first().locator('.ligne__stock').innerText()).split('\n')[0]);
    ok(apres === avant, `360 px — stock : retour à l'état d'origine (${avant} → ${apres})`);

    // Filtre « stock faible » et recherche d'un code
    await page.getByRole('button', { name: /^Stock faible/ }).click();
    await page.waitForLoadState('networkidle');
    await capturer('stock-faible');
    await verifier('stock — stock faible');
    await page.locator('input[name=recherche]').fill('0000000000000');
    await page.getByRole('button', { name: 'Chercher' }).click();
    await page.getByText('Aucune variante ne correspond').waitFor();
    ok(true, '360 px — stock : un code inconnu donne un message clair');
  }
}
await contexte.close();

await navigateur.close();
console.log(echecs === 0 ? 'Tous les contrôles sont passés.' : `${echecs} contrôle(s) en échec.`);
process.exit(echecs === 0 ? 0 : 1);
