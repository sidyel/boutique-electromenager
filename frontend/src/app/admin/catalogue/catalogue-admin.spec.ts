import { Type } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, TestRequest, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { pomperJusquAuRepos } from '../../test-utils/pomper-jusqu-au-repos';
import { CategoriesAdmin } from './categories-admin';
import { CollectionsAdmin } from './collections-admin';
import { DefinitionsAdmin } from './definitions-admin';
import { MarquesAdmin } from './marques-admin';
import {
  DetailCategorie, DetailCollection, DetailMarque, LigneCollection, LigneDefinition, LigneMarque, NoeudCategorie, construireArbre,
} from './modeles-catalogue';

type Repondeur = (r: TestRequest) => unknown;

async function monter<T>(composant: Type<T>, repondeur: Repondeur) {
  TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
  const fixture = TestBed.createComponent(composant);
  const http = TestBed.inject(HttpTestingController);
  fixture.detectChanges();
  await repos(fixture, http, repondeur);
  return { fixture, http, el: fixture.nativeElement as HTMLElement };
}

/** Répond aux appels en attente jusqu'au repos ; un corps `undefined` signale un appel imprévu (le test échoue). */
async function repos(fixture: ComponentFixture<unknown>, http: HttpTestingController, repondeur: Repondeur) {
  await pomperJusquAuRepos({
    fixture,
    repondre: () => {
      const appels = http.match(() => true);
      for (const appel of appels) {
        const corps = repondeur(appel);
        if (corps === undefined) throw new Error(`Appel inattendu : ${appel.request.method} ${appel.request.urlWithParams}`);
        if (corps instanceof Error) {
          const statut = (corps as Error & { statut?: number }).statut ?? 409;
          appel.flush((corps as Error & { corps: object }).corps, { status: statut, statusText: 'Erreur' });
        }
        else appel.flush(corps as object);
      }
      return appels.length;
    },
  });
}

function erreur409(corps: object): Error & { corps: object } {
  return Object.assign(new Error('409'), { corps });
}

function erreur400(corps: object): Error & { corps: object; statut: number } {
  return Object.assign(new Error('400'), { corps, statut: 400 });
}

function bouton(el: HTMLElement, texte: string): HTMLButtonElement {
  return [...el.querySelectorAll('button')].find((b) => b.textContent?.trim().startsWith(texte)) as HTMLButtonElement;
}

function saisir(el: HTMLElement, nom: string, valeur: string): void {
  const champ = el.querySelector<HTMLInputElement>(`[name=${nom}]`)!;
  champ.value = valeur;
  champ.dispatchEvent(new Event('input'));
}

function noeud(id: number, nom: string, parentId: number | null, position: number, actif = true): NoeudCategorie {
  return { id, version: 0, nom, slug: nom.toLowerCase(), parentId, actif, position, produits: 2, produitsPublies: 2 };
}

const ARBRE = [noeud(1, 'Climatiseurs', null, 0), noeud(2, 'Splits', 1, 0), noeud(3, 'Bureau', 1, 1), noeud(4, 'Réseau', null, 1)];

describe('construireArbre', () => {
  it('place les enfants sous leur parent, par position, avec leur profondeur et leurs frères', () => {
    const lignes = construireArbre([ARBRE[3], ARBRE[2], ARBRE[1], ARBRE[0]]);
    expect(lignes.map((l) => `${'-'.repeat(l.profondeur)}${l.noeud.nom}`)).toEqual(['Climatiseurs', '-Splits', '-Bureau', 'Réseau']);
    expect(lignes[1].freres).toEqual([2, 3]);
    expect(lignes[0].freres).toEqual([1, 4]);
  });
});

