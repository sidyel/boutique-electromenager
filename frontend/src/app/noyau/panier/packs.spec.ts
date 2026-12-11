import { corpsPack, formulaireVide } from '../../admin/catalogue/modeles-packs';
import { blocageInstallation, montantsCommande } from '../../fonctionnalites/commande/brouillon-commande';
import { articlesDeSuivi } from '../../fonctionnalites/commande/page-suivi/articles-achat';
import { LignePack, SuiviCommande, ZoneLivraison } from '../api/modeles';
import { pack as packLd } from '../seo/donnees-structurees';
import { articlesSuivis, panierVide } from './articles-suivis';
import { ligne, panier } from './panier.donnees-test';

const PACK: LignePack = {
  id: 1,
  packId: 7,
  sku: 'PACK-CLIM',
  nom: 'Pack chambre',
  slug: 'pack-chambre',
  image: null,
  prixUnitaire: 400_000,
  prixPrecedent: null,
  quantite: 2,
  quantiteMax: 3,
  totalLigne: 800_000,
  economie: 40_000,
  avecInstallation: true,
  composition: ['1 × Climatiseur', '1 × Installation'],
  probleme: null,
};

describe('Packs', () => {
  it('dans le panier, un pack est un seul article sous sa référence, et le panier n’est pas vide', () => {
    const p = panier([], { packs: [PACK], sousTotal: 800_000 });
    expect(panierVide(p)).toBe(false);
    expect(articlesSuivis(p).map((a) => [a.sku, a.prix, a.quantite])).toEqual([['PACK-CLIM', 400_000, 2]]);
  });

  it('dans l’achat, les composants sont remplacés par le pack', () => {
    const base = { libelleVariante: '', imageUrl: null, prixUnitaire: 10, quantite: 1, totalLigne: 10, marque: '', categorie: '', nomProduit: 'x' };
    const lignes: SuiviCommande['lignes'] = [
      { ...base, sku: 'SEUL', type: 'PRODUIT' },
      { ...base, sku: 'COMPOSANT', type: 'PRODUIT', pack: 'Pack : Pack chambre' },
      { ...base, sku: 'POSE', type: 'PRESTATION', pack: 'Pack : Pack chambre' },
    ];
    const articles = articlesDeSuivi(lignes, [
      { sku: 'PACK-CLIM', nom: 'Pack chambre', imageUrl: null, prixUnitaire: 400_000, quantite: 1, total: 400_000 },
    ]);
    expect(articles.map((a) => a.sku)).toEqual(['SEUL', 'PACK-CLIM']);
  });

  it('un pack installé est bloqué hors zone, comme une installation choisie', () => {
    expect(blocageInstallation(panier([], { packs: [PACK] }), null, true)).toContain('installation');
    expect(blocageInstallation(panier([ligne()]), null, true)).toBeNull();
  });

  it('tunnel : le déplacement est compté pour l’installation comprise dans un pack, comme au serveur', () => {
    const zone = { tarif: 2_000, supplementDeplacement: 3_000 } as ZoneLivraison;
    const p = panier([], { packs: [PACK], sousTotal: 800_000 });
    expect(montantsCommande(p, zone, false)).toEqual({ frais: 2_000, installation: 0, deplacement: 3_000, total: 805_000 });
    expect(montantsCommande(p, zone, true).deplacement).toBe(0);
  });

  it('données structurées : un produit avec son offre et sa référence', () => {
    const ld = packLd(
      {
        id: 7, slug: 'pack-chambre', sku: 'PACK-CLIM', nom: 'Pack chambre', descriptionCourte: 'Clim et pose',
        description: null, images: [{ url: '/demo/a.webp', texteAlternatif: null }], prix: 400_000, economie: null,
        prixSepare: null, disponible: false, quantiteMax: 0, avecInstallation: true, dureeCreneaux: 1,
        composition: [], metaTitre: null, metaDescription: null, dateFin: null,
      },
      'https://exemple.sn',
    );
    expect(ld['sku']).toBe('PACK-CLIM');
    expect(ld['image']).toEqual(['https://exemple.sn/demo/a.webp']);
    expect(ld['offers']).toMatchObject({
      price: 400_000,
      priceCurrency: 'XOF',
      url: 'https://exemple.sn/pack/pack-chambre',
      availability: 'https://schema.org/OutOfStock',
    });
  });

  it('formulaire d’administration : référence en majuscules, dates en heure de Dakar, champs vides absents', () => {
    const f = { ...formulaireVide(), nom: ' Pack ', sku: 'pk-1', prix: 100, dateDebut: '2027-01-05T08:30' };
    expect(corpsPack(f, 3)).toMatchObject({
      nom: 'Pack', sku: 'PK-1', slug: null, dateDebut: '2027-01-05T08:30:00Z', dateFin: null, version: 3,
    });
  });
});
