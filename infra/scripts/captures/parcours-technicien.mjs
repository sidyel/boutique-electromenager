// Contrôle visuel de l'espace technicien (E2c) à 360 et 1280 px, avec et sans réseau, contre la pile de démonstration :
// invitation réelle d'un technicien (e-mail, second facteur), affectation, tournée, photos, fin d'intervention hors
// réseau puis envoi au retour, caisse. Lancer avec lancer-technicien.sh (deux étapes séparées par une préparation SQL).
// Variables : BASE, MAILPIT, CHROME, SORTIE, ETAPE=commandes|parcours, ADMIN_* (voir outils.mjs).
import { chromium } from 'playwright-core';
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { BASE, bilan, mesurer, note, ouvrirAdmin, fermerAdmin, codeTotp } from './outils.mjs';

const MAILPIT = process.env.MAILPIT ?? 'http://localhost:8035';
const SORTIE = process.env.SORTIE ?? './sorties-e2c';
const CHROME = process.env.CHROME ?? 'C:/Program Files/Google/Chrome/Application/chrome.exe';
const ETAPE = process.env.ETAPE ?? 'commandes';
mkdirSync(SORTIE, { recursive: true });
const ETAT = `${SORTIE}/etat-admin.json`;
const COMMANDES = `${SORTIE}/commandes.json`;
const FORMATS = [
  { nom: '360', viewport: { width: 360, height: 740 }, isMobile: true, hasTouch: true },
  { nom: '1280', viewport: { width: 1280, height: 900 }, isMobile: false, hasTouch: false },
];
const contexteDe = (f) => ({ viewport: f.viewport, isMobile: f.isMobile, hasTouch: f.hasTouch });
const navigateur = await chromium.launch({ executablePath: CHROME, headless: true });
const attente = (ms) => new Promise((r) => setTimeout(r, ms));

async function capturer(page, nom, f, plein = true) {
  await page.evaluate(() => scrollTo(0, 0));
  await page.waitForTimeout(300);
  await page.screenshot({ path: `${SORTIE}/${nom}-${f.nom}.png`, fullPage: plein });
  await mesurer(page, nom, f.nom);
}

async function refuserCookies(page) {
  const refus = page.getByRole('button', { name: /^(tout )?refuser/i }).first();
  if (await refus.isVisible().catch(() => false)) await refus.click();
}

