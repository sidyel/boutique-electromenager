// Retour client, écarts d'encaissement, factures et avoirs (phase 6b, suite) contre la pile locale : captures à 360, 768 et
// 1440 px, contrôle de débordement et des zones tactiles, parcours complet par l'interface (livraison avec écart,
// retour partiel avec remise en stock, encaissement complémentaire, recherche, export CSV).
//
// Prérequis : pile de développement avec DEMO_ADMIN_MOT_DE_PASSE et DEMO_ADMIN_TOTP_SECRET, puis
//   cd infra/scripts/captures && npm install --no-save playwright-core
// Variables : BASE, CHROME, SORTIE, ADMIN_EMAIL, ADMIN_MOT_DE_PASSE, ADMIN_TOTP_SECRET, LARGEURS (ex. 360,768).
// La limite de commandes par adresse IP impose de lancer une largeur à la fois (et de vider Redis entre deux).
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

// --- Commandes de démonstration créées par l'API publique (paiement à la livraison) -----------------------------
const json = { 'Content-Type': 'application/json', Origin: BASE };
const accueil = await (await fetch(`${BASE}/api/accueil`)).json();
const produit = accueil.sections.flatMap((s) => s.produits).filter((p) => p.slug).sort((a, b) => (a.prix ?? 0) - (b.prix ?? 0))[0];
const detail = await (await fetch(`${BASE}/api/produits/${produit.slug}`)).json();
const suffixe = String(Date.now()).slice(-7);
let serie = 0;
async function commander(quantite, nom) {
  const telephone = `75${String(Number(suffixe) + ++serie).slice(-7)}`;
  const ajout = await fetch(`${BASE}/api/panier/lignes`, { method: 'POST', headers: json, body: JSON.stringify({ varianteId: detail.variantes[0].id, quantite }) });
  const cookie = (ajout.headers.get('set-cookie') ?? '').split(';')[0];
  const panier = await (await fetch(`${BASE}/api/panier`, { headers: { Cookie: cookie } })).json();
  const total = panier.sousTotal - (panier.remise ?? 0) + 2000;
  const r = await fetch(`${BASE}/api/commandes`, {
    method: 'POST', headers: { ...json, Cookie: cookie, 'Idempotency-Key': crypto.randomUUID() },
    body: JSON.stringify({ nomComplet: nom, telephone, modeLivraison: 'DOMICILE', zoneId: 1, ville: 'Dakar', quartier: 'Plateau',
      adresse: 'Rue 10', pointDeRepere: 'Près du marché', modePaiement: 'A_LA_LIVRAISON', totalAttendu: total }),
  });
  const corps = await r.json();
  ok(r.ok, `commande de ${nom} créée (HTTP ${r.status})`);
  return { numero: corps.numero, total };
}

const navigateur = await chromium.launch({ executablePath: CHROME, headless: true });
const LARGEURS = [
  { nom: '360', largeur: 360, hauteur: 740, mobile: true },
  { nom: '768', largeur: 768, hauteur: 1024, mobile: false },
  { nom: '1440', largeur: 1440, hauteur: 900, mobile: false },
];

