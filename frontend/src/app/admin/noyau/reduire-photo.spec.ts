import { COTE_MIN_PRODUIT, Decodeur, POIDS_MAX, dimensionsReduites, reduirePhoto } from './reduire-photo';

function fichier(nom: string, type: string, poids = 100): File {
  return new File([new Uint8Array(poids)], nom, { type });
}

/** Décodeur simulé : note les encodages demandés ; `sansWebp` imite Safari, qui rend alors un PNG. */
function decodeur(largeur: number, hauteur: number, sansWebp = false) {
  const encodages: string[] = [];
  let liberations = 0;
  const decoder: Decodeur = async () => ({
    largeur,
    hauteur,
    encoder: async (l, h, type) => {
      encodages.push(`${l}x${h} ${type}`);
      return new Blob(['x'], { type: sansWebp && type === 'image/webp' ? 'image/png' : type });
    },
    liberer: () => liberations++,
  });
  return { decoder, encodages, liberations: () => liberations };
}

describe('dimensionsReduites', () => {
  it('volumeène le plus grand côté à 2400 px en gardant les proportions', () => {
    expect(dimensionsReduites(12000, 9000)).toEqual({ largeur: 2400, hauteur: 1800 });
    expect(dimensionsReduites(6120, 8160)).toEqual({ largeur: 1800, hauteur: 2400 });
  });

  it('n’agrandit jamais', () => {
    expect(dimensionsReduites(1200, 900, COTE_MIN_PRODUIT)).toEqual({ largeur: 1200, hauteur: 900 });
    expect(dimensionsReduites(500, 400, COTE_MIN_PRODUIT)).toEqual({ largeur: 500, hauteur: 400 });
    // Photo de 600 à 799 px (acceptée par le serveur avec un avertissement) : envoyée telle quelle
    expect(dimensionsReduites(1067, 600, COTE_MIN_PRODUIT)).toEqual({ largeur: 1067, hauteur: 600 });
    expect(dimensionsReduites(799, 799, COTE_MIN_PRODUIT)).toEqual({ largeur: 799, hauteur: 799 });
  });

  it('ne réduit jamais une grande photo produit sous 800 px', () => {
    expect(dimensionsReduites(9000, 900, COTE_MIN_PRODUIT)).toEqual({ largeur: 8000, hauteur: 800 });
    expect(dimensionsReduites(6000, 1000, COTE_MIN_PRODUIT)).toEqual({ largeur: 4800, hauteur: 800 });
  });

  it('garde le plus petit côté au minimum exigé pour une photo allongée', () => {
    expect(dimensionsReduites(8000, 2000, COTE_MIN_PRODUIT)).toEqual({ largeur: 3200, hauteur: 800 });
  });
});

describe('reduirePhoto', () => {
  it('réduit en JPEG une photo de plus de 8000 px et libère l’image', async () => {
    const d = decodeur(12000, 9000);
    const resultat = await reduirePhoto(fichier('IMG_1.JPG', 'image/jpeg'), COTE_MIN_PRODUIT, d.decoder);
    expect(d.encodages).toEqual(['2400x1800 image/jpeg']);
    expect(resultat.name).toBe('IMG_1.jpg');
    expect(resultat.type).toBe('image/jpeg');
    expect(d.liberations()).toBe(1);
  });

  it('laisse intacte une photo déjà assez petite et légère', async () => {
    const d = decodeur(2400, 1600);
    const original = fichier('a.jpg', 'image/jpeg');
    expect(await reduirePhoto(original, 1, d.decoder)).toBe(original);
    expect(d.encodages).toEqual([]);
  });

  it('réencode une photo trop lourde même si ses dimensions conviennent', async () => {
    const d = decodeur(2000, 1500);
    await reduirePhoto(fichier('a.jpg', 'image/jpeg', POIDS_MAX + 1), 1, d.decoder);
    expect(d.encodages).toEqual(['2000x1500 image/jpeg']);
  });

  it('garde la transparence en WebP, ou passe en JPEG si le navigateur ne sait pas l’écrire', async () => {
    const webp = decodeur(4000, 4000);
    expect((await reduirePhoto(fichier('a.png', 'image/png'), 1, webp.decoder)).name).toBe('a.webp');
    const safari = decodeur(4000, 4000, true);
    expect((await reduirePhoto(fichier('a.png', 'image/png'), 1, safari.decoder)).type).toBe('image/jpeg');
    expect(safari.encodages).toEqual(['2400x2400 image/webp', '2400x2400 image/jpeg']);
  });

  it('envoie tel quel un HEIC que le navigateur ne sait pas décoder, même sans type', async () => {
    const original = fichier('IMG_2.HEIC', '');
    const resultat = await reduirePhoto(original, 1, () => Promise.reject(new Error('format inconnu')));
    expect(resultat).toBe(original);
  });

  it('réduit un HEIC que le navigateur sait lire (Safari)', async () => {
    const d = decodeur(8064, 6048);
    const resultat = await reduirePhoto(fichier('IMG_3.heic', 'image/heic'), COTE_MIN_PRODUIT, d.decoder);
    expect(resultat.name).toBe('IMG_3.jpg');
  });

  it('ne touche pas aux SVG', async () => {
    const original = fichier('logo.svg', 'image/svg+xml');
    expect(await reduirePhoto(original, 1, () => Promise.reject(new Error('non appelé')))).toBe(original);
  });
});
