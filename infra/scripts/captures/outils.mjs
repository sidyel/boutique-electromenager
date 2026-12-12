// Aides communes aux contrôles visuels : mesures dans la page et session admin unique (une seule connexion, storageState).
// Variables : BASE, ADMIN_EMAIL, ADMIN_MOT_DE_PASSE, ADMIN_TOTP_SECRET.
import { createHmac } from 'node:crypto';
import { existsSync } from 'node:fs';

export const BASE = process.env.BASE ?? 'http://localhost:8088';
const EMAIL = process.env.ADMIN_EMAIL ?? 'admin@exemple.sn';
const MDP = process.env.ADMIN_MOT_DE_PASSE ?? '';
const SECRET = process.env.ADMIN_TOTP_SECRET ?? '';

export const bilan = { constats: 0, connexions: 0 };
export const note = (v, texte) => {
  console.log(`${texte}`);
  if (v) bilan.constats++;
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
export async function codeTotp(secret = SECRET) {
  let pas = Math.floor(Date.now() / 30000);
  if (pas <= dernierPas) {
    await new Promise((r) => setTimeout(r, (dernierPas + 1) * 30000 - Date.now() + 500));
    pas = Math.floor(Date.now() / 30000);
  }
  dernierPas = pas;
  const compteur = Buffer.alloc(8);
  compteur.writeBigUInt64BE(BigInt(pas));
  const h = createHmac('sha1', base32(secret)).update(compteur).digest();
  const o = h[h.length - 1] & 0x0f;
  return String((h.readUInt32BE(o) & 0x7fffffff) % 1_000_000).padStart(6, '0');
}

export async function mesurer(page, nom, largeur) {
  const r = await page.evaluate(() => {
    const visible = (e) => {
      const b = e.getBoundingClientRect();
      const s = getComputedStyle(e);
      // Hors de l'écran (leurre anti-robots du formulaire de devis) : personne ne peut le toucher
      if (b.right <= 0 || b.left >= innerWidth) return false;
      return b.width > 0 && b.height > 0 && s.visibility !== 'hidden' && s.display !== 'none';
    };
    const petites = [];
    for (const e of document.querySelectorAll('button, a[href], input:not([type=hidden]), select, summary, [role=button]')) {
      if (!visible(e) || e.closest('footer, .lien-evitement, [class*=evitement]')) continue;
      // Une case dans un libellé cliquable (ou un champ dans sa zone bordée) : la cible est le libellé ou la zone
      const cible = e.closest('label, .champ__zone') ?? e;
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

// Le cookie de rafraîchissement tourne et la réutilisation d'un ancien cookie révoque la session : l'état est
// réenregistré à la fermeture de chaque contexte, et les contextes admin ne tournent jamais en parallèle.
export async function ouvrirAdmin(navigateur, etat, options) {
  if (!MDP || !SECRET) throw new Error('ADMIN_MOT_DE_PASSE et ADMIN_TOTP_SECRET sont requis');
  const ctx = await navigateur.newContext({ ...options, ...(existsSync(etat) ? { storageState: etat } : {}) });
  const p = await ctx.newPage();
  await p.goto(`${BASE}/admin`, { waitUntil: 'networkidle' });
  if (p.url().includes('/admin/connexion')) {
    await p.getByLabel(/Adresse e-mail/).fill(EMAIL);
    await p.getByLabel(/Mot de passe/).fill(MDP);
    await p.getByRole('button', { name: /continuer/i }).click();
    await p.getByLabel(/Code de votre application/).waitFor();
    await p.getByLabel(/Code de votre application/).fill(await codeTotp());
    await p.getByRole('button', { name: /se connecter/i }).click();
    await p.waitForURL(`${BASE}/admin`);
    bilan.connexions++;
  }
  return { ctx, page: p };
}
export async function fermerAdmin(ctx, etat) {
  await ctx.storageState({ path: etat });
  await ctx.close();
}