const choisies = (process.env.LARGEURS ?? '').split(',').filter(Boolean);
for (const v of LARGEURS.filter((l) => choisies.length === 0 || choisies.includes(l.nom))) {
  const contexte = await navigateur.newContext({ viewport: { width: v.largeur, height: v.hauteur }, isMobile: v.mobile, hasTouch: v.mobile, acceptDownloads: true });
  const page = await contexte.newPage();
  const capturer = (nom, pleinePage = true) => page.screenshot({ path: `${SORTIE}/retour-${nom}-${v.nom}.png`, fullPage: pleinePage });

  /** Aucun défilement horizontal, aucun élément qui dépasse l'écran, boutons et liens principaux ≥ 44 px de haut. */
  async function controles(nom) {
    const debordement = await page.evaluate(() => document.documentElement.scrollWidth > document.documentElement.clientWidth);
    ok(!debordement, `${v.nom} px — ${nom} : aucun défilement horizontal`);
    const depassent = await page.evaluate(() => {
      const largeur = document.documentElement.clientWidth;
      return [...document.querySelectorAll('main *, section *')]
        .filter((e) => { const r = e.getBoundingClientRect(); return r.width > 0 && r.right > largeur + 1 && !e.closest('.cadre__nav') && !e.closest('thead'); })
        .slice(0, 3).map((e) => `${e.tagName.toLowerCase()}.${e.className}`);
    });
    ok(depassent.length === 0, `${v.nom} px — ${nom} : rien ne dépasse de l'écran ${depassent.join(', ')}`);
    const petits = await page.evaluate(() =>
      [...document.querySelectorAll('section button, section a[class*="bouton"], .adm-actions a')]
        .filter((e) => { const r = e.getBoundingClientRect(); return r.width > 0 && r.height < 43.5 && !e.matches('[class*="--sm"]'); })
        .slice(0, 3).map((e) => `${(e.textContent ?? '').trim().slice(0, 25)} (${Math.round(e.getBoundingClientRect().height)} px)`));
    ok(petits.length === 0, `${v.nom} px — ${nom} : zones tactiles ≥ 44 px ${petits.join(', ')}`);
  }

  /** Clique ; si la fenêtre de code apparaît (action sensible), saisit un code TOTP valide. */
  async function cliquerSensible(bouton, reussite) {
    await bouton.click();
    const fenetre = page.getByRole('dialog');
    const attendu = await Promise.race([
      reussite.waitFor({ timeout: 15000 }).then(() => 'ok'),
      fenetre.waitFor({ timeout: 15000 }).then(() => 'code'),
    ]).catch(() => 'rien');
    if (attendu === 'code') {
      await fenetre.getByLabel('Code à 6 chiffres').fill(await codeTotp());
      await fenetre.getByRole('button', { name: 'Confirmer' }).click();
      await reussite.waitFor({ timeout: 15000 });
      return true;
    }
    if (attendu === 'rien') throw new Error('Ni réussite ni fenêtre de code');
    return false;
  }

  async function livrer(numero, recu) {
    await page.goto(`${BASE}/admin/commandes/${numero}`, { waitUntil: 'networkidle' });
    await page.getByRole('button', { name: 'Confirmer', exact: true }).click();
    await page.getByText('Commande confirmée.').waitFor();
    await page.getByRole('button', { name: 'Livrer et encaisser' }).click();
    await page.getByLabel(/Montant encaissé/).fill(String(recu));
    await page.getByRole('button', { name: 'Enregistrer la livraison' }).click();
    await page.getByText('Livraison enregistrée.').waitFor();
  }

  const A = await commander(2, 'Aminata Sow'); // retour partiel
  const B = await commander(1, 'Ibrahima Fall'); // écart à régulariser
  const C = await commander(1, 'Khady Diouf'); // avoir de régularisation

  await page.goto(`${BASE}/admin/connexion`, { waitUntil: 'networkidle' });
  await page.getByLabel(/Adresse e-mail/).fill(EMAIL);
  await page.getByLabel(/Mot de passe/).fill(MDP);
  await page.getByRole('button', { name: /continuer/i }).click();
  await page.getByLabel(/Code de votre application/).fill(await codeTotp());
  await page.getByRole('button', { name: /se connecter/i }).click();
  await page.waitForURL(`${BASE}/admin`);

  // --- 1. Livraison avec écart, puis la fiche de la commande à 360 px --------------------------------------------
  await livrer(A.numero, A.total - 2000);
  await page.getByText(/Écart d'encaissement/).first().waitFor();
  await controles('fiche livrée avec écart');
  await capturer('fiche-livree');

  // --- 2. Retour partiel : une unité sur deux, remise en stock cochée par défaut ----------------------------------
  await page.getByRole('button', { name: 'Retour client' }).click();
  const caseStock = page.locator('input[name="stock"]');
  ok(await caseStock.isChecked(), `${v.nom} px — « Remettre en stock » est cochée par défaut`);
  await page.locator('button[aria-label^="Ajouter"]').first().click();
  await page.locator('textarea[name="motif"]').fill('Article défectueux');
  await controles('formulaire de retour');
  await capturer('formulaire');
  const valider = page.getByRole('button', { name: 'Valider le retour' });
  const reussite = page.getByText(/Retour enregistré/);
  const avecCode = await cliquerSensible(valider, reussite);
  console.log(`   (code TOTP demandé pour le retour : ${avecCode})`);
  const texteRetour = await page.getByText(/Retour enregistré/).innerText();
  ok(/remis en stock/.test(texteRetour) && /AV-/.test(texteRetour), `${v.nom} px — retour enregistré (${texteRetour.slice(0, 90)})`);
  await page.getByText('Facture et avoirs').waitFor();
  await controles('fiche après retour');
  await capturer('fiche-apres-retour');
  const stockApres = await (await fetch(`${BASE}/api/produits/${produit.slug}`)).json();
  ok(stockApres.variantes[0].id === detail.variantes[0].id, `${v.nom} px — produit toujours publié après le retour`);

  // --- 3. Écarts d'encaissement : encaissement complémentaire ------------------------------------------------------
  await livrer(B.numero, B.total - 2000);
  await livrer(C.numero, C.total - 2000);
  await page.goto(`${BASE}/admin/ecarts`, { waitUntil: 'networkidle' });
  await page.getByText(B.numero).first().waitFor();
  await controles('écarts à régulariser');
  await capturer('ecarts');
  const carteB = page.locator('article', { hasText: B.numero });
  await carteB.getByRole('button', { name: 'Encaisser le complément' }).click();
  await controles('formulaire d\'encaissement complémentaire');
  await capturer('ecart-formulaire');
  await cliquerSensible(carteB.getByRole('button', { name: 'Enregistrer' }), page.getByText(`${B.numero} : écart soldé.`));
  await page.locator('article', { hasText: B.numero }).waitFor({ state: 'detached', timeout: 10000 }).catch(() => {});
  ok((await page.locator('article', { hasText: B.numero }).count()) === 0, `${v.nom} px — l'écart soldé sort de la liste`);

  // --- 4. Régularisation par un avoir depuis la fiche (lien de la liste) -----------------------------------------
  await page.locator('article', { hasText: C.numero }).getByRole('link', { name: 'Régulariser par un avoir' }).click();
  await page.getByRole('heading', { name: /Régulariser l'écart par un avoir/ }).waitFor();
  await page.getByRole('button', { name: 'Tout rendre' }).click();
  await page.locator('textarea[name="motif"]').fill('Geste commercial');
  await capturer('ecart-avoir');
  await cliquerSensible(page.getByRole('button', { name: "Émettre l'avoir" }), page.getByText(/Avoir AV-.* émis/));

  // --- 5. Factures et avoirs : recherche, période, export CSV -----------------------------------------------------
  await page.goto(`${BASE}/admin/factures`, { waitUntil: 'networkidle' });
  await page.locator('input[name="q"]').fill(A.numero);
  await page.getByRole('button', { name: 'Rechercher' }).click();
  await page.getByText(/2 pièce\(s\)/).waitFor();
  await controles('factures et avoirs');
  await capturer('factures');
  const aujourdhui = new Date().toISOString().slice(0, 10);
  await page.locator('input[name="du"]').fill(aujourdhui);
  await page.locator('input[name="au"]').fill(aujourdhui);
  const telechargement = page.waitForEvent('download', { timeout: 30000 });
  const exportBtn = page.getByRole('button', { name: 'Exporter en CSV' });
  await exportBtn.click();
  const fenetre = page.getByRole('dialog');
  if (await fenetre.waitFor({ timeout: 4000 }).then(() => true).catch(() => false)) {
    await fenetre.getByLabel('Code à 6 chiffres').fill(await codeTotp());
    await fenetre.getByRole('button', { name: 'Confirmer' }).click();
  }
  const fichier = await telechargement;
  ok(/^pieces-comptables-.*\.csv$/.test(fichier.suggestedFilename()), `${v.nom} px — export CSV téléchargé (${fichier.suggestedFilename()})`);
  await contexte.close();
}

await navigateur.close();
console.log(echecs === 0 ? 'Tous les contrôles passent.' : `${echecs} contrôle(s) en échec.`);
process.exit(echecs === 0 ? 0 : 1);