describe('CategoriesAdmin', () => {
  it("descendre une catégorie envoie l'ordre complet de son niveau avec les deux voisines échangées", async () => {
    let corps: unknown = null;
    const { fixture, http, el } = await monter(CategoriesAdmin, (r) => {
      if (r.request.url === '/api/admin/categories/ordre') {
        corps = r.request.body;
        return [noeud(1, 'Climatiseurs', null, 0), noeud(2, 'Splits', 1, 1), noeud(3, 'Bureau', 1, 0), noeud(4, 'Réseau', null, 1)];
      }
      return r.request.url === '/api/admin/categories' ? ARBRE : undefined;
    });

    el.querySelector<HTMLButtonElement>('[aria-label="Descendre Splits"]')!.click();
    await repos(fixture, http, (r) => (r.request.url === '/api/admin/categories/ordre'
      ? ((corps = r.request.body), [noeud(1, 'Climatiseurs', null, 0), noeud(3, 'Bureau', 1, 0), noeud(2, 'Splits', 1, 1), noeud(4, 'Réseau', null, 1)])
      : undefined));
    expect(corps).toEqual({ parentId: 1, ids: [3, 2] });
    const noms = [...el.querySelectorAll('.noeud__nom')].map((n) => n.textContent);
    expect(noms).toEqual(['Climatiseurs', 'Bureau', 'Splits', 'Réseau']);
    // La première de son niveau ne peut pas monter, la dernière ne peut pas descendre
    expect(el.querySelector<HTMLButtonElement>('[aria-label="Monter Bureau"]')!.disabled).toBe(true);
    expect(el.querySelector<HTMLButtonElement>('[aria-label="Descendre Splits"]')!.disabled).toBe(true);
  });

  it("annonce la redirection 301 d'un changement d'adresse et la cible d'une désactivation", async () => {
    const detail: DetailCategorie = {
      id: 2, version: 3, nom: 'Splits', slug: 'splits', parentId: 1, description: null, imageUrl: null, banniereUrl: null, actif: true,
      position: 0, metaTitre: null, metaDescription: null, texteSeo: null, categorieGoogle: null, produits: 2, sousCategories: 0, definitions: 4,
      adresseSiDesactivee: '/categorie/climatiseurs',
    };
    const { fixture, el } = await monter(CategoriesAdmin, (r) =>
      r.request.url === '/api/admin/categories' ? ARBRE : r.request.url === '/api/admin/categories/2' ? detail : undefined);
    const http = TestBed.inject(HttpTestingController);

    el.querySelectorAll<HTMLButtonElement>('.noeud__ouvrir')[1].click();
    await repos(fixture, http, (r) => (r.request.url === '/api/admin/categories/2' ? detail : undefined));

    saisir(el, 'slug', 'climatiseurs-splits');
    fixture.detectChanges();
    expect(el.textContent).toContain('/categorie/splits');
    expect(el.textContent).toContain('redirigera définitivement (301)');

    const case_ = el.querySelector<HTMLInputElement>('input[name=actif]')!;
    case_.click();
    fixture.detectChanges();
    expect(el.textContent).toContain('redirigera (301) vers /categorie/climatiseurs');
  });
});

function def(id: number, partiel: Partial<LigneDefinition> = {}): LigneDefinition {
  return {
    id, version: 0, categorieId: 2, categorie: 'Splits', herite: false, cle: `cle_${id}`, libelle: `Caractéristique ${id}`, unite: null,
    type: 'TEXTE', groupe: 'Général', filtrable: false, cleRecherche: false, ordre: id, ordreCarte: null, libelleCourt: null, options: null,
    valeurs: 0, produits: 0, ...partiel,
  };
}

