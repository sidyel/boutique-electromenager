// Contrôle visuel des devis (E4) à 360 et 1280 px contre la pile de démonstration : demande, produit sur devis, demande
// vue par l'équipe, visite, éditeur, envoi, devis du client et acceptation, suivi, versement, planning, tableau des devis,
// feuille de route et écrans du technicien (visite, intervention, fin).
// Variables : BASE, CHROME, SORTIE, ADMIN_* (voir outils.mjs), TECHNICIEN_EMAIL, TECHNICIEN_MOT_DE_PASSE,
// TECHNICIEN_TOTP_SECRET, CONTENEUR (PostgreSQL de la pile d'essai) et UTILISATEUR_BASE. Chaque passage crée une demande, un devis et une commande.
// Demande un produit « sur devis » (démonstration : froid-pro-chambre-froide-positive).
import { chromium } from 'playwright-core';
import { execFileSync } from 'node:child_process';
import { randomBytes } from 'node:crypto';
import { existsSync, mkdirSync } from 'node:fs';
import { BASE, bilan, codeTotp, mesurer, note, ouvrirAdmin, fermerAdmin } from './outils.mjs';

const SORTIE = process.env.SORTIE ?? './sorties-e4';
const CHROME = process.env.CHROME ?? 'C:/Program Files/Google/Chrome/Application/chrome.exe';
mkdirSync(SORTIE, { recursive: true });
const ETAT = `${SORTIE}/etat-admin.json`;
const ETAT_TECH = `${SORTIE}/etat-technicien.json`;
const CONTENEUR = process.env.CONTENEUR ?? 'electromenager-e3-postgres-1';

// Préparation de la base d'essai : ce que l'écran ne permet pas de faire dans la minute (date du jour, jeton connu)
const sql = (requete) => execFileSync('docker', ['exec', '-i', CONTENEUR, 'psql', '-q', '-t', '-A', '-v', 'ON_ERROR_STOP=1',
  '-U', process.env.UTILISATEUR_BASE, '-d', 'electromenager'], { input: requete, encoding: 'utf8' }).trim();
const AUJOURD_HUI = "(now() at time zone 'Africa/Dakar')::date";
const technicien = sql(`select id || '|' || prenom || ' ' || nom from utilisateur where email = '${process.env.TECHNICIEN_EMAIL.replaceAll("'", "''")}'`);
const [idTechnicien] = technicien.split('|');
// Les visites et poses des passages précédents (les seules « Essai devis ») libèrent le technicien
sql(`update visite_technique v set statut = 'ANNULEE' from demande_devis d where d.id = v.demande_id and v.statut = 'PREVUE'
     and d.nom_client like 'Essai devis%'`);
sql(`update rendez_vous r set technicien_id = null from commande c where c.id = r.commande_id and c.nom_client like 'Essai devis%'`);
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

async function indexDe(page, nom) {
  const options = await page.getByLabel(/^\s*Technicien/).locator('option').allInnerTexts();
  const rang = options.findIndex((o) => o.trim() === nom);
  if (rang < 0) throw new Error('Technicien de démonstration absent de la liste');
  return rang;
}

function verifier(condition, message) {
  note(!condition, `${condition ? 'OK' : 'KO'} ${message}`);
}

const options = (f) => ({ viewport: f.viewport, isMobile: f.isMobile, hasTouch: f.hasTouch, acceptDownloads: true });

async function client(f) {
  const contexte = await navigateur.newContext(options(f));
  const page = await contexte.newPage();
  page.setDefaultTimeout(30_000);
  page.on('pageerror', (e) => note(true, `KO erreur de page : ${e.message}`));
  const aller = async (adresse) => {
    await page.goto(adresse.startsWith('http') ? adresse : `${BASE}${adresse}`, { waitUntil: 'networkidle' });
    // Le libellé exact : « Refuser le devis » est un autre bouton
    const refus = page.getByRole('button', { name: 'Tout refuser', exact: true });
    if (await refus.waitFor({ timeout: 4_000 }).then(() => true, () => false)) await refus.click();
  };
  return { contexte, page, aller };
}

