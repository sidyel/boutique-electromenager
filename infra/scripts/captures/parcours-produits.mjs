// Parcours produits et médias de l'administration (phase 6c) contre la pile locale : liste, fiche, photos, import CSV,
// nouveau produit. Captures à 360, 390, 768 et 1440 px ; contrôle de l'absence de défilement horizontal, des zones
// tactiles (44 px) et de la taille des champs (16 px) sur mobile.
//
// Prérequis : pile de développement lancée avec DEMO_ADMIN_MOT_DE_PASSE et DEMO_ADMIN_TOTP_SECRET définis, puis
//   cd infra/scripts/captures && npm install --no-save playwright-core
// Variables : BASE (http://localhost:8088), CHROME, SORTIE (./sorties), ADMIN_EMAIL (admin@exemple.sn),
//             ADMIN_MOT_DE_PASSE et ADMIN_TOTP_SECRET (mêmes valeurs que DEMO_ADMIN_*).
import { chromium } from 'playwright-core';
import { createHmac } from 'node:crypto';
import { mkdirSync, writeFileSync } from 'node:fs';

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

// Petit fichier d'import pour l'aperçu (un produit inconnu : aucune écriture tant qu'on n'applique pas)
const FICHIER = `${SORTIE}/import-essai.csv`;
writeFileSync(FICHIER, 'sku;produit_slug;nom;marque;categorie;libelle_variante;prix\nESSAI-CAPTURE-1;essai-capture;Essai capture;inconnue;inconnue;8 Go;100000\n');

const navigateur = await chromium.launch({ executablePath: CHROME, headless: true });
const LARGEURS = [
  { nom: '360', largeur: 360, hauteur: 740, mobile: true },
  { nom: '390', largeur: 390, hauteur: 844, mobile: true },
  { nom: '768', largeur: 768, hauteur: 1024, mobile: false },
  { nom: '1440', largeur: 1440, hauteur: 900, mobile: false },
];

for (const v of LARGEURS) {
  const contexte = await navigateur.newContext({
    viewport: { width: v.largeur, height: v.hauteur },
    isMobile: v.mobile,
    hasTouch: v.mobile,
  });
  const page = await contexte.newPage();
  const capturer = (nom) => page.screenshot({ path: `${SORTIE}/produits-${nom}-${v.nom}.png`, fullPage: true });
  const verifier = async (nom) => {
    const deborde = await page.evaluate(() => document.documentElement.scrollWidth > document.documentElement.clientWidth);
    ok(!deborde, `${v.nom} px — ${nom} : aucun défilement horizontal`);
    if (!v.mobile) return;
    // Zones tactiles : boutons, liens et champs visibles d'au moins 44 px de haut ; champs en 16 px minimum
    const defauts = await page.evaluate(() => {
      const visibles = (e) => {
        const r = e.getBoundingClientRect();
        const s = getComputedStyle(e);
        return r.width > 0 && r.height > 0 && s.visibility !== 'hidden' && s.display !== 'none';
      };
      const trop_petits = [...document.querySelectorAll('main button, main a[biBouton], main input:not([type=checkbox]), main select, main textarea')]
        .filter(visibles)
        .filter((e) => e.getBoundingClientRect().height < 43.5)
        .map((e) => e.outerHTML.slice(0, 80));
      const polices = [...document.querySelectorAll('main input, main select, main textarea')]
        .filter(visibles)
        .filter((e) => parseFloat(getComputedStyle(e).fontSize) < 16)
        .map((e) => e.outerHTML.slice(0, 80));
      return { trop_petits, polices };
    });
    ok(defauts.trop_petits.length === 0, `${v.nom} px — ${nom} : zones tactiles ≥ 44 px ${defauts.trop_petits.join(' | ')}`);
    ok(defauts.polices.length === 0, `${v.nom} px — ${nom} : champs en 16 px minimum ${defauts.polices.join(' | ')}`);
  };

  // Connexion en deux temps
  await page.goto(`${BASE}/admin/connexion`, { waitUntil: 'networkidle' });
  await page.getByLabel(/Adresse e-mail/).fill(EMAIL);
  await page.getByLabel(/Mot de passe/).fill(MDP);
  await page.getByRole('button', { name: /continuer/i }).click();
  await page.getByLabel(/Code de votre application/).waitFor();
  await page.getByLabel(/Code de votre application/).fill(await codeTotp());
  await page.getByRole('button', { name: /se connecter/i }).click();
  await page.waitForURL(`${BASE}/admin`);

  // Liste
  await page.goto(`${BASE}/admin/produits`, { waitUntil: 'networkidle' });
  ok(await page.getByRole('heading', { name: 'Produits' }).isVisible(), `${v.nom} px — liste des produits affichée`);
  await capturer('liste');
  await verifier('liste');

  // Fiche du premier produit, puis ses photos
  const premier = page.locator('a[href^="/admin/produits/"]:not([href$="/medias"]):not([href$="nouveau"]):not([href$="import"])').first();
  const lien = await premier.getAttribute('href');
  ok(!!lien, `${v.nom} px — un produit est présent dans la liste`);
  if (lien) {
    await page.goto(`${BASE}${lien}`, { waitUntil: 'networkidle' });
    await capturer('fiche');
    await verifier('fiche');
    ok(await page.getByText('Référencement Google').isVisible(), `${v.nom} px — aperçu Google présent`);
    await page.goto(`${BASE}${lien}/medias`, { waitUntil: 'networkidle' });
    await capturer('medias');
    await verifier('photos');
  }

  // Nouveau produit
  await page.goto(`${BASE}/admin/produits/nouveau`, { waitUntil: 'networkidle' });
  await capturer('nouveau');
  await verifier('nouveau produit');

  // Import : aperçu d'un fichier (rien n'est appliqué)
  await page.goto(`${BASE}/admin/produits/import`, { waitUntil: 'networkidle' });
  await page.setInputFiles('input[type=file]', FICHIER);
  await page.getByRole('button', { name: /aperçu/i }).click();
  await page.getByText(/rien n.est encore enregistré/).waitFor();
  await capturer('import');
  await verifier('import');

  await contexte.close();
}

await navigateur.close();
console.log(echecs === 0 ? 'Tous les contrôles passent.' : `${echecs} contrôle(s) en échec.`);
process.exit(echecs === 0 ? 0 : 1);