describe('DefinitionsAdmin', () => {
  async function ouvrirDefinition(valeurs: number) {
    const lignes = [def(10, { categorie: 'Climatiseurs', categorieId: 1, herite: true }), def(11, { valeurs, produits: valeurs })];
    const contexte = await monter(DefinitionsAdmin, (r) =>
      r.request.url === '/api/admin/categories' ? ARBRE : r.request.url.endsWith('definitions-caracteristiques') ? lignes : undefined);
    const select = contexte.el.querySelector<HTMLSelectElement>('select[name=categorie]')!;
    select.value = '2';
    select.dispatchEvent(new Event('change'));
    await repos(contexte.fixture, contexte.http, (r) => (r.request.url.endsWith('definitions-caracteristiques') ? lignes : undefined));
    return { ...contexte, lignes };
  }

  it('une définition héritée est affichée mais ne se modifie pas ici', async () => {
    const { el } = await ouvrirDefinition(0);
    const ouvrir = el.querySelectorAll<HTMLButtonElement>('.def__ouvrir');
    expect(ouvrir[0].disabled).toBe(true);
    expect(ouvrir[0].textContent).toContain('Définie sur « Climatiseurs »');
    expect(ouvrir[1].disabled).toBe(false);
  });

  it("avertit du nombre de valeurs avant la suppression et le renvoie au serveur", async () => {
    const { fixture, http, el, lignes } = await ouvrirDefinition(12);
    el.querySelectorAll<HTMLButtonElement>('.def__ouvrir')[1].click();
    fixture.detectChanges();
    // ngModel applique « disabled » après un tour de micro-tâches
    await fixture.whenStable();
    fixture.detectChanges();
    expect(el.querySelector<HTMLInputElement>('input[name=cle]')!.readOnly).toBe(true);
    expect(el.querySelector<HTMLSelectElement>('select[name=type]')!.disabled).toBe(true);

    bouton(el, 'Supprimer').click();
    await repos(fixture, http, (r) => (r.request.url === '/api/admin/definitions-caracteristiques/11' ? lignes[1] : undefined));
    expect(el.querySelector('[role=dialog]')!.textContent).toContain('12 valeur(s)');
    expect(el.querySelector('[role=dialog]')!.textContent).toContain('irréversible');

    let urlSuppression = '';
    bouton(el, 'Supprimer avec ses 12 valeur(s)').click();
    await repos(fixture, http, (r) => {
      if (r.request.method === 'DELETE') {
        urlSuppression = r.request.urlWithParams;
        return {};
      }
      return r.request.url.endsWith('definitions-caracteristiques') ? [lignes[0]] : undefined;
    });
    expect(urlSuppression).toBe('/api/admin/definitions-caracteristiques/11?valeurs=12');
    expect(el.querySelector('[role=dialog]')).toBeNull();
    expect(el.textContent).toContain('supprimée avec ses 12 valeur(s)');
  });

  it("redemande confirmation avec le nouveau nombre si des valeurs ont été ajoutées entre-temps (409)", async () => {
    const { fixture, http, el, lignes } = await ouvrirDefinition(3);
    el.querySelectorAll<HTMLButtonElement>('.def__ouvrir')[1].click();
    fixture.detectChanges();
    bouton(el, 'Supprimer').click();
    await repos(fixture, http, (r) => (r.request.url === '/api/admin/definitions-caracteristiques/11' ? lignes[1] : undefined));

    bouton(el, 'Supprimer avec ses 3 valeur(s)').click();
    await repos(fixture, http, (r) => {
      if (r.request.method === 'DELETE') return erreur409({ code: 'CONFIRMATION_REQUISE', detail: 'renseignée sur 5 valeur(s)' });
      return r.request.url === '/api/admin/definitions-caracteristiques/11' ? { ...lignes[1], valeurs: 5, produits: 5 } : undefined;
    });
    expect(el.querySelector('[role=dialog]')!.textContent).toContain('5 valeur(s)');
    expect(el.querySelector('[role=dialog]')!.textContent).toContain('a changé');
  });
});

