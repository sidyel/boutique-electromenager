// Écran de confirmation des commandes à la livraison (phase 6b) contre la pile locale : captures à 360, 390, 768 et 1440 px,
// contrôles tactiles (zones de 44 px, actions visibles sans défilement, liens tel: et wa.me), annulation avec motif,
// passage à la commande suivante.
//
// Prérequis : pile de développement avec DEMO_ADMIN_MOT_DE_PASSE et DEMO_ADMIN_TOTP_SECRET, puis
//   cd infra/scripts/captures && npm install --no-save playwright-core
// Variables : BASE, CHROME, SORTIE, ADMIN_EMAIL, ADMIN_MOT_DE_PASSE, ADMIN_TOTP_SECRET.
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

// --- Commandes de démonstration : deux au même numéro (la première sera annulée « injoignable »), une autre ---------
const json = { 'Content-Type': 'application/json', Origin: BASE };
const accueil = await (await fetch(`${BASE}/api/accueil`)).json();
const produit = accueil.sections.flatMap((s) => s.produits).filter((p) => p.slug).sort((a, b) => (a.prix ?? 0) - (b.prix ?? 0))[0];
const detail = await (await fetch(`${BASE}/api/produits/${produit.slug}`)).json();
const suffixe = String(Date.now()).slice(-7);
async function commander(telephone, nom) {
  const ajout = await fetch(`${BASE}/api/panier/lignes`, { method: 'POST', headers: json, body: JSON.stringify({ varianteId: detail.variantes[0].id, quantite: 1 }) });
  const cookie = (ajout.headers.get('set-cookie') ?? '').split(';')[0];
  const panier = await (await fetch(`${BASE}/api/panier`, { headers: { Cookie: cookie } })).json();
  const r = await fetch(`${BASE}/api/commandes`, {
    method: 'POST', headers: { ...json, Cookie: cookie, 'Idempotency-Key': crypto.randomUUID() },
    body: JSON.stringify({ nomComplet: nom, telephone, modeLivraison: 'DOMICILE', zoneId: 1, ville: 'Dakar', quartier: 'Plateau',
      adresse: 'Rue 10', pointDeRepere: 'Près du marché', modePaiement: 'A_LA_LIVRAISON', totalAttendu: panier.sousTotal - (panier.remise ?? 0) + 2000 }),
  });
  const corps = await r.json();
  ok(r.ok, `commande de ${nom} créée (HTTP ${r.status})`);
  return corps.numero;
}
const tel1 = `77${suffixe}`;
const premiere = await commander(tel1, 'Moussa Ndiaye');
const seconde = await commander(`78${suffixe}`, 'Fatou Sall');
const troisieme = await commander(tel1, 'Moussa Ndiaye');

const navigateur = await chromium.launch({ executablePath: CHROME, headless: true });
const LARGEURS = [
  { nom: '360', largeur: 360, hauteur: 740, mobile: true },
  { nom: '390', largeur: 390, hauteur: 844, mobile: true },
  { nom: '768', largeur: 768, hauteur: 1024, mobile: false },
  { nom: '1440', largeur: 1440, hauteur: 900, mobile: false },
];

let seeded = false;
for (const v of LARGEURS) {
  const contexte = await navigateur.newContext({ viewport: { width: v.largeur, height: v.hauteur }, isMobile: v.mobile, hasTouch: v.mobile });
  const page = await contexte.newPage();
  const capturer = (nom) => page.screenshot({ path: `${SORTIE}/confirmation-${nom}-${v.nom}.png`, fullPage: false });
  const debordement = () => page.evaluate(() => document.documentElement.scrollWidth > document.documentElement.clientWidth);

  await page.goto(`${BASE}/admin/connexion`, { waitUntil: 'networkidle' });
  await page.getByLabel(/Adresse e-mail/).fill(EMAIL);
  await page.getByLabel(/Mot de passe/).fill(MDP);
  await page.getByRole('button', { name: /continuer/i }).click();
  await page.getByLabel(/Code de votre application/).fill(await codeTotp());
  await page.getByRole('button', { name: /se connecter/i }).click();
  await page.waitForURL(`${BASE}/admin`);

  await page.goto(`${BASE}/admin/commandes/a-confirmer`, { waitUntil: 'networkidle' });
  await page.getByRole('button', { name: 'Confirmer' }).waitFor();
  ok(!(await debordement()), `${v.nom} px — aucun défilement horizontal`);
  await capturer('ecran');

  // Actions principales visibles sans défilement, au pouce
  const boite = await page.getByRole('button', { name: 'Confirmer' }).boundingBox();
  ok(boite && boite.y + boite.height <= v.hauteur && boite.height >= 44, `${v.nom} px — « Confirmer » visible sans défilement, hauteur ≥ 44 px (${boite?.height})`);
  for (const nom of ['Annuler', 'Appeler', 'WhatsApp']) {
    const el = nom === 'Annuler' ? page.getByRole('button', { name: nom, exact: true }) : page.getByRole('link', { name: nom });
    const b = await el.boundingBox();
    ok(b && b.height >= 44 && b.width >= 44, `${v.nom} px — « ${nom} » ≥ 44 × 44 px`);
  }
  const appel = await page.getByRole('link', { name: 'Appeler' }).getAttribute('href');
  const wa = await page.getByRole('link', { name: 'WhatsApp' }).getAttribute('href');
  ok(appel?.startsWith('tel:+221'), `${v.nom} px — lien tel: (${appel})`);
  ok(wa?.startsWith('https://wa.me/221') && wa.includes('?text='), `${v.nom} px — lien wa.me avec message prérempli`);

  if (!seeded) {
    // Première largeur : annulation « client injoignable » de la première commande, puis la suivante s'affiche
    seeded = true;
    const texte = await page.locator('main, body').first().innerText();
    ok(texte.includes(premiere), `${v.nom} px — la plus ancienne commande est affichée en premier (${premiere})`);
    await page.getByRole('button', { name: 'Annuler', exact: true }).click();
    await page.getByLabel('Client injoignable').check();
    await capturer('annulation');
    await page.getByRole('button', { name: 'Annuler la commande' }).click();
    await page.getByText(`Commande ${premiere} annulée.`).waitFor();
    await page.getByText(seconde).first().waitFor({ timeout: 10000 }).catch(() => {});
    const apres = await page.locator('main, body').first().innerText();
    ok(apres.includes(seconde), `${v.nom} px — la commande suivante s'affiche sans quitter l'écran (${seconde})`);
    // On confirme la seconde : la troisième, du même numéro que l'annulée, doit alerter
    await page.getByRole('button', { name: 'Confirmer' }).click();
    await page.getByText(`Commande ${seconde} confirmée.`).waitFor();
    await page.getByText(troisieme).first().waitFor();
    const alerte = await page.locator('p.adm-alerte', { hasText: /autre\(s\) commande\(s\)/ }).first().innerText();
    ok(/injoignable/.test(alerte), `${v.nom} px — l'historique du numéro signale l'injoignable (${alerte.replace(/\s+/g, ' ').slice(0, 80)})`);
    await capturer('historique');
  } else {
    const alerte = await page.locator('p.adm-alerte', { hasText: /autre\(s\) commande\(s\)/ }).first().innerText().catch(() => '');
    ok(alerte.length > 0, `${v.nom} px — historique du numéro affiché (${alerte.slice(0, 60)})`);
  }
  await contexte.close();
}

// Réglage du message WhatsApp : visible dans le lien
await navigateur.close();
console.log(echecs === 0 ? 'Tous les contrôles passent.' : `${echecs} contrôle(s) en échec.`);
process.exit(echecs === 0 ? 0 : 1);
