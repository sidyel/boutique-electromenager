// Contrôle visuel du planning des techniciens (E2d) à 360 et 1280 px contre la pile de démonstration : compétences,
// affectation avec suggestion, absence (réaffectation et surcharge), feuille de route imprimée, factures
// complémentaires. Lancer avec lancer-planning.sh, qui prépare les données en SQL entre les deux étapes.
// Variables : BASE, MAILPIT, CHROME, SORTIE, ETAPE=commandes|parcours, NUMERO_COMPLEMENTAIRE, ADMIN_* (voir outils.mjs).
import { chromium } from 'playwright-core';
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { BASE, bilan, mesurer, note, ouvrirAdmin, fermerAdmin, codeTotp } from './outils.mjs';

const MAILPIT = process.env.MAILPIT ?? 'http://localhost:8035';
const SORTIE = process.env.SORTIE ?? './sorties-e2d';
const CHROME = process.env.CHROME ?? 'C:/Program Files/Google/Chrome/Application/chrome.exe';
mkdirSync(SORTIE, { recursive: true });
const ETAT = `${SORTIE}/etat-admin.json`;
const COMMANDES = `${SORTIE}/commandes.json`;
const F360 = { nom: '360', viewport: { width: 360, height: 740 }, isMobile: true, hasTouch: true };
const F1280 = { nom: '1280', viewport: { width: 1280, height: 900 }, isMobile: false, hasTouch: false };
const contexteDe = (f) => ({ viewport: f.viewport, isMobile: f.isMobile, hasTouch: f.hasTouch });
const navigateur = await chromium.launch({ executablePath: CHROME, headless: true });
const attente = (ms) => new Promise((r) => setTimeout(r, ms));

async function capturer(page, nom, f) {
  await page.evaluate(() => scrollTo(0, 0));
  await page.waitForTimeout(400);
  await page.screenshot({ path: `${SORTIE}/${nom}-${f.nom}.png`, fullPage: true });
  await mesurer(page, nom, f.nom);
}

