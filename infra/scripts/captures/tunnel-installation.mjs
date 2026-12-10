// Parcours d'achat avec installation par le vrai tunnel, à 360 px : fiche produit, case installation, panier, zone,
// créneau (puis « Je choisirai plus tard »), paiement à la livraison, page de confirmation.
// Échoue si le total du tunnel diffère de celui du serveur, ou de produit + installation + déplacement + livraison.
// Puis un pack avec installation : total = prix du pack + déplacement + livraison, et lignes ventilées dont la somme est
// exactement le prix du pack. Les montants attendus viennent de l'API publique (aucun prix écrit ici).
// Usage : node tunnel-installation.mjs   Variables : BASE (http://localhost:8088), CHROME.
// Demande les données de démonstration (DEMO=1) ; chaque passage crée trois commandes.
import { chromium } from 'playwright-core';

const BASE = process.env.BASE ?? 'http://localhost:8088';
const CHROME = process.env.CHROME ?? 'C:/Program Files/Google/Chrome/Application/chrome.exe';
const PRODUIT = 'samsung-split-inverter-windfree';
const PACK = 'pack-climatisation-chambre';
// Une zone avec un déplacement payant : sinon ce terme ne serait pas vérifié
const ZONE = 'Banlieue';

const montant = (texte) => Number(texte.replace(/\D/g, ''));

function verifier(condition, message) {
  if (!condition) throw new Error(message);
}

const navigateur = await chromium.launch({ executablePath: CHROME, headless: true });

async function lire(chemin) {
  const contexte = await navigateur.newContext({ ignoreHTTPSErrors: true });
  const reponse = await contexte.request.get(BASE + chemin);
  verifier(reponse.ok(), `${chemin} : ${reponse.status()}`);
  const corps = await reponse.json();
  await contexte.close();
  return corps;
}

const produit = await lire(`/api/produits/${PRODUIT}`);
const zone = (await lire('/api/livraison/zones')).find((z) => z.nom === ZONE);
verifier(zone?.installationDisponible && zone.supplementDeplacement > 0, `La zone ${ZONE} doit avoir un déplacement payant`);
verifier(produit.installation && !produit.installation.obligatoire, `${PRODUIT} doit proposer l’installation en option`);

const attendus = {
  produit: produit.variantes[0].prix,
  installation: produit.installation.prix,
  deplacement: zone.supplementDeplacement,
  livraison: zone.tarif,
};
const total = Object.values(attendus).reduce((a, b) => a + b, 0);

const pack = await lire(`/api/packs/${PACK}`);
verifier(pack.avecInstallation && pack.disponible, `${PACK} doit être disponible et comprendre une installation`);

async function commander(avecCreneau, avecPack = false) {
  const attendu = avecPack ? pack.prix + attendus.deplacement + attendus.livraison : total;
  const contexte = await navigateur.newContext({
    viewport: { width: 360, height: 740 },
    isMobile: true,
    hasTouch: true,
    ignoreHTTPSErrors: true,
  });
  const page = await contexte.newPage();
  page.setDefaultTimeout(30_000);
  // sur mobile, l'action principale est dans la barre du bas
  const continuer = () => page.locator('.etape--ouverte .etape__suite:visible, .barre-mobile button:visible').first().click();

  await page.goto(avecPack ? `${BASE}/pack/${PACK}` : `${BASE}/produit/${PRODUIT}`, { waitUntil: 'networkidle' });
  const refus = page.getByRole('button', { name: /^(tout )?refuser/i }).first();
  if (await refus.isVisible().catch(() => false)) await refus.click();
  if (!avecPack) await page.locator('.installation__saisie').first().check();
  const ajout = page.waitForResponse((r) => r.url().includes('/api/panier') && r.request().method() === 'POST');
  await page.getByRole('button', { name: /Ajouter au panier/ }).first().click();
  verifier((await ajout).ok(), 'Ajout au panier refusé');

  await page.goto(`${BASE}/panier`, { waitUntil: 'networkidle' });
  await page.locator('a[href="/commande"]:visible').first().click();
  await page.waitForURL(/\/commande/);

  await page.getByLabel(/^\s*Nom complet/).first().fill('Awa Diop');
  // un numéro par commande : les commandes à la livraison non confirmées sont limitées par numéro
  await page.getByLabel(/^\s*Téléphone/).first().fill(`77${Math.floor(1_000_000 + Math.random() * 9_000_000)}`);
  await continuer();
  await page.locator('#zone-commande').selectOption({ value: String(zone.id) });
  await page.getByLabel(/^\s*Quartier/).first().fill('Pikine');
  await page.getByLabel(/^\s*Adresse(?! e-mail)/).first().fill('Rue 10');
  const creneaux = page.locator('bi-selecteur-creneau .creneau:not([disabled])');
  await creneaux.first().waitFor();
  if (avecCreneau) await creneaux.first().click();
  else await page.getByRole('radio', { name: /Je choisirai plus tard/ }).check();
  await continuer();
  await page.locator('input[value="A_LA_LIVRAISON"]').check();
  await continuer();

  const totalTunnel = montant(await page.locator('.recap__total dd').first().textContent());
  const creation = page.waitForResponse((r) => /\/api\/commandes$/.test(r.url()) && r.request().method() === 'POST');
  await continuer();
  const reponse = await creation;
  verifier(reponse.ok(), `Le serveur refuse la commande du tunnel (${reponse.status()} ${await reponse.text()}) ; total affiché : ${totalTunnel}, attendu : ${attendu}`);
  await page.waitForURL(/\/suivi\//);
  await page.locator('.totaux__total dd').waitFor();

  const totalServeur = montant(await page.locator('.totaux__total dd').textContent());
  verifier(totalTunnel === totalServeur, `Total du tunnel ${totalTunnel} différent de celui du serveur ${totalServeur}`);
  verifier(totalServeur === attendu, `Total ${totalServeur}, attendu ${attendu} (${JSON.stringify(attendus)})`);

  const lignes = (await page.locator('.article__prix').allTextContents()).map(montant).sort((a, b) => a - b);
  if (avecPack) {
    const somme = lignes.reduce((a, b) => a + b, 0);
    verifier(somme === pack.prix + attendus.deplacement, `Lignes ventilées ${lignes} : somme ${somme}, attendue ${pack.prix + attendus.deplacement}`);
  } else {
    const voulues = [attendus.produit, attendus.installation, attendus.deplacement].sort((a, b) => a - b);
    verifier(JSON.stringify(lignes) === JSON.stringify(voulues), `Lignes de la confirmation ${lignes}, attendues ${voulues}`);
  }
  const livraison = montant(await page.locator('.totaux > div').filter({ hasText: 'Livraison' }).locator('dd').textContent());
  verifier(livraison === attendus.livraison, `Livraison ${livraison}, attendue ${attendus.livraison}`);

  await page.locator('bi-bloc-rendez-vous .rdv').waitFor();
  const prevu = await page.locator('bi-bloc-rendez-vous .rdv__date').count();
  verifier(prevu === (avecCreneau ? 1 : 0), avecCreneau ? 'Le créneau choisi n’est pas réservé' : 'Un rendez-vous a été pris malgré « plus tard »');

  console.log(`OK ${avecPack ? 'pack, ' : ''}${avecCreneau ? 'créneau choisi' : 'plus tard'} : total ${totalServeur} FCFA`);
  await contexte.close();
}

let echec = false;
try {
  await commander(true);
  await commander(false);
  await commander(true, true);
} catch (e) {
  console.error(`ECHEC : ${e.message}`);
  echec = true;
}
await navigateur.close();
process.exit(echec ? 1 : 0);
