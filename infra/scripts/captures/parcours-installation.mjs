// Contrôle visuel de l'installation (E2a) à 360 et 1280 px : fiche produit (case cochée / décochée, obligatoire), panier
// (zone couverte, zone avec déplacement, zone non couverte), puis admin (commande, facture, installation, zones).
// Mesure aussi : défilement horizontal, cibles tactiles < 44 px, textes coupés.
// Variables : BASE, CHROME, SORTIE, ADMIN_EMAIL, ADMIN_MOT_DE_PASSE, ADMIN_TOTP_SECRET (comme parcours-admin.mjs).
import { chromium } from 'playwright-core';
import { createHmac } from 'node:crypto';
import { existsSync, mkdirSync } from 'node:fs';

const BASE = process.env.BASE ?? 'http://localhost:8088';
const SORTIE = process.env.SORTIE ?? './sorties-e2a';
const CHROME = process.env.CHROME ?? 'C:/Program Files/Google/Chrome/Application/chrome.exe';
const EMAIL = process.env.ADMIN_EMAIL ?? 'admin@exemple.sn';
const MDP = process.env.ADMIN_MOT_DE_PASSE ?? '';
const SECRET = process.env.ADMIN_TOTP_SECRET ?? '';
if (!MDP || !SECRET) throw new Error('ADMIN_MOT_DE_PASSE et ADMIN_TOTP_SECRET sont requis');
mkdirSync(SORTIE, { recursive: true });

