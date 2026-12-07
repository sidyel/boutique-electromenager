// Code TOTP à partir du secret en base32 ; attend le pas suivant plutôt que de réutiliser un code (refusé par le serveur).
import { createHmac } from 'node:crypto';

function base32(texte) {
  const alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';
  let bits = '';
  for (const c of texte.replace(/=+$/, '').toUpperCase()) bits += alphabet.indexOf(c).toString(2).padStart(5, '0');
  const octets = [];
  for (let i = 0; i + 8 <= bits.length; i += 8) octets.push(parseInt(bits.slice(i, i + 8), 2));
  return Buffer.from(octets);
}

let dernierPas = 0;
export async function codeTotp(secret) {
  // Un autre script a pu utiliser le code du pas courant : on attend toujours le suivant au premier appel
  const precedent = dernierPas || Math.floor(Date.now() / 30000);
  while (Math.floor(Date.now() / 30000) <= precedent) await new Promise((r) => setTimeout(r, 500));
  const pas = Math.floor(Date.now() / 30000);
  dernierPas = pas;
  const compteur = Buffer.alloc(8);
  compteur.writeBigUInt64BE(BigInt(pas));
  const h = createHmac('sha1', base32(secret)).update(compteur).digest();
  const o = h[h.length - 1] & 0x0f;
  return String((h.readUInt32BE(o) & 0x7fffffff) % 1_000_000).padStart(6, '0');
}