/** Commande invitée avec installation, payée à la livraison. */
async function commander(page, nom) {
  await page.goto(`${BASE}/produit/samsung-split-inverter-windfree`, { waitUntil: 'networkidle' });
  await refuserCookies(page);
  await page.locator('.installation__saisie').first().check();
  const ajout = page.waitForResponse((r) => r.url().includes('/api/panier') && r.request().method() === 'POST');
  await page.getByRole('button', { name: /Ajouter au panier/ }).first().click();
  await ajout;
  await page.goto(`${BASE}/panier`, { waitUntil: 'networkidle' });
  await page.locator('a[href="/commande"]:visible').first().click();
  await page.waitForURL(/\/commande/);
  const continuer = () => page.locator('.etape--ouverte .etape__suite:visible, .barre-mobile button:visible').first().click();
  await page.getByLabel(/^\s*Nom complet/).first().fill(nom);
  await page.getByLabel(/^\s*Téléphone/).first().fill(`77${Math.floor(1_000_000 + Math.random() * 9_000_000)}`);
  await page.getByLabel(/^\s*Adresse e-mail/).first().fill(`client-e2c-${Date.now()}@exemple.sn`);
  await continuer();
  await page.locator('#zone-commande').selectOption({ value: '1' });
  await page.getByLabel(/^\s*Quartier/).first().fill('Médina');
  await page.getByLabel(/^\s*Adresse(?! e-mail)/).first().fill('Rue 10 x 11, près de la mosquée');
  await page.locator('bi-selecteur-creneau .creneau:not([disabled])').first().click();
  await continuer();
  await page.locator('input[value="A_LA_LIVRAISON"]').check();
  await continuer();
  await continuer();
  await page.waitForURL(/\/suivi\//, { timeout: 30000 });
  return (await page.locator('.suivi__numero').first().innerText()).trim();
}

async function courriel(requete) {
  for (let i = 0; i < 30; i++) {
    const liste = await (await fetch(`${MAILPIT}/api/v1/search?query=${encodeURIComponent(requete)}`)).json();
    if (liste.messages?.[0]) return (await fetch(`${MAILPIT}/api/v1/message/${liste.messages[0].ID}`)).json();
    await attente(2000);
  }
  throw new Error(`Aucun e-mail trouvé : ${requete}`);
}

/** Saisit le code TOTP si l'admin le redemande pour une action sensible. */
async function confirmerSiDemande(page) {
  const fenetre = page.getByRole('dialog');
  if (await fenetre.waitFor({ timeout: 4000 }).then(() => true, () => false)) {
    await fenetre.getByLabel('Code à 6 chiffres').fill(await codeTotp());
    await fenetre.getByRole('button', { name: 'Confirmer' }).click();
    await fenetre.waitFor({ state: 'detached' });
  }
}

if (ETAPE === 'commandes') {
  const commandes = {};
  for (const f of FORMATS) {
    const contexte = await navigateur.newContext(contexteDe(f));
    commandes[f.nom] = await commander(await contexte.newPage(), f.nom === '360' ? 'Awa Diop' : 'Ibrahima Ndiaye');
    await contexte.close();
  }
  writeFileSync(COMMANDES, JSON.stringify(commandes));
  console.log(`Commandes : ${Object.values(commandes).join(', ')}`);
} else {
  const commandes = JSON.parse(readFileSync(COMMANDES, 'utf8'));
  const email = `technicien-${Date.now()}@exemple.sn`;
  const motDePasse = `Essai-technicien-${Math.random().toString(36).slice(2, 12)}`;
  const f360 = FORMATS[0];

  // --- Invitation par le super-administrateur, puis affectation des deux rendez-vous
  {
    const { ctx, page } = await ouvrirAdmin(navigateur, ETAT, contexteDe(f360));
    await page.goto(`${BASE}/admin/utilisateurs`, { waitUntil: 'networkidle' });
    await page.locator('input[name=email]').fill(email);
    await page.locator('input[name=prenom]').fill('Moussa');
    await page.locator('input[name=nom]').fill('Fall');
    await page.locator('select[name=role]').selectOption({ label: 'Technicien' });
    await capturer(page, 'admin-inviter-technicien', f360);
    const creation = page.waitForResponse((r) => r.url().endsWith('/api/admin/utilisateurs') && r.status() === 201);
    await page.getByRole('button', { name: /^Envoyer l/ }).click();
    await confirmerSiDemande(page);
    await creation;
    await fermerAdmin(ctx, ETAT);
  }
  const invitation = await courriel(`to:${email}`);
  const lien = invitation.HTML.match(/https?:\/\/[^"'\s<>]*\/admin\/invitation[^"'\s<>]*/)?.[0];
  if (!lien) throw new Error('Lien d’invitation absent de l’e-mail');

  // --- Première connexion du technicien : mot de passe, second facteur, codes de secours
  const ETAT_TECH = `${SORTIE}/etat-technicien.json`;
  {
    const contexte = await navigateur.newContext(contexteDe(f360));
    const page = await contexte.newPage();
    await page.goto(lien.replace(/^https?:\/\/[^/]+/, BASE).replaceAll('&amp;', '&'), { waitUntil: 'networkidle' });
    await page.locator('input[name=motDePasse]').fill(motDePasse);
    await page.getByRole('button', { name: 'Enregistrer' }).click();
    await page.getByRole('link', { name: 'Se connecter' }).click();
    await page.getByLabel(/Adresse e-mail/).fill(email);
    await page.getByLabel(/Mot de passe/).fill(motDePasse);
    await page.getByRole('button', { name: /continuer/i }).click();
    await page.getByText('Saisir la clé à la main').click();
    const secret = (await page.locator('details .adm-mono').innerText()).replace(/\s/g, '');
    await page.getByLabel(/Code à 6 chiffres/).fill(await codeTotp(secret));
    await page.getByRole('button', { name: 'Activer' }).click();
    await page.getByLabel(/Je les ai imprimés/).check();
    await page.getByRole('button', { name: 'Terminer la connexion' }).click();
    await page.waitForURL(`${BASE}/technicien`);
    await contexte.storageState({ path: ETAT_TECH });
    await contexte.close();
  }

  // Numéro marchand Wave de la boutique (fictif), seul affiché au technicien
  {
    const { ctx, page } = await ouvrirAdmin(navigateur, ETAT, contexteDe(f360));
    await page.goto(`${BASE}/admin/parametres`, { waitUntil: 'networkidle' });
    await page.locator('select[name=section]').selectOption('interventions');
    await page.locator('input[name=numeroWave]').fill('77 000 11 22');
    await page.getByRole('button', { name: /Enregistrer \(code demandé\)/ }).click();
    await confirmerSiDemande(page);
    await page.getByText('Réglages des interventions enregistrés.').waitFor();
    await capturer(page, 'admin-parametres-interventions', f360);
    await fermerAdmin(ctx, ETAT);
  }

  {
    const { ctx, page } = await ouvrirAdmin(navigateur, ETAT, contexteDe(f360));
    for (const [largeur, numero] of Object.entries(commandes)) {
      await page.goto(`${BASE}/admin/commandes/${numero}`, { waitUntil: 'networkidle' });
      const liste = page.locator('bi-rdv-commande select');
      // le technicien tout juste invité est le dernier créé : on le choisit par son nom
      await liste.locator('option', { hasText: 'Moussa Fall' }).first().waitFor({ state: 'attached' });
      const valeurs = await liste.locator('option', { hasText: 'Moussa Fall' }).evaluateAll((o) => o.map((x) => x.value));
      await liste.selectOption(valeurs.at(-1));
      await page.waitForTimeout(1000);
      if (largeur === '1280') {
        // le même technicien, le même créneau : refusé
        const refus = await page.locator('bi-rdv-commande .adm-erreur').innerText().catch(() => '');
        console.log(`Deuxième affectation au même créneau : ${refus || 'acceptée'}`);
        await capturer(page, 'admin-affectation-refusee', f360);
      } else {
        await capturer(page, 'admin-affectation', f360);
      }
    }
    await fermerAdmin(ctx, ETAT);
  }
  writeFileSync(`${SORTIE}/technicien.json`, JSON.stringify({ email, lienInvitation: 'utilisé' }));

  // --- Tournée : la préparation SQL a mis la seconde commande l'après-midi, elle s'affecte maintenant
  {
    const { ctx, page } = await ouvrirAdmin(navigateur, ETAT, contexteDe(FORMATS[1]));
    const numero = commandes['1280'];
    if (process.env.SQL_APRES_MIDI) {
      const { execSync } = await import('node:child_process');
      execSync(process.env.SQL_APRES_MIDI, { env: { ...process.env, NUMERO: numero }, shell: 'bash', stdio: 'inherit' });
    }
    await page.goto(`${BASE}/admin/commandes/${numero}`, { waitUntil: 'networkidle' });
    const liste = page.locator('bi-rdv-commande select');
    await liste.locator('option', { hasText: 'Moussa Fall' }).first().waitFor({ state: 'attached' });
      const valeurs = await liste.locator('option', { hasText: 'Moussa Fall' }).evaluateAll((o) => o.map((x) => x.value));
    await liste.selectOption(valeurs.at(-1));
    await page.waitForTimeout(1000);
    await capturer(page, 'admin-affectation', FORMATS[1]);
    await fermerAdmin(ctx, ETAT);
  }

  const image = { name: 'avant.png', mimeType: 'image/png', buffer: readFileSync(`${SORTIE}/admin-affectation-360.png`) };
  for (const f of FORMATS) {
    const numero = commandes[f.nom];
    const contexte = await navigateur.newContext({ ...contexteDe(f), storageState: ETAT_TECH });
    const page = await contexte.newPage();
    const erreurs = [];
    await page.goto(`${BASE}/technicien`, { waitUntil: 'networkidle' });
    await page.locator('[data-test=intervention]').first().waitFor();
    await capturer(page, 'technicien-liste', f);
    await page.locator('[data-test=intervention]', { hasText: f.nom === '360' ? 'Awa Diop' : 'Ibrahima' }).first().click();
    await capturer(page, 'technicien-fiche', f);
    await page.getByRole('button', { name: 'En route' }).click();
    await page.locator('[data-test=etape]', { hasText: 'En route' }).waitFor();
    await courriel(`subject:"technicien est en route : commande ${numero}"`);
    console.log(`E-mail « en route » reçu pour ${numero}`);

    // Photo avec réseau : envoi réel vers Cloudinary (mode authentifié), puis relecture par adresse signée
    await page.locator('input[type=file]').first().setInputFiles(image);
    const affichee = await page.locator('.tec-photos img').first().waitFor({ timeout: 30000 }).then(() => true, () => false);
    if (affichee) {
      await page.waitForTimeout(1500);
      const largeur = await page.locator('.tec-photos img').first().evaluate((i) => i.naturalWidth);
      note(largeur === 0, `${largeur ? 'OK' : 'KO'} photo privée relue (${largeur} px)`);
    } else {
      note(true, `KO photo non arrivée : ${await page.locator('main').innerText().then((t) => t.slice(0, 400))}`);
    }

    // --- Plus de réseau
    await contexte.setOffline(true);
    await page.getByRole('button', { name: 'Arrivé' }).click();
    await page.locator('[data-test=etape]', { hasText: 'Sur place' }).waitFor();
    await page.locator('input[type=file]').last().setInputFiles({ ...image, name: 'apres.png' });
    await page.getByText(/photo en attente d'envoi/).waitFor();
    await capturer(page, 'technicien-hors-reseau', f);
    await page.getByRole('button', { name: 'Terminé' }).click();
    await page.locator('.tec-quantite input').first().fill('2');
    // La seconde commande est payée par Wave : le numéro de la boutique s'affiche
    if (f.nom === '1280') await page.locator('select[name=moyen]').selectOption('WAVE_LIVREUR');
    await page.locator('input[name=signataire]').fill(f.nom === '360' ? 'Awa Diop' : 'Ibrahima Ndiaye');
    await page.locator('input[name=atteste]').check();
    await capturer(page, 'technicien-fin', f);
    await page.locator('bi-fin-intervention button[type=submit]').click();
    await page.locator('[data-test=en-attente]', { hasText: '3 actions en attente' }).waitFor();
    await capturer(page, 'technicien-hors-reseau-terminee', f);
    await page.getByRole('button', { name: '← Mes interventions' }).click();
    await capturer(page, 'technicien-hors-reseau-liste', f);

    // --- Le réseau revient : tout part, une seule fois
    await contexte.setOffline(false);
    await page.locator('[data-test=en-attente]').waitFor({ state: 'detached', timeout: 60000 });
    await page.locator('[data-test=intervention]', { hasText: f.nom === '360' ? 'Awa Diop' : 'Ibrahima' }).first().click();
    await page.locator('[data-test=etape]', { hasText: 'Terminée' }).waitFor();
    await page.waitForTimeout(1500);
    await capturer(page, 'technicien-envoyee', f);
    const recap = await courriel(`subject:"Récapitulatif de votre installation : commande ${numero}"`);
    for (const e of erreurs) note(true, `   console : ${e.slice(0, 200)}`);
    const vue = await contexte.newPage();
    await vue.setContent(recap.HTML, { waitUntil: 'load' });
    await capturer(vue, 'email-recapitulatif', f);
    await contexte.storageState({ path: ETAT_TECH });
    await contexte.close();
  }

  // --- Admin : planning, tableau de bord, caisse
  for (const f of FORMATS) {
    const { ctx, page } = await ouvrirAdmin(navigateur, ETAT, contexteDe(f));
    await page.goto(`${BASE}/admin/rendez-vous`, { waitUntil: 'networkidle' });
    await capturer(page, 'admin-planning', f);
    await page.goto(`${BASE}/admin`, { waitUntil: 'networkidle' });
    await capturer(page, 'admin-tableau-de-bord', f);
    await page.goto(`${BASE}/admin/caisse`, { waitUntil: 'networkidle' });
    await capturer(page, 'admin-caisse', f);
    const carte = page.locator('article', { hasText: 'Moussa Fall' }).first();
    if (await carte.count()) {
      const attendu = Number((await carte.locator('.tete .montant').innerText()).replace(/\D/g, ''));
      await carte.locator('input[type=number]').fill(String(attendu - 2000));
      await carte.locator('input:not([type=number])').fill('Monnaie manquante');
      await capturer(page, 'admin-caisse-ecart', f);
      if (f.nom === '1280') {
        await carte.getByRole('button', { name: 'Enregistrer la remise' }).click();
        await confirmerSiDemande(page);
        await page.getByText('Remise de Moussa Fall enregistrée.').waitFor();
        await capturer(page, 'admin-caisse-remise', f);
        const mobile = page.locator('article', { hasText: 'déclaré par Moussa Fall' }).first();
        await mobile.locator('input').fill('TX-ESSAI-1');
        await mobile.getByRole('button', { name: 'Paiement retrouvé' }).click();
        await confirmerSiDemande(page);
        await page.getByText(/Paiement de la commande .* rapproché/).waitFor();
        await capturer(page, 'admin-caisse-rapproche', f);
      }
    }
    await fermerAdmin(ctx, ETAT);
  }
}
await navigateur.close();
console.log(`${bilan.connexions} connexion(s) admin consommée(s) ; ${bilan.constats} constat(s) à examiner.`);