describe('CollectionsAdmin', () => {
  const COLLECTION: LigneCollection = {
    id: 1, titre: 'Black Friday', slug: 'black-friday', actif: true, indexable: false, dateDebut: null, dateFin: null, etat: 'ACTIVE', produits: 3,
  };
  const produit = (id: number, nom: string) => ({ id, slug: nom.toLowerCase(), nom, marque: 'Haier', prixMinimum: 100000, actif: true, enStock: true });
  const DETAIL: DetailCollection = {
    id: 1, version: 4, titre: 'Black Friday', slug: 'black-friday', description: null, actif: true, indexable: false, dateDebut: null, dateFin: null,
    metaTitre: null, metaDescription: null, etat: 'ACTIVE', produits: [produit(7, 'Alpha'), produit(8, 'Bravo'), produit(9, 'Charlie')],
  };

  it("envoie les produits dans l'ordre choisi (monter, retirer, ajouter) avec la version lue", async () => {
    const { fixture, http, el } = await monter(CollectionsAdmin, (r) => (r.request.url === '/api/admin/collections' ? [COLLECTION] : undefined));
    el.querySelector<HTMLButtonElement>('.coll')!.click();
    await repos(fixture, http, (r) => (r.request.url === '/api/admin/collections/1' ? DETAIL : undefined));

    el.querySelector<HTMLButtonElement>('[aria-label="Monter Charlie"]')!.click(); // Alpha, Charlie, Bravo
    fixture.detectChanges();
    el.querySelector<HTMLButtonElement>('[aria-label="Retirer Alpha"]')!.click(); // Charlie, Bravo
    fixture.detectChanges();

    saisir(el, 'rechercheProduit', 'delta');
    bouton(el, 'Chercher').click();
    await repos(fixture, http, (r) => (r.request.url === '/api/admin/collections/produits' && r.request.params.get('q') === 'delta'
      ? [{ id: 12, slug: 'delta', nom: 'Delta', marque: 'Haier', prixMinimum: 90000, enStock: true }] : undefined));
    bouton(el, 'Ajouter').click();
    fixture.detectChanges();

    let corps: { produitIds: number[]; version: number; indexable: boolean } | null = null;
    bouton(el, 'Enregistrer').click();
    await repos(fixture, http, (r) => {
      if (r.request.method === 'PUT') {
        corps = r.request.body;
        return { ...DETAIL, version: 5, produits: [produit(9, 'Charlie'), produit(8, 'Bravo'), produit(12, 'Delta')] };
      }
      return r.request.url === '/api/admin/collections' ? [COLLECTION] : undefined;
    });
    expect(corps).toMatchObject({ produitIds: [9, 8, 12], version: 4, indexable: false });
    expect(el.textContent).toContain('Collection enregistrée.');
  });

  it('refuse un deuxième ajout du même produit', async () => {
    const { fixture, http, el } = await monter(CollectionsAdmin, (r) => (r.request.url === '/api/admin/collections' ? [COLLECTION] : undefined));
    el.querySelector<HTMLButtonElement>('.coll')!.click();
    await repos(fixture, http, (r) => (r.request.url === '/api/admin/collections/1' ? DETAIL : undefined));
    saisir(el, 'rechercheProduit', 'alpha');
    bouton(el, 'Chercher').click();
    await repos(fixture, http, () => [{ id: 7, slug: 'alpha', nom: 'Alpha', marque: 'Haier', prixMinimum: 100000, enStock: true }]);
    expect(bouton(el, 'Ajouté').disabled).toBe(true);
  });
});

// ---------------------------------------------------------------------------------------------- marques et renommages

const ROCH: DetailMarque = {
  id: 5, version: 2, nom: 'Roch', slug: 'roch', logoUrl: null, description: null, metaTitre: null, metaDescription: null, produits: 41,
};

function ligneMarque(d: DetailMarque): LigneMarque {
  return { id: d.id, version: d.version, nom: d.nom, slug: d.slug, logoUrl: d.logoUrl, produits: d.produits };
}

