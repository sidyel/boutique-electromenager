import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { ParametresSiteService } from '../../noyau/donnees/parametres-site.service';
import { SeoService } from '../../noyau/seo/seo.service';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { NoeudCategorie } from '../catalogue/modeles-catalogue';
import { ApiAdminService } from '../noyau/api-admin.service';
import { reduirePhoto } from '../noyau/reduire-photo';
import { ApercuGoogle } from './apercu-google';
import { EditeurHtml } from './editeur-html';
import { DetailArticle, ImageArticle, LigneArticle, ProduitLie, slugDepuis } from './modeles-contenu';

const URL = '/api/admin/articles';

interface Formulaire {
  slug: string;
  titre: string;
  extrait: string;
  contenu: string;
  categorieId: number | null;
  nomAuteur: string;
  metaTitre: string;
  metaDescription: string;
  publie: boolean;
}

interface ProduitTrouve {
  id: number;
  slug: string;
  nom: string;
}

/**
 * Articles de blog et guides d'achat : éditeur HTML léger, image de couverture, catégorie, produits liés (maillage
 * interne), publication, aperçu Google, changement d'adresse (l'ancienne redirige en 301).
 */
@Component({
  selector: 'bi-articles-admin',
  imports: [FormsModule, Bouton, EditeurHtml, ApercuGoogle],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .mise-en-page { display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--espace-4); }
    .mise-en-page > * { min-width: 0; }
    input, select, textarea { max-width: 100%; }
    @media (min-width: 64rem) { .mise-en-page { grid-template-columns: minmax(0, 22rem) minmax(0, 1fr); align-items: start; } }
    .liste { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: var(--espace-1); }
    .ligne { display: flex; flex-direction: column; gap: var(--espace-1); width: 100%; min-height: 2.75rem; padding: var(--espace-2) var(--espace-3); font: inherit; text-align: start; color: inherit; background: var(--couleur-surface); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); cursor: pointer; }
    .ligne[aria-current='true'] { border-color: var(--couleur-accent); background: var(--couleur-accent-leger); }
    .ligne__nom { font-weight: 600; overflow-wrap: anywhere; }
    .ligne__meta { color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); }
    .case { display: flex; align-items: center; gap: var(--espace-2); min-height: 2.75rem; }
    .case input { width: 1.5rem; height: 1.5rem; flex: none; }
    .couverture { display: flex; flex-direction: column; gap: var(--espace-2); }
    .couverture img { max-width: 100%; max-height: 12rem; object-fit: contain; background: var(--couleur-fond); border-radius: var(--rayon-sm); }
    input[type='file'] { min-height: 2.75rem; padding-block: var(--espace-2); font-size: 1rem; max-width: 100%; }
    .puces { list-style: none; margin: 0; padding: 0; display: flex; flex-wrap: wrap; gap: var(--espace-2); }
    .puce { display: inline-flex; align-items: center; gap: var(--espace-2); padding: var(--espace-1) var(--espace-2); background: var(--couleur-fond); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); overflow-wrap: anywhere; }
    .puce button { min-width: 2.75rem; min-height: 2.75rem; font: inherit; color: var(--couleur-promo); background: none; border: 0; cursor: pointer; }
    .resultats { list-style: none; margin: 0; padding: 0; }
    .resultats button { width: 100%; min-height: 2.75rem; padding: var(--espace-2) var(--espace-3); font: inherit; text-align: start; color: inherit; background: var(--couleur-surface); border: 1px solid var(--couleur-bordure); cursor: pointer; }
  `,
  template: `
    <main class="conteneur adm-page">
      <h1 class="adm-titre">Articles</h1>
      <div class="adm-actions"><button biBouton type="button" variante="principal" (click)="nouveau()">Nouvel article</button></div>
      <div aria-live="polite">
        @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
        @if (confirmation(); as c) { <p class="adm-info" role="status">{{ c }}</p> }
      </div>

      <div class="mise-en-page">
        <ul class="liste" aria-label="Articles">
          @for (a of articles(); track a.id) {
            <li>
              <button type="button" class="ligne" [attr.aria-current]="selection()?.id === a.id" (click)="ouvrir(a.id)">
                <span class="ligne__nom">{{ a.titre }}</span>
                <span class="ligne__meta">/blog/{{ a.slug }} · {{ a.publie ? 'Publié' : 'Brouillon' }}@if (a.categorieNom) { · {{ a.categorieNom }} }</span>
              </button>
            </li>
          } @empty {
            <li class="ligne__meta">Aucun article.</li>
          }
        </ul>

        @if (ouvert()) {
          <form class="adm-carte adm-formulaire" (ngSubmit)="enregistrer()" #form="ngForm" aria-label="Article">
            <h2>{{ selection() ? "Modifier l'article" : 'Nouvel article' }}</h2>
            <label class="adm-etiquette">Titre
              <input class="adm-saisie" name="titre" required maxlength="200" [(ngModel)]="f.titre" (ngModelChange)="proposerAdresse()" />
            </label>
            <label class="adm-etiquette">Adresse (en minuscules, chiffres et tirets)
              <input class="adm-saisie" name="slug" maxlength="220" autocapitalize="none" autocomplete="off" [(ngModel)]="f.slug" (ngModelChange)="adresseSaisie = true" />
            </label>
            @if (selection() && f.slug !== selection()!.slug) {
              <p class="adm-info" role="status">L'ancienne adresse « /blog/{{ selection()!.slug }} » redirigera vers la nouvelle (301).</p>
            }
            <label class="adm-etiquette">Extrait (résumé court, affiché dans les listes)
              <textarea class="adm-saisie" name="extrait" rows="3" maxlength="500" [(ngModel)]="f.extrait"></textarea>
            </label>

            <div class="adm-etiquette couverture">
              <span>Image de couverture</span>
              @if (couverture().url; as url) {
                <img [src]="url" alt="Couverture de l'article" />
                <button biBouton type="button" variante="fantome" (click)="retirerCouverture()">Retirer l'image</button>
              }
              <input type="file" accept="image/jpeg,image/png,image/webp" [disabled]="envoiImage()" (change)="envoyerCouverture($event)" aria-label="Envoyer une image de couverture" />
            </div>

            <div class="adm-etiquette">
              <span>Contenu</span>
              <bi-editeur-html idChamp="contenu-article" [(valeur)]="f.contenu" />
            </div>

            <label class="adm-etiquette">Catégorie liée (maillage interne)
              <select class="adm-saisie" name="categorieId" [(ngModel)]="f.categorieId">
                <option [ngValue]="null">Aucune</option>
                @for (c of categories(); track c.id) { <option [ngValue]="c.id">{{ c.nom }}</option> }
              </select>
            </label>

            <div class="adm-etiquette">
              <span>Produits liés (12 au plus)</span>
              <ul class="puces" aria-label="Produits liés">
                @for (p of produits(); track p.id) {
                  <li class="puce">{{ p.nom }} <button type="button" [attr.aria-label]="'Retirer ' + p.nom" (click)="retirerProduit(p.id)">✕</button></li>
                }
              </ul>
              <input class="adm-saisie" type="search" inputmode="search" name="rechercheProduit" placeholder="Rechercher un produit à lier" autocomplete="off"
                [ngModel]="recherche()" (ngModelChange)="chercherProduit($event)" />
              @if (trouves().length) {
                <ul class="resultats" aria-label="Produits trouvés">
                  @for (p of trouves(); track p.id) { <li><button type="button" (click)="ajouterProduit(p)">{{ p.nom }}</button></li> }
                </ul>
              }
            </div>

            <label class="adm-etiquette">Auteur affiché (« La rédaction » par défaut)
              <input class="adm-saisie" name="nomAuteur" maxlength="120" autocomplete="off" [(ngModel)]="f.nomAuteur" />
            </label>
            <label class="adm-etiquette">Titre pour Google (facultatif)
              <input class="adm-saisie" name="metaTitre" maxlength="70" [(ngModel)]="f.metaTitre" />
            </label>
            <label class="adm-etiquette">Description pour Google (facultatif, sinon l'extrait)
              <textarea class="adm-saisie" name="metaDescription" rows="3" maxlength="170" [(ngModel)]="f.metaDescription"></textarea>
            </label>
            <bi-apercu-google [titre]="f.titre" [metaTitre]="f.metaTitre" [description]="f.metaDescription" [extrait]="f.extrait" [adresse]="adresseGoogle()" />
            <label class="case"><input type="checkbox" name="publie" [(ngModel)]="f.publie" /> Article publié (visible par les visiteurs)</label>

            @if (erreurFiche(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
            <div class="adm-actions">
              <button biBouton type="submit" variante="principal" [chargement]="envoi()" [disabled]="form.invalid">Enregistrer</button>
              <button biBouton type="button" variante="fantome" (click)="fermer()">Fermer</button>
              @if (selection()) { <button biBouton type="button" variante="danger" (click)="supprimer()">Supprimer</button> }
            </div>
          </form>
        }
      </div>
    </main>
  `,
})
export class ArticlesAdmin implements OnInit {
  private readonly api = inject(ApiAdminService);
  private readonly site = inject(ParametresSiteService);

  protected readonly articles = signal<LigneArticle[]>([]);
  protected readonly categories = signal<{ id: number; nom: string }[]>([]);
  protected readonly selection = signal<DetailArticle | null>(null);
  protected readonly ouvert = signal(false);
  protected readonly erreur = signal<string | null>(null);
  protected readonly erreurFiche = signal<string | null>(null);
  protected readonly confirmation = signal<string | null>(null);
  protected readonly envoi = signal(false);
  protected readonly envoiImage = signal(false);
  protected readonly couverture = signal<{ url: string | null; idPublic: string | null }>({ url: null, idPublic: null });
  protected readonly produits = signal<ProduitLie[]>([]);
  protected readonly recherche = signal('');
  protected readonly trouves = signal<ProduitTrouve[]>([]);
  protected f: Formulaire = vide();
  protected adresseSaisie = false;
  private minuterie: ReturnType<typeof setTimeout> | undefined;

  constructor() {
    inject(SeoService).definirPage({ titre: 'Articles', indexable: false });
  }

  ngOnInit(): void {
    void this.charger();
    void this.chargerCategories();
  }

  protected adresseGoogle(): string {
    const hote = this.site.nomSite().toLowerCase().replace(/\s+/g, '');
    return `${hote ? hote + ' › ' : ''}blog › ${this.f.slug || '…'}`;
  }

  private async charger(): Promise<void> {
    try {
      this.articles.set(await this.api.get<LigneArticle[]>(URL));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  private async chargerCategories(): Promise<void> {
    try {
      const noeuds = await this.api.get<NoeudCategorie[]>('/api/admin/categories');
      this.categories.set(noeuds.map((n) => ({ id: n.id, nom: n.nom })).sort((a, b) => a.nom.localeCompare(b.nom, 'fr')));
    } catch {
      this.categories.set([]);
    }
  }

  protected nouveau(): void {
    this.selection.set(null);
    this.f = vide();
    this.adresseSaisie = false;
    this.couverture.set({ url: null, idPublic: null });
    this.produits.set([]);
    this.reinitialiserRecherche();
    this.erreurFiche.set(null);
    this.ouvert.set(true);
  }

  protected proposerAdresse(): void {
    if (!this.selection() && !this.adresseSaisie) this.f.slug = slugDepuis(this.f.titre);
  }

  protected async ouvrir(id: number): Promise<void> {
    this.erreur.set(null);
    this.confirmation.set(null);
    try {
      this.afficher(await this.api.get<DetailArticle>(`${URL}/${id}`));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  private afficher(d: DetailArticle): void {
    this.selection.set(d);
    this.f = {
      slug: d.slug, titre: d.titre, extrait: d.extrait ?? '', contenu: d.contenu ?? '', categorieId: d.categorieId, nomAuteur: d.nomAuteur,
      metaTitre: d.metaTitre ?? '', metaDescription: d.metaDescription ?? '', publie: d.publie,
    };
    this.adresseSaisie = true;
    this.couverture.set({ url: d.imageCouverture, idPublic: d.imageCouvertureIdPublic });
    this.produits.set(d.produits);
    this.reinitialiserRecherche();
    this.erreurFiche.set(null);
    this.ouvert.set(true);
  }

  protected fermer(): void {
    this.ouvert.set(false);
    this.selection.set(null);
  }

  protected async envoyerCouverture(evenement: Event): Promise<void> {
    const champ = evenement.target as HTMLInputElement;
    const fichier = champ.files?.[0];
    if (!fichier) return;
    this.erreurFiche.set(null);
    this.envoiImage.set(true);
    try {
      const corps = new FormData();
      corps.append('fichier', await reduirePhoto(fichier));
      const image = await this.api.post<ImageArticle>(`${URL}/images`, corps);
      this.couverture.set({ url: image.url, idPublic: image.idPublic });
    } catch (e) {
      this.erreurFiche.set(lireErreur(e).message);
    } finally {
      champ.value = '';
      this.envoiImage.set(false);
    }
  }

  protected retirerCouverture(): void {
    this.couverture.set({ url: null, idPublic: null });
  }

  protected chercherProduit(texte: string): void {
    this.recherche.set(texte);
    clearTimeout(this.minuterie);
    if (texte.trim().length < 2) {
      this.trouves.set([]);
      return;
    }
    this.minuterie = setTimeout(() => void this.lancerRecherche(texte.trim()), 250);
  }

  private async lancerRecherche(texte: string): Promise<void> {
    try {
      const page = await this.api.get<{ elements: { id: number; slug: string; nom: string }[] }>('/api/admin/produits', { q: texte, taille: '8' });
      const dejaLies = new Set(this.produits().map((p) => p.id));
      this.trouves.set(page.elements.filter((p) => !dejaLies.has(p.id)).map((p) => ({ id: p.id, slug: p.slug, nom: p.nom })));
    } catch {
      this.trouves.set([]);
    }
  }

  protected ajouterProduit(p: ProduitTrouve): void {
    if (this.produits().length >= 12) {
      this.erreurFiche.set('12 produits liés au plus.');
      return;
    }
    this.produits.update((l) => [...l, p]);
    this.reinitialiserRecherche();
  }

  protected retirerProduit(id: number): void {
    this.produits.update((l) => l.filter((p) => p.id !== id));
  }

  private reinitialiserRecherche(): void {
    clearTimeout(this.minuterie);
    this.recherche.set('');
    this.trouves.set([]);
  }

  protected async enregistrer(): Promise<void> {
    if (this.envoi()) return;
    this.envoi.set(true);
    this.erreurFiche.set(null);
    this.confirmation.set(null);
    const s = this.selection();
    const corps = {
      slug: this.f.slug.trim(), titre: this.f.titre.trim(), extrait: this.f.extrait.trim() || null, contenu: this.f.contenu || null,
      imageCouverture: this.couverture().url, imageCouvertureIdPublic: this.couverture().idPublic, categorieId: this.f.categorieId,
      produitIds: this.produits().map((p) => p.id), nomAuteur: this.f.nomAuteur.trim() || null, publie: this.f.publie,
      metaTitre: this.f.metaTitre.trim() || null, metaDescription: this.f.metaDescription.trim() || null, version: s?.version ?? null,
    };
    try {
      const d = s ? await this.api.put<DetailArticle>(`${URL}/${s.id}`, corps) : await this.api.post<DetailArticle>(URL, corps);
      this.confirmation.set(s ? 'Article enregistré.' : 'Article créé.');
      await this.charger();
      this.afficher(d);
    } catch (e) {
      const lue = lireErreur(e);
      this.erreurFiche.set(lue.message);
      if (lue.code === 'MODIFICATION_CONCURRENTE') await this.charger();
    } finally {
      this.envoi.set(false);
    }
  }

  protected async supprimer(): Promise<void> {
    const s = this.selection();
    if (!s || !confirm(`Supprimer définitivement l'article « ${s.titre} » et son image de couverture ?`)) return;
    try {
      await this.api.supprimer(`${URL}/${s.id}`);
      this.fermer();
      this.confirmation.set('Article supprimé.');
      await this.charger();
    } catch (e) {
      this.erreurFiche.set(lireErreur(e).message);
    }
  }
}

function vide(): Formulaire {
  return { slug: '', titre: '', extrait: '', contenu: '', categorieId: null, nomAuteur: '', metaTitre: '', metaDescription: '', publie: false };
}
