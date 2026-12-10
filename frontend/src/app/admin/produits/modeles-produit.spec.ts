import {
  apercuGoogle,
  etatCompteur,
  grouper,
  resumeImport,
  slugDepuis,
  statutProduit,
  valeursInapplicables,
  valeursPourEnvoi,
  DefinitionCaracteristique,
} from './modeles-produit';

const saisie = { nom: 'Haier Frostline 15', slug: 'haier-frostline-15', metaTitre: '', metaDescription: '', descriptionCourte: '' };

describe('apercuGoogle', () => {
  it('compose le titre « titre | nom du site » et reprend le nom du produit sans titre SEO', () => {
    const a = apercuGoogle(saisie, 'Boutique Dakar', 'https://exemple.sn/');
    expect(a.titre).toBe('Haier Frostline 15 | Boutique Dakar');
    expect(a.adresse).toBe('exemple.sn › produit › haier-frostline-15');
  });

  it('préfère le titre SEO et la méta-description, sinon la description courte (signalé)', () => {
    const avecMeta = apercuGoogle({ ...saisie, metaTitre: 'Split mural 15 pouces', metaDescription: 'Livraison à Dakar en 24 h.' }, 'B', '');
    expect(avecMeta.titre).toBe('Split mural 15 pouces | B');
    expect(avecMeta.description).toBe('Livraison à Dakar en 24 h.');
    expect(avecMeta.descriptionDeSecours).toBe(false);

    const secours = apercuGoogle({ ...saisie, descriptionCourte: 'Un split fin.' }, 'B', '');
    expect(secours.description).toBe('Un split fin.');
    expect(secours.descriptionDeSecours).toBe(true);
  });

  it('alerte au-delà des longueurs conseillées', () => {
    const long = apercuGoogle({ ...saisie, metaTitre: 'x'.repeat(65), metaDescription: 'y'.repeat(160) }, 'B', '');
    expect(long.etatTitre).toBe('long');
    expect(long.etatDescription).toBe('long');
    const court = apercuGoogle({ ...saisie, metaDescription: 'y'.repeat(100) }, 'B', '');
    expect(court.etatDescription).toBe('ok');
  });
});

describe('etatCompteur', () => {
  it('distingue conseillé, risque de coupure et refus', () => {
    expect(etatCompteur(60, 60, 70)).toBe('ok');
    expect(etatCompteur(61, 60, 70)).toBe('long');
    expect(etatCompteur(71, 60, 70)).toBe('trop');
  });
});

describe('caractéristiques selon la catégorie', () => {
  const definitions = [{ id: 1 }, { id: 2 }];

  it('signale les valeurs dont la définition ne s\'applique plus', () => {
    expect(valeursInapplicables({ 1: '16', 3: 'Monophasé', 4: '  ' }, definitions)).toEqual([3]);
  });

  it('n\'envoie que les valeurs applicables et non vides', () => {
    expect(valeursPourEnvoi({ 1: ' 16 ', 2: '', 3: 'x' }, definitions)).toEqual([{ definitionId: 1, valeur: '16' }]);
  });

  it('groupe en gardant l\'ordre', () => {
    const d = (id: number, groupe: string) => ({ id, groupe }) as DefinitionCaracteristique;
    expect(grouper([d(1, 'Mémoire'), d(2, 'Évier'), d(3, 'Mémoire')]).map((g) => [g.groupe, g.definitions.length])).toEqual([
      ['Mémoire', 2],
      ['Évier', 1],
    ]);
  });
});

describe('slugDepuis', () => {
  it('retire les accents et les caractères spéciaux', () => {
    expect(slugDepuis('  Évier 27" Premium – 144 W !')).toBe('evier-27-premium-144-w');
  });
});

describe('statutProduit', () => {
  it('donne la priorité au retrait', () => {
    expect(statutProduit({ actif: true, retire: true })).toBe('RETIRE');
    expect(statutProduit({ actif: true, retire: false })).toBe('PUBLIE');
    expect(statutProduit({ actif: false, retire: false })).toBe('MASQUE');
  });
});

describe('resumeImport', () => {
  it('accorde « inchangée »', () => {
    expect(resumeImport({ creees: 1, modifiees: 2, inchangees: 1, erreurs: 0 })).toBe('1 à créer · 2 à modifier · 1 inchangée · 0 en erreur');
    expect(resumeImport({ creees: 0, modifiees: 0, inchangees: 3, erreurs: 1 })).toContain('3 inchangées');
  });
});