describe('MarquesAdmin', () => {
  it('deux créations à la suite donnent deux marques : le formulaire est vidé après la première', async () => {
    const envois: { methode: string; url: string; corps: { nom: string } }[] = [];
    const creees: DetailMarque[] = [];
    const repondre = (r: TestRequest) => {
      if (r.request.method === 'POST') {
        const corps = r.request.body as { nom: string };
        envois.push({ methode: r.request.method, url: r.request.url, corps });
        const d = { ...ROCH, id: 100 + creees.length, nom: corps.nom, slug: corps.nom.toLowerCase(), produits: 0, version: 0 };
        creees.push(d);
        return d;
      }
      return r.request.url === '/api/admin/marques' ? creees.map(ligneMarque) : undefined;
    };
    const { fixture, http, el } = await monter(MarquesAdmin, repondre);

    bouton(el, 'Nouvelle marque').click();
    await repos(fixture, http, repondre);
    saisir(el, 'nom', 'Elactron');
    bouton(el, 'Enregistrer').click();
    await repos(fixture, http, repondre);

    expect(el.textContent).toContain('Marque « Elactron » créée.');
    expect(el.querySelector<HTMLInputElement>('[name=nom]')!.value).toBe('');
    expect(el.querySelector('#titre-marque')!.textContent).toContain('Nouvelle marque');

    saisir(el, 'nom', 'Roch');
    bouton(el, 'Enregistrer').click();
    await repos(fixture, http, repondre);

    expect(envois.map((e) => `${e.methode} ${e.url} ${e.corps.nom}`)).toEqual([
      'POST /api/admin/marques Elactron', 'POST /api/admin/marques Roch',
    ]);
    expect([...el.querySelectorAll('.marque__nom')].map((n) => n.textContent)).toEqual(['Elactron', 'Roch']);
  });

  it('renommer une marque portée par des produits demande confirmation, puis renvoie avec confirmerRenommage', async () => {
    const urls: string[] = [];
    const { fixture, http, el } = await monter(MarquesAdmin, (r) => (r.request.url === '/api/admin/marques' ? [ligneMarque(ROCH)] : undefined));
    el.querySelector<HTMLButtonElement>('.marque')!.click();
    await repos(fixture, http, (r) => (r.request.url === '/api/admin/marques/5' ? ROCH : undefined));
    await repos(fixture, http, () => undefined);
    expect(el.querySelector<HTMLInputElement>('[name=slug]')!.value).toBe('roch');

    saisir(el, 'nom', 'Elactron');
    bouton(el, 'Enregistrer').click();
    await repos(fixture, http, (r) => {
      if (r.request.method === 'PUT') {
        urls.push(r.request.urlWithParams);
        return erreur409({ code: 'RENOMMAGE_A_CONFIRMER', detail: '41 produits (brouillons compris) passeront de « Roch » à « Elactron ». Confirmez pour continuer.' });
      }
      return r.request.url === '/api/admin/marques' ? [ligneMarque(ROCH)] : undefined;
    });
    expect(el.querySelector('.adm-confirmation')!.textContent).toContain('41 produits (brouillons compris) passeront de « Roch » à « Elactron »');
    // Saisie conservée : rien n'est perdu en attendant la confirmation
    expect(el.querySelector<HTMLInputElement>('[name=nom]')!.value).toBe('Elactron');

    bouton(el, 'Confirmer le renommage').click();
    await repos(fixture, http, (r) => {
      if (r.request.method === 'PUT') {
        urls.push(r.request.urlWithParams);
        expect((r.request.body as { slug: string }).slug).toBe('roch');
        return { ...ROCH, nom: 'Elactron', version: 3 };
      }
      return r.request.url === '/api/admin/marques' ? [ligneMarque({ ...ROCH, nom: 'Elactron' })] : undefined;
    });
    expect(urls).toEqual(['/api/admin/marques/5', '/api/admin/marques/5?confirmerRenommage=true']);
    expect(el.querySelector('.adm-confirmation')).toBeNull();
    expect(el.textContent).toContain('Marque enregistrée.');
  });

  it("affiche l'erreur sous le champ concerné, le marque en rouge et y place le curseur", async () => {
    {
      const { fixture, http, el } = await monter(MarquesAdmin, (r) => (r.request.url === '/api/admin/marques' ? [] : undefined));
      bouton(el, 'Nouvelle marque').click();
      await repos(fixture, http, () => undefined);
      saisir(el, 'nom', 'Roch');
      saisir(el, 'slug', 'roch');
      bouton(el, 'Enregistrer').click();
      await repos(fixture, http, () => erreur409({ code: 'SLUG_DEJA_UTILISE', detail: "L'adresse « roch » est déjà celle d'une autre marque." }));
      // Le curseur est placé au tour suivant, après l'affichage du message
      await new Promise((fin) => setTimeout(fin));

      const slug = el.querySelector<HTMLInputElement>('[name=slug]')!;
      expect(slug.getAttribute('aria-invalid')).toBe('true');
      expect(el.querySelector('#erreur-slug')!.textContent).toContain("déjà celle d'une autre marque");
      expect(slug.getAttribute('aria-describedby')).toBe('erreur-slug');
      expect(document.activeElement).toBe(slug);
      // Le message est sous le champ, pas répété en haut du formulaire
      expect(el.querySelector('form .adm-erreur')).toBeNull();

      bouton(el, 'Enregistrer').click();
      await repos(fixture, http, () => erreur400({
        code: 'VALIDATION', detail: 'Requête invalide.',
        erreurs: [{ champ: 'nom', message: 'ne doit pas être vide' }, { champ: 'metaTitre', message: 'la taille doit être comprise entre 0 et 70' }],
      }));
      expect(el.querySelector('#erreur-nom')!.textContent).toContain('ne doit pas être vide');
      expect(el.querySelector('#erreur-metaTitre')!.textContent).toContain('entre 0 et 70');
      expect(el.querySelector('#erreur-slug')).toBeNull();
      expect(el.querySelector('form .adm-erreur')!.textContent).toContain('Corrigez les champs signalés en rouge.');
    }
  });
});

