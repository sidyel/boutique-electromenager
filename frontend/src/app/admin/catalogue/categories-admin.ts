import { ChangeDetectionStrategy, Component, ElementRef, OnInit, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { ApiAdminService } from '../noyau/api-admin.service';
import { COTE_MIN_BANNIERE, COTE_MIN_PRODUIT, reduirePhoto } from '../noyau/reduire-photo';
import { EtatFormulaire, RENOMMAGE_A_CONFIRMER } from './etat-formulaire';
import { DetailCategorie, LigneArbre, NoeudCategorie, construireArbre } from './modeles-catalogue';

interface Formulaire {
  nom: string;
  slug: string;
  parentId: number | null;
  actif: boolean;
  description: string;
  metaTitre: string;
  metaDescription: string;
  texteSeo: string;
  categorieGoogle: string;
}

const URL = '/api/admin/categories';

/**
 * Arbre des catégories : ordre des catégories d'un même niveau (boutons monter / descendre, utilisables au doigt),
 * image, bannière, texte SEO, catégorie Google. Les conséquences d'un changement sont annoncées avant l'enregistrement :
 * changer l'adresse garde l'ancienne (301), désactiver redirige vers la parente active la plus proche (ou 410).
 */
@Component({
  selector: 'bi-categories-admin',
  imports: [FormsModule, Bouton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .mise-en-page { display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--espace-4); }
    .mise-en-page > * { min-width: 0; }
    input, select, textarea { max-width: 100%; }
    @media (min-width: 64rem) { .mise-en-page { grid-template-columns: minmax(0, 1fr) minmax(0, 28rem); align-items: start; } }
    .arbre { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: var(--espace-1); }
    .noeud { display: flex; align-items: center; gap: var(--espace-1); }
    .noeud__ouvrir { flex: 1; min-width: 0; min-height: 2.75rem; display: flex; flex-direction: column; align-items: flex-start; justify-content: center; padding: var(--espace-1) var(--espace-3); font: inherit; text-align: start; color: inherit; background: var(--couleur-surface); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); cursor: pointer; }
    .noeud__ouvrir[aria-current='true'] { border-color: var(--couleur-accent); background: var(--couleur-accent-leger); }
    .noeud__nom { font-weight: 600; overflow-wrap: anywhere; }
    .noeud__meta { color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); }
    .noeud--inactif .noeud__nom { text-decoration: line-through; color: var(--couleur-texte-secondaire); }
    .fleche { width: 2.75rem; height: 2.75rem; flex: none; font: inherit; color: inherit; background: var(--couleur-fond); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); cursor: pointer; }
    .fleche:disabled { opacity: 0.35; cursor: default; }
    .rangee { display: grid; gap: var(--espace-3); }
    @media (min-width: 30rem) { .rangee { grid-template-columns: 1fr 1fr; } }
    .case { display: flex; align-items: center; gap: var(--espace-2); min-height: 2.75rem; }
    .case input { width: 1.5rem; height: 1.5rem; }
    .image { display: flex; gap: var(--espace-3); align-items: center; flex-wrap: wrap; }
    .image img { width: 6rem; height: 4rem; object-fit: cover; background: var(--couleur-fond); border-radius: var(--rayon-sm); }
    .mono { font-family: var(--police-mono); overflow-wrap: anywhere; }
    input[type='file'] { min-height: 2.75rem; padding-block: var(--espace-2); font-size: 1rem; max-width: 100%; }
    textarea.adm-saisie { min-height: 6rem; resize: vertical; }
  `,
  template: `
    <main class="conteneur adm-page">
      <h1 class="adm-titre">Catégories</h1>
      <div class="adm-actions">
        <button biBouton type="button" variante="principal" (click)="nouvelle(null)">Nouvelle catégorie</button>
      </div>
      <div aria-live="polite">
        @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
        @if (confirmation(); as c) {
          <p class="adm-info" role="status">{{ c }}
            @if (creee(); as m) { <button biBouton type="button" variante="fantome" (click)="ouvrir(m.id)">Ouvrir « {{ m.nom }} »</button> }
          </p>
        }
      </div>

      <div class="mise-en-page">
        <ul class="arbre" aria-label="Arbre des catégories">
          @for (l of lignes(); track l.noeud.id; let i = $index) {
            <li class="noeud" [class.noeud--inactif]="!l.noeud.actif" [style.margin-inline-start.rem]="l.profondeur * 1.25">
              <button type="button" class="noeud__ouvrir" [attr.aria-current]="selection()?.id === l.noeud.id" (click)="ouvrir(l.noeud.id)">
                <span class="noeud__nom">{{ l.noeud.nom }}</span>
                <span class="noeud__meta">{{ l.noeud.produitsPublies }} produit(s) en ligne
                  @if (l.noeud.produits !== l.noeud.produitsPublies) { sur {{ l.noeud.produits }} }
                  @if (!l.noeud.actif) { · désactivée }</span>
              </button>
              <button type="button" class="fleche" [disabled]="!peutDeplacer(l, -1)" (click)="deplacer(l, -1)"
                      [attr.aria-label]="'Monter ' + l.noeud.nom">▲</button>
              <button type="button" class="fleche" [disabled]="!peutDeplacer(l, 1)" (click)="deplacer(l, 1)"
                      [attr.aria-label]="'Descendre ' + l.noeud.nom">▼</button>
            </li>
          } @empty {
            <li class="adm-info">Aucune catégorie.</li>
          }
        </ul>

        @if (ouvert()) {
          <form class="adm-carte adm-formulaire" (ngSubmit)="enregistrer()" aria-labelledby="titre-fiche">
            <h2 id="titre-fiche">{{ selection() ? 'Modifier « ' + selection()!.nom + ' »' : 'Nouvelle catégorie' }}</h2>

            <label class="adm-etiquette">Nom
              <input class="adm-saisie" name="nom" required maxlength="120" autocomplete="off" [(ngModel)]="f.nom"
                     [attr.aria-invalid]="etat.erreur('nom') ? true : null" [attr.aria-describedby]="etat.erreur('nom') ? 'erreur-nom' : null" />
              @if (etat.erreur('nom'); as m) { <span class="adm-erreur-champ" id="erreur-nom">{{ m }}</span> }
            </label>
            <label class="adm-etiquette">Catégorie parente
              <select class="adm-saisie" name="parentId" [(ngModel)]="f.parentId"
                     [attr.aria-invalid]="etat.erreur('parentId') ? true : null" [attr.aria-describedby]="etat.erreur('parentId') ? 'erreur-parentId' : null" >
                <option [ngValue]="null">Aucune (catégorie principale)</option>
                @for (o of parentsPossibles(); track o.noeud.id) {
                  <option [ngValue]="o.noeud.id">{{ '— '.repeat(o.profondeur) }}{{ o.noeud.nom }}</option>
                }
              </select>
              @if (etat.erreur('parentId'); as m) { <span class="adm-erreur-champ" id="erreur-parentId">{{ m }}</span> }
            </label>
            <label class="adm-etiquette">Adresse (/categorie/…)
              <input class="adm-saisie mono" name="slug" maxlength="140" autocomplete="off" autocapitalize="none" spellcheck="false"
                     [placeholder]="selection() ? 'inchangée si vide' : 'tirée du nom si vide'" [(ngModel)]="f.slug"
                     [attr.aria-invalid]="etat.erreur('slug') ? true : null" [attr.aria-describedby]="etat.erreur('slug') ? 'erreur-slug' : null" />
              @if (etat.erreur('slug'); as m) { <span class="adm-erreur-champ" id="erreur-slug">{{ m }}</span> }
            </label>
            @if (etat.adresseRecuperable(); as a) {
              @if (!etat.recuperationDemandee()) {
                <button biBouton type="button" variante="contour" (click)="etat.recuperationDemandee.set(true)">Récupérer cette adresse</button>
              } @else {
                <div class="adm-alerte adm-confirmation" role="alert">
                  <p>Récupérer <span class="mono">/categorie/{{ a.slug }}</span> ? La redirection vers {{ a.detenteur }} sera supprimée :
                    les liens et les résultats Google qui y menaient ouvriront cette fiche-ci. L'action est inscrite au journal.</p>
                  <div class="adm-actions">
                    <button biBouton type="button" variante="principal" [chargement]="envoi()" (click)="recupererAdresse()">Confirmer la récupération</button>
                    <button biBouton type="button" variante="fantome" (click)="etat.recuperationDemandee.set(false)">Annuler</button>
                  </div>
                </div>
              }
            }
            @if (adresseChangee(); as a) {
              <p class="adm-info" role="status">L'ancienne adresse <span class="mono">/categorie/{{ a }}</span> redirigera définitivement (301)
                vers la nouvelle : le référencement Google est conservé.</p>
            }

            <label class="case"><input type="checkbox" name="actif" [(ngModel)]="f.actif" /> Catégorie visible sur le site</label>
            @if (desactivation(); as d) { <p class="adm-info" role="status">{{ d }}</p> }

            <label class="adm-etiquette">Description courte
              <textarea class="adm-saisie" name="description" maxlength="2000" [(ngModel)]="f.description"
                     [attr.aria-invalid]="etat.erreur('description') ? true : null" [attr.aria-describedby]="etat.erreur('description') ? 'erreur-description' : null" ></textarea>
              @if (etat.erreur('description'); as m) { <span class="adm-erreur-champ" id="erreur-description">{{ m }}</span> }
            </label>
            <div class="rangee">
              <label class="adm-etiquette">Titre pour Google (70 max.)
                <input class="adm-saisie" name="metaTitre" maxlength="70" autocomplete="off" [(ngModel)]="f.metaTitre"
                     [attr.aria-invalid]="etat.erreur('metaTitre') ? true : null" [attr.aria-describedby]="etat.erreur('metaTitre') ? 'erreur-metaTitre' : null" />
              @if (etat.erreur('metaTitre'); as m) { <span class="adm-erreur-champ" id="erreur-metaTitre">{{ m }}</span> }
              </label>
              <label class="adm-etiquette">Catégorie Google Merchant
                <input class="adm-saisie" name="categorieGoogle" maxlength="255" autocomplete="off" placeholder="Numéro Google, ex. 605 (climatiseurs)"
                       [(ngModel)]="f.categorieGoogle"
                     [attr.aria-invalid]="etat.erreur('categorieGoogle') ? true : null" [attr.aria-describedby]="etat.erreur('categorieGoogle') ? 'erreur-categorieGoogle' : null" />
              @if (etat.erreur('categorieGoogle'); as m) { <span class="adm-erreur-champ" id="erreur-categorieGoogle">{{ m }}</span> }
              </label>
            </div>
            <label class="adm-etiquette">Description pour Google (170 max.)
              <textarea class="adm-saisie" name="metaDescription" maxlength="170" [(ngModel)]="f.metaDescription"
                     [attr.aria-invalid]="etat.erreur('metaDescription') ? true : null" [attr.aria-describedby]="etat.erreur('metaDescription') ? 'erreur-metaDescription' : null" ></textarea>
              @if (etat.erreur('metaDescription'); as m) { <span class="adm-erreur-champ" id="erreur-metaDescription">{{ m }}</span> }
            </label>
            <label class="adm-etiquette">Texte de référencement (affiché en bas de la page catégorie)
              <textarea class="adm-saisie" name="texteSeo" maxlength="20000" [(ngModel)]="f.texteSeo"
                     [attr.aria-invalid]="etat.erreur('texteSeo') ? true : null" [attr.aria-describedby]="etat.erreur('texteSeo') ? 'erreur-texteSeo' : null" ></textarea>
              @if (etat.erreur('texteSeo'); as m) { <span class="adm-erreur-champ" id="erreur-texteSeo">{{ m }}</span> }
            </label>

            @if (selection(); as s) {
              <fieldset class="adm-formulaire">
                <legend>Images</legend>
                <div class="image">
                  @if (s.imageUrl) { <img [src]="s.imageUrl" alt="" width="96" height="64" loading="lazy" /> }
                  <label class="adm-etiquette">Image de la tuile (carrée, 600 px min.)
                    <input type="file" accept="image/jpeg,image/png,image/webp" (change)="envoyer($event, 'image')" />
                  </label>
                  @if (s.imageUrl) { <button biBouton type="button" variante="fantome" (click)="retirerImage('image')">Retirer</button> }
                </div>
                <div class="image">
                  @if (s.banniereUrl) { <img [src]="s.banniereUrl" alt="" width="96" height="64" loading="lazy" /> }
                  <label class="adm-etiquette">Bannière de la page (1920 × 600 conseillé)
                    <input type="file" accept="image/jpeg,image/png,image/webp" (change)="envoyer($event, 'banniere')" />
                  </label>
                  @if (s.banniereUrl) { <button biBouton type="button" variante="fantome" (click)="retirerImage('banniere')">Retirer</button> }
                </div>
              </fieldset>
            }

            @if (etat.aConfirmer(); as m) {
              <div class="adm-alerte adm-confirmation" role="alert">
                <p>{{ m }}</p>
                <div class="adm-actions">
                  <button biBouton type="button" variante="principal" [chargement]="envoi()" (click)="enregistrer(true)">Confirmer le renommage</button>
                  <button biBouton type="button" variante="fantome" (click)="etat.aConfirmer.set(null)">Annuler</button>
                </div>
              </div>
            }
            @if (etat.general(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
            <div class="adm-actions">
              <button biBouton type="submit" variante="principal" [chargement]="envoi()">Enregistrer</button>
              <button biBouton type="button" variante="fantome" (click)="fermer()">Fermer</button>
              @if (selection(); as s) {
                <button biBouton type="button" variante="danger" [disabled]="s.produits > 0 || s.sousCategories > 0" (click)="supprimer()">Supprimer</button>
              }
            </div>
            @if (selection(); as s) {
              @if (s.produits > 0 || s.sousCategories > 0) {
                <p class="adm-info">Suppression impossible : {{ s.produits }} produit(s) et {{ s.sousCategories }} sous-catégorie(s).
                  Déplacez-les d'abord, ou désactivez la catégorie.</p>
              }
            }
          </form>
        }
      </div>
    </main>
  `,
})
export class CategoriesAdmin implements OnInit {
  private readonly api = inject(ApiAdminService);

  protected readonly noeuds = signal<NoeudCategorie[]>([]);
  protected readonly lignes = computed<LigneArbre[]>(() => construireArbre(this.noeuds()));
  protected readonly selection = signal<DetailCategorie | null>(null);
  protected readonly ouvert = signal(false);
  protected readonly erreur = signal<string | null>(null);
  /** Erreurs du formulaire (sous les champs) et renommage à confirmer. */
  protected readonly etat = new EtatFormulaire();
  /** Élément qui vient d'être créé : le formulaire est vidé, un bouton permet de l'ouvrir. */
  protected readonly creee = signal<{ id: number; nom: string } | null>(null);
  private readonly racine = inject(ElementRef<HTMLElement>);
  protected readonly confirmation = signal<string | null>(null);
  protected readonly envoi = signal(false);

  protected f: Formulaire = vide(null);
  /** Catégories qui ne peuvent pas devenir la parente : elle-même et ses descendantes (boucle). */
  private readonly exclues = signal<Set<number>>(new Set());
  protected readonly parentsPossibles = computed(() => this.lignes().filter((l) => !this.exclues().has(l.noeud.id)));

  ngOnInit(): void {
    void this.charger();
  }

  private async charger(): Promise<void> {
    try {
      this.noeuds.set(await this.api.get<NoeudCategorie[]>(URL));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  // ------------------------------------------------------------------------------------------ ordre

  protected peutDeplacer(l: LigneArbre, sens: -1 | 1): boolean {
    const i = l.freres.indexOf(l.noeud.id);
    return sens === -1 ? i > 0 : i < l.freres.length - 1;
  }

  protected async deplacer(l: LigneArbre, sens: -1 | 1): Promise<void> {
    if (!this.peutDeplacer(l, sens)) return;
    const ids = [...l.freres];
    const i = ids.indexOf(l.noeud.id);
    [ids[i], ids[i + sens]] = [ids[i + sens], ids[i]];
    this.erreur.set(null);
    try {
      this.noeuds.set(await this.api.post<NoeudCategorie[]>(`${URL}/ordre`, { parentId: l.noeud.parentId, ids }));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  // ------------------------------------------------------------------------------------------ fiche

  protected nouvelle(parentId: number | null): void {
    this.creee.set(null);
    this.selection.set(null);
    this.f = vide(parentId);
    this.exclues.set(new Set());
    this.etat.reinitialiser();
    this.ouvert.set(true);
  }

  protected async ouvrir(id: number): Promise<void> {
    this.erreur.set(null);
    this.confirmation.set(null);
    this.creee.set(null);
    try {
      this.afficher(await this.api.get<DetailCategorie>(`${URL}/${id}`));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  private afficher(d: DetailCategorie): void {
    this.selection.set(d);
    this.f = {
      nom: d.nom, slug: d.slug, parentId: d.parentId, actif: d.actif, description: d.description ?? '', metaTitre: d.metaTitre ?? '',
      metaDescription: d.metaDescription ?? '', texteSeo: d.texteSeo ?? '', categorieGoogle: d.categorieGoogle ?? '',
    };
    this.exclues.set(this.descendantes(d.id));
    this.etat.reinitialiser();
    this.ouvert.set(true);
  }

  private descendantes(id: number): Set<number> {
    const resultat = new Set<number>([id]);
    let ajoute = true;
    while (ajoute) {
      ajoute = false;
      for (const n of this.noeuds()) {
        if (n.parentId !== null && resultat.has(n.parentId) && !resultat.has(n.id)) {
          resultat.add(n.id);
          ajoute = true;
        }
      }
    }
    return resultat;
  }

  protected fermer(): void {
    this.ouvert.set(false);
    this.selection.set(null);
  }

  /** Ancienne adresse qui sera conservée en 301 si l'adresse change. */
  protected adresseChangee(): string | null {
    const s = this.selection();
    return s && this.f.slug.trim() && this.f.slug.trim() !== s.slug ? s.slug : null;
  }

  /** Ce qui arrivera à l'adresse si la case « visible » est décochée sur une catégorie en ligne. */
  protected desactivation(): string | null {
    const s = this.selection();
    if (!s || this.f.actif || !s.actif) return null;
    return s.adresseSiDesactivee
      ? `Une fois désactivée, l'adresse /categorie/${s.slug} redirigera (301) vers ${s.adresseSiDesactivee}.`
      : `Une fois désactivée, l'adresse /categorie/${s.slug} répondra « page retirée » (410) : aucune catégorie parente active vers laquelle rediriger.`;
  }

  /** `confirme` : l'utilisateur a accepté le renommage d'une catégorie qui contient des produits (le serveur l'exige). */
  protected async enregistrer(confirme = false): Promise<void> {
    if (this.envoi()) return;
    this.envoi.set(true);
    this.etat.effacer();
    this.confirmation.set(null);
    this.creee.set(null);
    const s = this.selection();
    const corps = {
      nom: this.f.nom.trim(), slug: this.f.slug.trim(), parentId: this.f.parentId, actif: this.f.actif,
      description: this.f.description.trim() || null, metaTitre: this.f.metaTitre.trim() || null,
      metaDescription: this.f.metaDescription.trim() || null, texteSeo: this.f.texteSeo.trim() || null,
      categorieGoogle: this.f.categorieGoogle.trim() || null, version: s?.version ?? null,
    };
    try {
      if (s) {
        const d = await this.api.put<DetailCategorie>(this.etat.url(`${URL}/${s.id}`, confirme), corps);
        this.confirmation.set('Catégorie enregistrée.');
        await this.charger();
        this.afficher(d);
      } else {
        // Formulaire vidé (même parente gardée) : le nom tapé ensuite crée une autre catégorie au lieu de renommer celle-ci
        const d = await this.api.post<DetailCategorie>(this.etat.url(URL), corps);
        await this.charger();
        this.nouvelle(corps.parentId);
        this.creee.set({ id: d.id, nom: d.nom });
        this.confirmation.set(`Catégorie « ${d.nom} » créée.`);
      }
    } catch (e) {
      const code = this.etat.traiter(e, this.racine.nativeElement);
      // Modifiée par quelqu'un d'autre entre-temps : la fiche à jour est rechargée, la saisie n'est pas écrasée en silence
      if (code === 'MODIFICATION_CONCURRENTE' || code === RENOMMAGE_A_CONFIRMER) await this.charger();
    } finally {
      this.envoi.set(false);
    }
  }

  /** Récupération de l'ancienne adresse d'un autre élément, confirmée : nouvel envoi avec l'accord. */
  protected recupererAdresse(): void {
    this.etat.accepterRecuperation();
    void this.enregistrer();
  }

  protected async supprimer(): Promise<void> {
    const s = this.selection();
    if (!s || !confirm(`Supprimer définitivement la catégorie « ${s.nom} » ?`)) return;
    this.etat.reinitialiser();
    try {
      await this.api.supprimer(`${URL}/${s.id}`);
      this.fermer();
      this.confirmation.set('Catégorie supprimée.');
      await this.charger();
    } catch (e) {
      this.etat.traiter(e);
    }
  }

  // ------------------------------------------------------------------------------------------ images

  protected async envoyer(evenement: Event, quoi: 'image' | 'banniere'): Promise<void> {
    const champ = evenement.target as HTMLInputElement;
    const fichier = champ.files?.[0];
    const s = this.selection();
    if (!fichier || !s) return;
    this.etat.reinitialiser();
    try {
      const corps = new FormData();
      corps.append('fichier', await reduirePhoto(fichier, quoi === 'banniere' ? COTE_MIN_BANNIERE : COTE_MIN_PRODUIT));
      this.majImages(await this.api.post<DetailCategorie>(`${URL}/${s.id}/${quoi}`, corps));
    } catch (e) {
      this.etat.traiter(e);
    } finally {
      champ.value = '';
    }
  }

  protected async retirerImage(quoi: 'image' | 'banniere'): Promise<void> {
    const s = this.selection();
    if (!s) return;
    try {
      this.majImages(await this.api.supprimer<DetailCategorie>(`${URL}/${s.id}/${quoi}`));
    } catch (e) {
      this.etat.traiter(e);
    }
  }

  /** Seules les images et la version changent : le reste de la saisie en cours est gardé. */
  private majImages(d: DetailCategorie): void {
    this.selection.update((s) => (s ? { ...s, version: d.version, imageUrl: d.imageUrl, banniereUrl: d.banniereUrl } : s));
  }
}

function vide(parentId: number | null): Formulaire {
  return { nom: '', slug: '', parentId, actif: true, description: '', metaTitre: '', metaDescription: '', texteSeo: '', categorieGoogle: '' };
}