let jour = 1;
for (const f of FORMATS) {
  const nom = `Essai devis ${f.nom} ${Date.now() % 100000}`;
  // ------------------------------------------------------------------ le client demande
  {
    const { contexte, page, aller } = await client(f);
    await aller('/produit/froid-pro-chambre-froide-positive');
    verifier((await page.getByRole('link', { name: 'Demander un devis' }).count()) > 0, 'la fiche sur devis mène au formulaire');
    verifier((await page.getByRole('button', { name: /Ajouter au panier/ }).count()) === 0, 'pas de panier sur un produit sur devis');
    await capturer(page, 'produit-sur-devis', f);
    await aller('/categorie/chambres-froides');
    await capturer(page, 'rayon', f);
    await aller('/demande-de-devis');
    await capturer(page, 'demande-vide', f);
    await page.getByRole('button', { name: 'Envoyer ma demande' }).click();
    await capturer(page, 'demande-erreurs', f);
    await page.getByLabel(/^\s*Longueur/).fill('3');
    await page.getByLabel(/^\s*Largeur/).fill('2');
    await page.getByLabel(/^\s*Hauteur/).fill('2,5');
    await page.getByLabel(/Produits à stocker/).fill('Poisson');
    await page.getByLabel(/^\s*Zone/).selectOption({ index: 1 });
    await page.getByLabel(/^\s*Quartier/).fill('Médina');
    await page.getByLabel(/^\s*Nom/).fill(nom);
    await page.getByLabel(/^\s*Téléphone/).fill(`77${Math.floor(1_000_000 + Math.random() * 9_000_000)}`);
    await page.getByLabel(/E-mail/).fill(`essai-devis-${Date.now()}@exemple.sn`);
    await page.getByRole('button', { name: 'Envoyer ma demande' }).click();
    await page.getByRole('heading', { name: 'Demande envoyée' }).waitFor();
    await capturer(page, 'demande-envoyee', f);
    await contexte.close();
  }

  // ------------------------------------------------------------------ l'équipe planifie, chiffre et envoie
  let lien;
  {
    const { ctx, page } = await ouvrirAdmin(navigateur, ETAT, options(f));
    page.setDefaultTimeout(30_000);
    await page.goto(`${BASE}/admin/devis`, { waitUntil: 'networkidle' });
    await capturer(page, 'admin-devis', f);
    await page.locator('a.ligne', { hasText: nom }).click();
    await page.locator('#titre-visite').waitFor();
    const date = new Date(Date.now() + jour++ * 86_400_000).toISOString().slice(0, 10);
    await page.getByLabel(/^\s*Date/).fill(date);
    await page.getByLabel(/^\s*Technicien/).selectOption(idTechnicien ? { index: await indexDe(page, technicien.split('|')[1]) } : { index: 1 });
    await page.getByLabel(/Forcer/).check();
    await page.getByRole('button', { name: 'Planifier la visite' }).click();
    await page.getByText('Visite planifiée.').waitFor().catch(async (e) => {
      console.log('Refus :', (await page.getByRole('alert').allInnerTexts()).join(' | '));
      throw e;
    });
    await capturer(page, 'admin-demande', f);

    await page.getByRole('link', { name: 'Créer un devis' }).click();
    const recherche = page.getByLabel(/Ajouter un produit/);
    for (const terme of ['chambre froide positive', 'Mise en service chambre', 'liaison']) {
      await recherche.fill(terme);
      await page.locator('[aria-label="Résultats"] button').first().click();
    }
    await page.getByRole('button', { name: 'Ligne libre' }).click();
    await page.getByLabel(/^\s*Ligne libre/).fill('Raccordement électrique et fournitures');
    await page.getByLabel(/Prix unitaire/).last().fill('85000');
    await page.getByLabel(/Durée de la pose/).fill('4');
    await page.getByRole('button', { name: 'Enregistrer', exact: true }).click();
    await page.getByRole('button', { name: 'Envoyer au client' }).waitFor();
    await capturer(page, 'admin-editeur', f);
    await page.getByRole('button', { name: 'Envoyer au client' }).click();
    await page.getByText('Devis envoyé.').waitFor();
    lien = await page.locator('a.lien-adresse').getAttribute('href');
    const attente = page.waitForEvent('download');
    await page.getByRole('button', { name: 'PDF', exact: true }).click();
    await (await attente).saveAs(`${SORTIE}/devis.pdf`);
    await fermerAdmin(ctx, ETAT);
  }

  // ------------------------------------------------------------------ le client accepte
  {
    const { contexte, page, aller } = await client(f);
    // Le lien porte l'adresse publique du site : on garde son chemin pour la pile locale
    await aller(new URL(lien).pathname);
    await page.getByRole('heading', { name: /Accepter ce devis/ }).waitFor();
    await capturer(page, 'mon-devis', f);
    await page.getByLabel(/Votre nom/).fill(nom);
    await page.getByLabel(/J’accepte ce devis/).check();
    await page.getByRole('button', { name: 'Accepter le devis' }).click();
    await page.getByText(/Votre commande .* est enregistrée/).waitFor();
    await capturer(page, 'mon-devis-accepte', f);
    await contexte.close();
  }

  const numero = sql(`select numero from commande where nom_client = '${nom}'`);
  const jetonSuivi = randomBytes(32).toString('base64url');
  sql(`update commande set empreinte_jeton_suivi = encode(sha256(convert_to('${jetonSuivi}', 'UTF8')), 'hex') where numero = '${numero}'`);
  const suivi = async (etape) => {
    const { contexte, page, aller } = await client(f);
    await aller(`/suivi/${jetonSuivi}`);
    await page.getByRole('list', { name: 'Avancement de la commande' }).waitFor();
    await capturer(page, `suivi-${etape}`, f);
    await contexte.close();
  };
  await suivi('acompte-attendu');

  // ------------------------------------------------------------------ l'équipe encaisse l'acompte
  {
    const { ctx, page } = await ouvrirAdmin(navigateur, ETAT, options(f));
    page.setDefaultTimeout(60_000);
    await page.goto(`${BASE}/admin/devis`, { waitUntil: 'networkidle' });
    await page.locator('a.ligne', { hasText: nom }).last().click();
    await page.getByRole('link', { name: /^Commande / }).click();
    await page.locator('#titre-reglements').waitFor();
    await page.getByLabel(/^\s*Montant \(FCFA\)/).fill('500000');
    await page.getByLabel(/^\s*Référence/).fill(`TX-${Date.now()}`);
    await page.getByRole('button', { name: 'Enregistrer le versement' }).click();
    const code = page.getByLabel('Code à 6 chiffres');
    if (await code.waitFor({ timeout: 5_000 }).then(() => true, () => false)) {
      await code.fill(await codeTotp());
      await page.getByRole('button', { name: 'Confirmer', exact: true }).last().click();
    }
    await page.getByText(/Acompte ·/).waitFor();
    await capturer(page, 'admin-commande', f);
    await page.goto(`${BASE}/admin/planning`, { waitUntil: 'networkidle' });
    await capturer(page, 'admin-planning', f);
    await page.goto(`${BASE}/admin/devis`, { waitUntil: 'networkidle' });
    await capturer(page, 'admin-devis-apres', f);
    // La pose a lieu aujourd'hui, avec le technicien de démonstration
    sql(`update rendez_vous r set statut = 'PREVU', date_rdv = ${AUJOURD_HUI}, date_fin_rdv = ${AUJOURD_HUI} + 1, technicien_id = ${idTechnicien},
         creneau = 'MATIN' from commande c where c.id = r.commande_id and c.numero = '${numero}'`);
    await page.goto(`${BASE}/admin/planning/feuille-de-route?technicien=${idTechnicien}&date=${sql(`select ${AUJOURD_HUI}`)}`,
      { waitUntil: 'networkidle' });
    await page.getByRole('heading', { name: /Feuille de route/ }).waitFor();
    await capturer(page, 'admin-feuille-de-route', f);
    await fermerAdmin(ctx, ETAT);
  }
  await suivi('confirmee');

  // ------------------------------------------------------------------ le technicien
  {
    const contexte = await navigateur.newContext({ ...options(f), ...(existsSync(ETAT_TECH) ? { storageState: ETAT_TECH } : {}) });
    const page = await contexte.newPage();
    page.setDefaultTimeout(30_000);
    page.on('pageerror', (e) => note(true, `KO erreur de page : ${e.message}`));
    await page.goto(`${BASE}/technicien`, { waitUntil: 'networkidle' });
    if (page.url().includes('/connexion')) {
      await page.getByLabel(/Adresse e-mail/).fill(process.env.TECHNICIEN_EMAIL);
      await page.getByLabel(/Mot de passe/).fill(process.env.TECHNICIEN_MOT_DE_PASSE);
      await page.getByRole('button', { name: /continuer/i }).click();
      await page.getByLabel(/Code de votre application/).fill(await codeTotp(process.env.TECHNICIEN_TOTP_SECRET));
      await page.getByRole('button', { name: /se connecter/i }).click();
      await page.waitForURL((u) => !u.pathname.endsWith('/connexion'));
      await page.goto(`${BASE}/technicien`, { waitUntil: 'networkidle' });
    }
    await contexte.storageState({ path: ETAT_TECH });
    await page.getByRole('heading', { name: 'Visites pour devis' }).waitFor().catch(async (e) => {
      await page.screenshot({ path: `${SORTIE}/echec-technicien.png`, fullPage: true });
      console.log('Adresse :', new URL(page.url()).pathname);
      throw e;
    });
    await capturer(page, 'technicien-liste', f);
    await page.locator('[data-test=intervention]', { hasText: nom }).first().click();
    await page.getByRole('heading', { name: /Prévus au devis/ }).waitFor();
    await capturer(page, 'technicien-fiche', f);
    await page.getByRole('button', { name: 'En route' }).click();
    await page.locator('[data-test=etape]', { hasText: 'En route' }).waitFor();
    await page.getByRole('button', { name: 'Arrivé' }).click();
    await page.locator('[data-test=etape]', { hasText: 'Sur place' }).waitFor();
    await page.getByRole('button', { name: 'Terminé' }).click();
    await page.getByText('N’ajoutez que ce qui dépasse le devis').waitFor();
    await capturer(page, 'technicien-fin', f);
    await contexte.storageState({ path: ETAT_TECH });
    await contexte.close();
  }
}

await navigateur.close();
console.log(`${bilan.constats} constat(s), ${bilan.connexions} connexion(s) admin`);