async function commander(page, nom) {
  await page.goto(`${BASE}/produit/samsung-split-inverter-windfree`, { waitUntil: 'networkidle' });
  const refus = page.getByRole('button', { name: /^(tout )?refuser/i }).first();
  if (await refus.isVisible().catch(() => false)) await refus.click();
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
  await page.getByLabel(/^\s*Adresse e-mail/).first().fill(`client-e2d-${Date.now()}@exemple.sn`);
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

async function confirmerSiDemande(page) {
  const fenetre = page.getByRole('dialog');
  if (await fenetre.waitFor({ timeout: 3000 }).then(() => true, () => false)) {
    await fenetre.getByLabel('Code à 6 chiffres').fill(await codeTotp());
    await fenetre.getByRole('button', { name: 'Confirmer' }).click();
    await fenetre.waitFor({ state: 'detached' });
  }
}

if (process.env.ETAPE === 'commandes') {
  const commandes = [];
  for (const nom of ['Awa Diop', 'Ibrahima Ndiaye', 'Fatou Sow']) {
    const contexte = await navigateur.newContext(contexteDe(F360));
    commandes.push(await commander(await contexte.newPage(), nom));
    await contexte.close();
  }
  writeFileSync(COMMANDES, JSON.stringify(commandes));
  console.log(`Commandes : ${commandes.join(', ')}`);
} else {
  const [a, b, c] = JSON.parse(readFileSync(COMMANDES, 'utf8'));
  const demain = process.env.DEMAIN;
  const planning = `${BASE}/admin/planning`;

  // --- Compétences et zones : Moussa sait faire le split, Awa rien
  {
    const { ctx, page } = await ouvrirAdmin(navigateur, ETAT, contexteDe(F1280));
    await page.goto(`${BASE}/admin/techniciens`, { waitUntil: 'networkidle' });
    const moussa = page.locator('section[aria-label="Moussa Planning"]');
    for (const case_ of await moussa.locator('fieldset').first().getByRole('checkbox').all()) await case_.check();
    await moussa.locator('fieldset').nth(1).getByRole('checkbox').first().check();
    await moussa.getByRole('button', { name: 'Enregistrer' }).click();
    await page.getByText(/Compétences et zones de Moussa Planning enregistrées/).waitFor();
    await capturer(page, 'techniciens', F1280);
    await fermerAdmin(ctx, ETAT);
  }

  // --- Affectation depuis le planning : suggestion, puis un technicien sans compétence à forcer
  {
    const { ctx, page } = await ouvrirAdmin(navigateur, ETAT, contexteDe(F1280));
    await page.goto(planning, { waitUntil: 'networkidle' });
    await capturer(page, 'planning-avant', F1280);
    await page.getByRole('button', { name: `Affecter la commande ${a}` }).click();
    await page.getByRole('button', { name: 'Affecter Moussa Planning' }).waitFor();
    await capturer(page, 'planning-suggestions', F1280);
    await page.getByRole('button', { name: 'Affecter Moussa Planning' }).click();
    await page.locator('bi-affectation-technicien', { hasText: 'affecté' }).waitFor();
    const mail = await courriel(`subject:"Nouvelle intervention"`);
    const vue = await ctx.newPage();
    await vue.setContent(mail.HTML, { waitUntil: 'load' });
    await capturer(vue, 'email-technicien', F1280);
    await vue.close();

    await page.getByRole('button', { name: `Affecter la commande ${b}` }).click();
    await page.getByText(`Déjà pris sur ce créneau (${a})`).waitFor();
    await page.getByRole('button', { name: 'Affecter Awa Planning' }).click();
    await page.getByRole('button', { name: 'Affecter quand même' }).waitFor();
    await capturer(page, 'planning-forcer', F1280);
    await page.getByRole('button', { name: 'Affecter quand même' }).click();
    await page.locator('bi-affectation-technicien', { hasText: 'affecté' }).waitFor();
    await page.getByRole('button', { name: 'Fermer' }).click();
    await capturer(page, 'planning-semaine', F1280);
    await page.locator('select[name=groupement]').selectOption('zone');
    await capturer(page, 'planning-par-zone', F1280);
    await page.locator('select[name=groupement]').selectOption('technicien');
    await page.locator('input[name=du]').fill(demain);
    await page.getByRole('button', { name: 'Jour', exact: true }).click();
    await page.waitForLoadState('networkidle');
    await capturer(page, 'planning-jour', F1280);
    await fermerAdmin(ctx, ETAT);
  }

  // --- Absence : interventions à réaffecter et créneau sans assez de techniciens
  {
    const { ctx, page } = await ouvrirAdmin(navigateur, ETAT, contexteDe(F360));
    await page.goto(`${BASE}/admin/techniciens`, { waitUntil: 'networkidle' });
    const moussa = page.locator('section[aria-label="Moussa Planning"]');
    await moussa.locator('input[name=du]').fill(demain);
    await moussa.locator('input[name=au]').fill(demain);
    await moussa.locator('select[name=motif]').selectOption('MALADIE');
    await moussa.getByRole('button', { name: 'Ajouter l’absence' }).click();
    await page.getByText(/Absence de Moussa Planning ajoutée/).waitFor();
    await capturer(page, 'techniciens', F360);
    await page.goto(planning, { waitUntil: 'networkidle' });
    await page.getByText(/à réaffecter/).first().waitFor();
    await capturer(page, 'planning-alertes', F360);
    await page.goto(`${BASE}/admin`, { waitUntil: 'networkidle' });
    await capturer(page, 'tableau-de-bord', F360);
    await page.goto(`${BASE}/admin/commandes/${c}`, { waitUntil: 'networkidle' });
    await page.locator('bi-affectation-technicien', { hasText: 'Absent ce jour-là' }).waitFor();
    await capturer(page, 'commande-suggestions', F360);
    await fermerAdmin(ctx, ETAT);
  }
  {
    const { ctx, page } = await ouvrirAdmin(navigateur, ETAT, contexteDe(F1280));
    await page.goto(planning, { waitUntil: 'networkidle' });
    await capturer(page, 'planning-alertes', F1280);
    await page.goto(`${BASE}/admin/techniciens`, { waitUntil: 'networkidle' });
    await page.locator('section[aria-label="Moussa Planning"]').getByRole('button', { name: 'Supprimer' }).click();
    await page.getByText('Absence supprimée.').waitFor();
    await fermerAdmin(ctx, ETAT);
  }

  // --- Feuille de route : écran puis impression (PDF)
  for (const f of [F360, F1280]) {
    const { ctx, page } = await ouvrirAdmin(navigateur, ETAT, contexteDe(f));
    await page.goto(planning, { waitUntil: 'networkidle' });
    await page.locator('input[name=du]').fill(demain);
    await page.getByRole('button', { name: 'Jour', exact: true }).click();
    await page.waitForLoadState('networkidle');
    await page.getByRole('link', { name: 'Feuille de route' }).locator('visible=true').first().click();
    await page.getByRole('button', { name: 'Imprimer ou enregistrer en PDF' }).waitFor();
    await capturer(page, 'feuille-de-route', f);
    if (f.nom === '1280') {
      await page.emulateMedia({ media: 'print' });
      note(await page.locator('.cadre__barre').isVisible(), 'le menu ne doit pas être imprimé');
      await page.pdf({ path: `${SORTIE}/feuille-de-route.pdf`, format: 'A4', margin: { top: '12mm', bottom: '12mm', left: '12mm', right: '12mm' } });
      await page.screenshot({ path: `${SORTIE}/feuille-de-route-impression.png`, fullPage: true });
    } else {
      await capturer(page, 'planning-feuille', f);
    }
    await fermerAdmin(ctx, ETAT);
  }

  // --- Facture complémentaire : fiche admin (avoir) et suivi du client
  const complementaire = process.env.NUMERO_COMPLEMENTAIRE;
  if (complementaire) {
    for (const f of [F360, F1280]) {
      const { ctx, page } = await ouvrirAdmin(navigateur, ETAT, contexteDe(f));
      await page.goto(`${BASE}/admin/commandes/${complementaire}`, { waitUntil: 'networkidle' });
      await page.getByRole('button', { name: 'Faire un avoir' }).click();
      await page.getByRole('button', { name: 'Ajouter une unité de' }).first().click();
      await page.locator('textarea[name=motif]').fill('Mètre de liaison non posé');
      await capturer(page, 'commande-avoir-complementaire', f);
      if (f.nom === '1280') {
        await page.getByRole('button', { name: 'Valider le retour' }).click();
        await confirmerSiDemande(page);
        await page.getByText(/Retour enregistré/).waitFor();
        await capturer(page, 'commande-avoir-fait', f);
        await page.getByRole('button', { name: 'Renvoyer le lien de suivi' }).click();
        await page.getByText('Nouveau lien de suivi envoyé au client.').waitFor();
      }
      await fermerAdmin(ctx, ETAT);
    }
    const message = await courriel(`subject:"${complementaire}" subject:suivi`).catch(() => null);
    const lien = message?.HTML.match(/https?:\/\/[^"'\s<>]*\/suivi\/[A-Za-z0-9_-]+/)?.[0];
    if (lien) {
      for (const f of [F360, F1280]) {
        const contexte = await navigateur.newContext(contexteDe(f));
        const page = await contexte.newPage();
        await page.goto(lien.replace(/^https?:\/\/[^/]+/, BASE), { waitUntil: 'networkidle' });
        await page.getByText(/Facture complémentaire/).waitFor();
        await capturer(page, 'suivi-documents', f);
        await contexte.close();
      }
    } else {
      note(true, 'KO lien de suivi introuvable dans Mailpit');
    }

    // --- La même commande dans le compte client (rattachée le temps du parcours par lancer-planning.sh)
    if (process.env.CLIENT_MOT_DE_PASSE) {
      for (const f of [F360, F1280]) {
        const contexte = await navigateur.newContext(contexteDe(f));
        const page = await contexte.newPage();
        await page.goto(`${BASE}/connexion`, { waitUntil: 'networkidle' });
        const refus = page.getByRole('button', { name: /^(tout )?refuser/i }).first();
        if (await refus.isVisible().catch(() => false)) await refus.click();
        await page.getByLabel(/^\s*Adresse e-mail/).fill(process.env.CLIENT_EMAIL);
        await page.getByLabel(/^\s*Mot de passe/).fill(process.env.CLIENT_MOT_DE_PASSE);
        await page.getByRole('button', { name: /se connecter/i }).click();
        await page.getByRole('heading', { name: /Bonjour/ }).waitFor();
        await page.goto(`${BASE}/compte/commandes/${complementaire}`, { waitUntil: 'networkidle' });
        await page.getByRole('button', { name: /Facture complémentaire/ }).waitFor();
        await page.getByRole('button', { name: /^\s*Avoir/ }).first().waitFor();
        const telechargement = page.waitForEvent('download');
        await page.getByRole('button', { name: /Facture complémentaire/ }).click();
        console.log(`OK facture complémentaire téléchargée : ${(await telechargement).suggestedFilename()}`);
        await capturer(page, 'compte-commande', f);
        await contexte.close();
      }
    }
  }
}
await navigateur.close();
console.log(`${bilan.connexions} connexion(s) admin consommée(s) ; ${bilan.constats} constat(s) à examiner.`);
