/**
 * Réduit une photo dans le navigateur avant son envoi : les téléphones produisent des images de 48 à 108 mégapixels,
 * refusées par le serveur (8000 px, 5 Mo) et coûteuses en données mobiles. Le serveur garde tous ses contrôles.
 *
 * En cas de doute (format que le navigateur ne sait pas lire, comme le HEIC hors Safari, ou mémoire insuffisante),
 * le fichier part tel quel et c'est le serveur qui juge.
 */

/** Plus grand côté visé, en pixels. */
export const COTE_CIBLE = 2400;
/** Poids au-delà duquel une photo est réencodée même si elle est assez petite (limite du serveur). */
export const POIDS_MAX = 5 * 1024 * 1024;
/**
 * Plancher de qualité d'une photo produit : une grande photo n'est jamais réduite sous 800 px de plus petit côté
 * (zoom net). Ce n'est pas le minimum du serveur (`boutique.medias.images.cote-min.produit`, 600 px) : une photo
 * déjà plus petite part telle quelle, jamais agrandie, et le serveur l'accepte dès 600 px avec un avertissement.
 */
export const COTE_MIN_PRODUIT = 800;
/** Plus petit côté minimal d'une bannière (`boutique.medias.images.cote-min.banniere`). */
export const COTE_MIN_BANNIERE = 600;

const COTE_MAX_SERVEUR = 8000;
const QUALITE = 0.85;
const PHOTOS = /^image\/(jpeg|png|webp|heic|heif)$/;

export interface ImageDecodee {
  /** Dimensions telles que la photo s'affiche (orientation EXIF appliquée). */
  largeur: number;
  hauteur: number;
  encoder(largeur: number, hauteur: number, type: string, qualite: number): Promise<Blob | null>;
  liberer(): void;
}

export type Decodeur = (fichier: File) => Promise<ImageDecodee>;

export function dimensionsReduites(largeur: number, hauteur: number, coteMin = 1): { largeur: number; hauteur: number } {
  const grand = Math.max(largeur, hauteur);
  const petit = Math.min(largeur, hauteur);
  // Une photo très allongée garde son plus petit côté au minimum exigé, sans dépasser la limite du serveur
  const facteur = Math.min(1, COTE_MAX_SERVEUR / grand, Math.max(COTE_CIBLE / grand, coteMin / petit));
  return { largeur: Math.round(largeur * facteur), hauteur: Math.round(hauteur * facteur) };
}

export async function reduirePhoto(fichier: File, coteMin = 1, decoder: Decodeur = decoderDansLeNavigateur): Promise<File> {
  // Certains navigateurs ne donnent aucun type aux fichiers HEIC
  if (!PHOTOS.test(fichier.type) && !/\.hei[cf]$/i.test(fichier.name)) return fichier;
  let image: ImageDecodee | undefined;
  try {
    image = await decoder(fichier);
    const cible = dimensionsReduites(image.largeur, image.hauteur, coteMin);
    if (cible.largeur === image.largeur && fichier.size <= POIDS_MAX) return fichier;
    // PNG et WebP peuvent avoir un fond transparent, que le JPEG ne sait pas garder
    const voulu = fichier.type === 'image/png' || fichier.type === 'image/webp' ? 'image/webp' : 'image/jpeg';
    let reduite = await image.encoder(cible.largeur, cible.hauteur, voulu, QUALITE);
    // Navigateur sans encodeur WebP (Safari) : il rend un PNG, trop lourd pour une photo
    if (reduite && reduite.type !== voulu) reduite = await image.encoder(cible.largeur, cible.hauteur, 'image/jpeg', QUALITE);
    if (!reduite) return fichier;
    const extension = reduite.type === 'image/webp' ? 'webp' : 'jpg';
    return new File([reduite], `${fichier.name.replace(/\.[^.]*$/, '')}.${extension}`, { type: reduite.type });
  } catch {
    return fichier;
  } finally {
    image?.liberer();
  }
}

/** Élément `img` : applique l'orientation EXIF et réduit au dessin, sans copie intermédiaire en pleine taille. */
async function decoderDansLeNavigateur(fichier: File): Promise<ImageDecodee> {
  const url = URL.createObjectURL(fichier);
  const image = new Image();
  try {
    image.src = url;
    await image.decode();
  } catch (e) {
    URL.revokeObjectURL(url);
    throw e;
  }
  return {
    largeur: image.naturalWidth,
    hauteur: image.naturalHeight,
    encoder: (largeur, hauteur, type, qualite) =>
      new Promise((resoudre) => {
        const toile = document.createElement('canvas');
        toile.width = largeur;
        toile.height = hauteur;
        const dessin = toile.getContext('2d');
        if (!dessin) return resoudre(null);
        if (type === 'image/jpeg') {
          // Fond blanc sous les zones transparentes (sinon noires en JPEG) : valeur de pixel, pas une couleur du thème
          dessin.fillStyle = 'white';
          dessin.fillRect(0, 0, largeur, hauteur);
        }
        dessin.imageSmoothingQuality = 'high';
        dessin.drawImage(image, 0, 0, largeur, hauteur);
        toile.toBlob(
          (blob) => {
            toile.width = 0; // rend la mémoire tout de suite (iPhone)
            resoudre(blob);
          },
          type,
          qualite,
        );
      }),
    liberer: () => URL.revokeObjectURL(url),
  };
}