describe('renommage confirmé : catégories, collections et caractéristiques', () => {
  it('catégorie : confirmation puis envoi avec confirmerRenommage', async () => {
    const detail: DetailCategorie = {
      id: 2, version: 3, nom: 'Splits', slug: 'splits', parentId: 1, description: null, imageUrl: null, banniereUrl: null, actif: true,
      position: 0, metaTitre: null, metaDescription: null, texteSeo: null, categorieGoogle: null, produits: 2, sousCategories: 0, definitions: 4,
      adresseSiDesactivee: null,
    };
    const urls: string[] = [];
    const { fixture, http, el } = await monter(CategoriesAdmin, (r) => (r.request.url === '/api/admin/categories' ? ARBRE : undefined));
    el.querySelectorAll<HTMLButtonElement>('.noeud__ouvrir')[1].click();
    await repos(fixture, http, (r) => (r.request.url === '/api/admin/categories/2' ? detail : undefined));
    await repos(fixture, http, () => undefined);
    saisir(el, 'nom', 'Splits muraux');
    bouton(el, 'Enregistrer').click();
    await repos(fixture, http, (r) => {
      if (r.request.method === 'PUT') {
        urls.push(r.request.urlWithParams);
        return erreur409({ code: 'RENOMMAGE_A_CONFIRMER', detail: '2 produits seront rangés sous « Splits muraux » au lieu de « Splits ».' });
      }
      return r.request.url === '/api/admin/categories' ? ARBRE : undefined;
    });
    bouton(el, 'Confirmer le renommage').click();
    await repos(fixture, http, (r) => {
      if (r.request.method === 'PUT') {
        urls.push(r.request.urlWithParams);
        return { ...detail, nom: 'Splits muraux', version: 4 };
      }
      return r.request.url === '/api/admin/categories' ? ARBRE : undefined;
    });
    expect(urls).toEqual(['/api/admin/categories/2', '/api/admin/categories/2?confirmerRenommage=true']);
  });

  it('caractéristique : confirmation puis envoi avec confirmerRenommage', async () => {
    const lignes = [def(11, { libelle: 'Puissance', unite: 'CV', valeurs: 6, produits: 6 })];
    const urls: string[] = [];
    const { fixture, http, el } = await monter(DefinitionsAdmin, (r) =>
      r.request.url === '/api/admin/categories' ? ARBRE : r.request.url.endsWith('definitions-caracteristiques') ? lignes : undefined);
    const select = el.querySelector<HTMLSelectElement>('select[name=categorie]')!;
    select.value = '2';
    select.dispatchEvent(new Event('change'));
    await repos(fixture, http, (r) => (r.request.url.endsWith('definitions-caracteristiques') ? lignes : undefined));
    el.querySelector<HTMLButtonElement>('.def__ouvrir')!.click();
    await repos(fixture, http, () => undefined);
    saisir(el, 'libelle', 'Capacité');
    bouton(el, 'Enregistrer').click();
    await repos(fixture, http, (r) => {
      if (r.request.method === 'PUT') {
        urls.push(r.request.urlWithParams);
        return erreur409({ code: 'RENOMMAGE_A_CONFIRMER', detail: '6 fiches produit afficheront « Capacité (CV) » au lieu de « Puissance (CV) ».' });
      }
      return undefined;
    });
    expect(el.querySelector('.adm-confirmation')!.textContent).toContain('6 fiches produit afficheront');
    bouton(el, 'Confirmer le renommage').click();
    await repos(fixture, http, (r) => {
      if (r.request.method === 'PUT') {
        urls.push(r.request.urlWithParams);
        return { ...lignes[0], libelle: 'Capacité' };
      }
      return r.request.url.endsWith('definitions-caracteristiques') ? lignes : undefined;
    });
    expect(urls).toEqual(['/api/admin/definitions-caracteristiques/11', '/api/admin/definitions-caracteristiques/11?confirmerRenommage=true']);
  });
});