let constats = 0;
const note = (v, texte) => {
  console.log(`${texte}`);
  if (v) constats++;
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

// Mesures dans la page : débordement, cibles tactiles trop petites, textes coupés
async function mesurer(page, nom, largeur) {
  const r = await page.evaluate(() => {
    const visible = (e) => {
      const b = e.getBoundingClientRect();
      const s = getComputedStyle(e);
      return b.width > 0 && b.height > 0 && s.visibility !== 'hidden' && s.display !== 'none';
    };
    const petites = [];
    for (const e of document.querySelectorAll('button, a[href], input:not([type=hidden]), select, summary, [role=button]')) {
      if (!visible(e) || e.closest('footer, .lien-evitement, [class*=evitement]')) continue;
      // Une case dans un libellé cliquable : la cible est le libellé
      const cible = e.closest('label') ?? e;
      const b = cible.getBoundingClientRect();
      const enLigne = e.tagName === 'A' && getComputedStyle(e).display === 'inline' && e.closest('p, li, span');
      if (!enLigne && (b.height < 43.5 || b.width < 43.5)) {
        petites.push(`${e.tagName.toLowerCase()} « ${(e.textContent || e.getAttribute('aria-label') || e.name || '').trim().slice(0, 40)} » ${Math.round(b.width)}×${Math.round(b.height)}`);
      }
    }
    const coupes = [];
    for (const e of document.querySelectorAll('main *, header *, footer *')) {
      if (!visible(e) || e.closest('.visuellement-masque') || e.classList.contains('visuellement-masque')) continue;
      const s = getComputedStyle(e);
      if (e.scrollWidth > e.clientWidth + 1 && ['hidden', 'clip'].includes(s.overflowX) && e.clientWidth > 0) {
        coupes.push(`${e.tagName.toLowerCase()}.${String(e.className).slice(0, 30)} « ${(e.textContent || '').trim().slice(0, 40)} »`);
      }
    }
    return {
      deborde: document.documentElement.scrollWidth > document.documentElement.clientWidth,
      petites: [...new Set(petites)].slice(0, 12),
      coupes: coupes.slice(0, 8),
    };
  });
  note(r.deborde, `${r.deborde ? 'KO' : 'OK'} ${largeur} px ${nom} : ${r.deborde ? 'DÉFILEMENT HORIZONTAL' : 'pas de défilement horizontal'}`);
  for (const p of r.petites) note(true, `   cible < 44 px : ${p}`);
  for (const c of r.coupes) note(true, `   texte coupé ? ${c}`);
}

const navigateur = await chromium.launch({ executablePath: CHROME, headless: true });

// Une seule connexion admin pour tout le script (le limiteur de connexion est strict) : la session est enregistrée dans
// un storageState réutilisé par chaque contexte, et par les exécutions suivantes tant qu'elle est valide (ETAT_ADMIN).
const ETAT = process.env.ETAT_ADMIN ?? `${SORTIE}/etat-admin.json`;
async function sessionValide(chemin) {
  if (!existsSync(chemin)) return false;
  const ctx = await navigateur.newContext({ storageState: chemin });
  const p = await ctx.newPage();
  await p.goto(`${BASE}/admin`, { waitUntil: 'networkidle' });
  const valide = !p.url().includes('/admin/connexion');
  await ctx.close();
  return valide;
}
if (!(await sessionValide(ETAT))) {
  const ctx = await navigateur.newContext();
  const p = await ctx.newPage();
  await p.goto(`${BASE}/admin/connexion`, { waitUntil: 'networkidle' });
  await p.getByLabel(/Adresse e-mail/).fill(EMAIL);
  await p.getByLabel(/Mot de passe/).fill(MDP);
  await p.getByRole('button', { name: /continuer/i }).click();
  await p.getByLabel(/Code de votre application/).waitFor();
  await p.getByLabel(/Code de votre application/).fill(await codeTotp());
  await p.getByRole('button', { name: /se connecter/i }).click();
  await p.waitForURL(`${BASE}/admin`);
  await ctx.storageState({ path: ETAT });
  await ctx.close();
  console.log('Connexion admin effectuée (une seule pour tout le script).');
} else {
  console.log('Session admin réutilisée : aucune connexion consommée.');
}
const json = { 'Content-Type': 'application/json', Origin: BASE };
let numeroCommande = null;

for (const v of [
  { nom: '360', largeur: 360, hauteur: 740, mobile: true },
  { nom: '1280', largeur: 1280, hauteur: 900, mobile: false },
]) {
  // ---------------------------------------------------------------- vitrine
  const contexte = await navigateur.newContext({ viewport: { width: v.largeur, height: v.hauteur }, isMobile: v.mobile, hasTouch: v.mobile });
  const page = await contexte.newPage();
  const cap = (nom, plein = true) => page.screenshot({ path: `${SORTIE}/${nom}-${v.nom}.png`, fullPage: plein });
  const refuser = async () => {
    const refus = page.getByRole('button', { name: /^(tout )?refuser/i }).first();
    if (await refus.isVisible().catch(() => false)) await refus.click();
  };

  await page.goto(`${BASE}/produit/samsung-split-inverter-windfree`, { waitUntil: 'networkidle' });
  await refuser();
  const case_ = page.locator('.installation__saisie').first();
  await case_.waitFor();
  await case_.scrollIntoViewIfNeeded();
  await cap('fiche-decochee', false);
  await mesurer(page, 'fiche produit', v.nom);
  await case_.check();
  await page.screenshot({ path: `${SORTIE}/fiche-cochee-${v.nom}.png`, fullPage: false });
  // Barre d'achat collante : défiler sous les boutons
  await page.evaluate(() => window.scrollTo(0, 900));
  await page.waitForTimeout(500);
  await page.screenshot({ path: `${SORTIE}/fiche-barre-fixe-${v.nom}.png`, fullPage: false });
  await page.evaluate(() => window.scrollTo(0, 0));
  await page.getByRole('button', { name: /Ajouter au panier/ }).first().click();
  await page.waitForTimeout(800);
  await page.screenshot({ path: `${SORTIE}/tiroir-panier-${v.nom}.png`, fullPage: false });
  await mesurer(page, 'tiroir panier', v.nom);

  // Installation obligatoire
  await page.goto(`${BASE}/produit/midea-cassette-4-voies`, { waitUntil: 'networkidle' });
  await page.locator('.installation').first().scrollIntoViewIfNeeded();
  await page.screenshot({ path: `${SORTIE}/fiche-obligatoire-${v.nom}.png`, fullPage: false });
  await mesurer(page, 'fiche installation obligatoire', v.nom);

  // Panier : trois zones
  for (const [zone, nom] of [[1, 'zone-couverte'], [3, 'zone-deplacement'], [5, 'zone-non-couverte']]) {
    await page.goto(`${BASE}/panier`, { waitUntil: 'networkidle' });
    const choix = page.locator('select').first();
    await choix.waitFor();
    await choix.selectOption({ value: String(zone) });
    await page.waitForTimeout(900);
    await cap(`panier-${nom}`);
    await mesurer(page, `panier ${nom}`, v.nom);
  }

  // Commande réelle en zone avec déplacement (une fois, au premier passage) pour les écrans admin
  if (!numeroCommande) {
    const detail = await (await fetch(`${BASE}/api/produits/samsung-split-inverter-windfree`)).json();
    const ajout = await fetch(`${BASE}/api/panier/lignes?zone=3`, { method: 'POST', headers: json, body: JSON.stringify({ varianteId: detail.variantes[0].id, quantite: 1, avecInstallation: true }) });
    const cookie = (ajout.headers.get('set-cookie') ?? '').split(';')[0];
    const panier = await (await fetch(`${BASE}/api/panier?zone=3`, { headers: { Cookie: cookie } })).json();
    const rep = await fetch(`${BASE}/api/commandes`, {
      method: 'POST', headers: { ...json, Cookie: cookie, 'Idempotency-Key': crypto.randomUUID() },
      body: JSON.stringify({ nomComplet: 'Awa Diop', telephone: `77${Math.floor(1_000_000 + Math.random() * 9_000_000)}`, email: null, modeLivraison: 'DOMICILE', zoneId: 3,
        ville: 'Pikine', quartier: 'Thiaroye', adresse: 'Rue 10', pointDeRepere: 'Près du marché', modePaiement: 'A_LA_LIVRAISON', totalAttendu: panier.total }),
    });
    const corps = await rep.json();
    numeroCommande = corps.numero;
    console.log(`Commande de démonstration : ${numeroCommande} (HTTP ${rep.status}) ${rep.ok ? '' : JSON.stringify(corps)}`);
  }
  await contexte.close();

  // ---------------------------------------------------------------- administration
  const ctxAdmin = await navigateur.newContext({ viewport: { width: v.largeur, height: v.hauteur }, isMobile: v.mobile, hasTouch: v.mobile, storageState: ETAT });
  const admin = await ctxAdmin.newPage();
  const capA = (nom) => admin.screenshot({ path: `${SORTIE}/admin-${nom}-${v.nom}.png`, fullPage: true });
  await admin.goto(`${BASE}/admin/commandes/${numeroCommande}`, { waitUntil: 'networkidle' });
  await capA('commande');
  await mesurer(admin, 'admin commande', v.nom);
  if (v.nom === '360') {
    await admin.goto(`${BASE}/admin/commandes/${numeroCommande}`, { waitUntil: 'networkidle' });
    await admin.getByRole('button', { name: /^Confirmer/ }).click();
    await admin.waitForTimeout(1500);
    await capA('commande-apres-confirmation');
    await admin.getByRole('button', { name: /Livrer et encaisser/ }).click();
    await admin.waitForTimeout(800);
    await capA('commande-livraison');
    const montant = admin.getByLabel(/Montant/i).first();
    if (await montant.isVisible().catch(() => false)) await montant.fill('410500').catch(() => {});
    await admin.getByRole('button', { name: /^(Confirmer|Valider|Enregistrer|Encaisser)/ }).last().click().catch(() => {});
    await admin.waitForTimeout(1500);
    await capA('commande-livree');
    await admin.goto(`${BASE}/admin/factures`, { waitUntil: 'networkidle' });
    await capA('factures');
    await mesurer(admin, 'admin factures', v.nom);
  }
  await admin.goto(`${BASE}/admin/installation`, { waitUntil: 'networkidle' });
  await capA('installation');
  await mesurer(admin, 'admin installation', v.nom);
  await admin.locator('button.ligne').first().click();
  await admin.waitForTimeout(400);
  await capA('installation-prestation');
  await mesurer(admin, 'admin installation (formulaire)', v.nom);
  await admin.goto(`${BASE}/admin/parametres`, { waitUntil: 'networkidle' });
  const liste = admin.locator('select[name=section]');
  if (await liste.isVisible()) await liste.selectOption({ value: 'zones' });
  else await admin.getByRole('link', { name: /^Zones/ }).or(admin.getByRole('tab', { name: /^Zones/ })).or(admin.getByRole('button', { name: /^Zones/ })).first().click();
  await admin.waitForTimeout(700);
  await admin.locator('button.zone').nth(2).click();
  await admin.waitForTimeout(500);
  await capA('zones');
  await mesurer(admin, 'admin zones', v.nom);
  await ctxAdmin.close();
}
await navigateur.close();
console.log(`${constats} constat(s) à examiner.`);