describe("récupérer l'ancienne adresse d'une autre marque", () => {
  it('nomme la marque, demande confirmation puis renvoie avec recupererAdresse (et la garde si un renommage est à confirmer)', async () => {
    const urls: string[] = [];
    const { fixture, http, el } = await monter(MarquesAdmin, (r) => (r.request.url === '/api/admin/marques' ? [ligneMarque(ROCH)] : undefined));
    el.querySelector<HTMLButtonElement>('.marque')!.click();
    await repos(fixture, http, (r) => (r.request.url === '/api/admin/marques/5' ? ROCH : undefined));
    await repos(fixture, http, () => undefined);
    saisir(el, 'slug', 'elactron');
    bouton(el, 'Enregistrer').click();
    await repos(fixture, http, (r) => {
      urls.push(r.request.urlWithParams);
      return erreur409({
        code: 'SLUG_DEJA_UTILISE', recuperable: true, slug: 'elactron', detenteur: 'la marque « Elactron SA »',
        detail: "L'adresse « elactron » est une ancienne adresse de la marque « Elactron SA » : /marque/elactron redirige vers elle (301).",
      });
    });
    expect(el.querySelector('#erreur-slug')!.textContent).toContain('la marque « Elactron SA »');
    // Pas de récupération sans confirmation
    bouton(el, 'Récupérer cette adresse').click();
    fixture.detectChanges();
    expect(el.querySelector('.adm-confirmation')!.textContent).toContain('La redirection vers la marque « Elactron SA » sera supprimée');

    bouton(el, 'Confirmer la récupération').click();
    await repos(fixture, http, (r) => {
      // Le renommage à confirmer relit la liste : seule la modification compte ici
      if (r.request.method !== 'PUT') return r.request.url === '/api/admin/marques' ? [ligneMarque(ROCH)] : undefined;
      urls.push(r.request.urlWithParams);
      return erreur409({ code: 'RENOMMAGE_A_CONFIRMER', detail: "41 produits (brouillons compris) passeront … L'adresse /marque/roch redirigera." });
    });
    bouton(el, 'Confirmer le renommage').click();
    await repos(fixture, http, (r) => {
      if (r.request.method === 'PUT') {
        urls.push(r.request.urlWithParams);
        return { ...ROCH, slug: 'elactron', version: 3 };
      }
      return r.request.url === '/api/admin/marques' ? [ligneMarque(ROCH)] : undefined;
    });
    expect(urls).toEqual([
      '/api/admin/marques/5',
      '/api/admin/marques/5?recupererAdresse=true',
      '/api/admin/marques/5?confirmerRenommage=true&recupererAdresse=true',
    ]);
  });

  it("n'offre pas la récupération de l'adresse actuelle d'une autre marque", async () => {
    const { fixture, http, el } = await monter(MarquesAdmin, (r) => (r.request.url === '/api/admin/marques' ? [] : undefined));
    bouton(el, 'Nouvelle marque').click();
    await repos(fixture, http, () => undefined);
    saisir(el, 'nom', 'Roch');
    bouton(el, 'Enregistrer').click();
    await repos(fixture, http, () => erreur409({ code: 'SLUG_DEJA_UTILISE', recuperable: false, detail: "L'adresse « roch » est l'adresse actuelle de la marque « Roch »." }));
    expect(el.querySelector('#erreur-slug')!.textContent).toContain('adresse actuelle');
    expect(bouton(el, 'Récupérer cette adresse')).toBeUndefined();
  });
});

