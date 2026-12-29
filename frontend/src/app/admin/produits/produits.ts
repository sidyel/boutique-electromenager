import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { SessionService } from '../../noyau/auth/session.service';
import { SeoService } from '../../noyau/seo/seo.service';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';
import {
  ActionGroupee, LIBELLES_STATUTS, LOT_MAX, LigneProduit, PageProduits, RapportGroupe, statutProduit,
} from './modeles-produit';

const TAILLE_PAGE = 25;

/**
 * Liste des produits du back-office. Sur téléphone (360 px) : une fiche par produit avec le prix, le stock et le bouton
 * « Masquer / Publier » sous le pouce ; sur grand écran : tableau dense. La correction rapide (prix, texte alternatif,
 * masquer) ne demande jamais d'ouvrir le grand formulaire.
 */
@Component({
  selector: 'bi-produits-admin',
  imports: [FormsModule, RouterLink, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .barre { display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--espace-2); margin-block: var(--espace-3); }
    .barre__outils { display: flex; flex-wrap: wrap; gap: var(--espace-2); }
    .fiches { display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--espace-3); }
    .fiche { display: grid; grid-template-columns: 4rem minmax(0, 1fr); gap: var(--espace-3); align-items: start; }
    .fiche__vignette { width: 4rem; height: 4rem; object-fit: cover; border-radius: var(--rayon-sm); background: var(--gris-100); }
    .fiche__nom { font-weight: 600; overflow-wrap: anywhere; color: inherit; }
    .fiche__meta { color: var(--couleur-texte-secondaire); font-size: var(--taille-petite, 0.875rem); overflow-wrap: anywhere; }
    .fiche__actions { grid-column: 1 / -1; display: flex; flex-wrap: wrap; gap: var(--espace-2); align-items: center; }
    .statut { display: inline-block; padding: 0 var(--espace-2); border-radius: var(--rayon-sm); font-size: var(--taille-petite, 0.875rem); font-weight: 600; }
    .statut--PUBLIE { background: var(--couleur-succes-fond); color: var(--couleur-succes); }
    .statut--MASQUE, .statut--BROUILLON { background: var(--gris-100); color: var(--couleur-texte-secondaire); }
    .statut--RETIRE { background: var(--couleur-accent-leger); color: var(--couleur-accent-survol); }
    .prix-rapide { display: flex; gap: var(--espace-2); align-items: center; flex-wrap: wrap; }
    .prix-rapide input { width: 9rem; }
    .pagination { display: flex; gap: var(--espace-3); align-items: center; justify-content: center; margin-block: var(--espace-4); }
    .tableau { display: none; }
    .choix { display: inline-flex; align-items: center; justify-content: center; min-width: 2.75rem; min-height: 2.75rem; }
    .choix input { width: 1.25rem; height: 1.25rem; }
    .choix--fiche { grid-column: 1 / -1; justify-content: flex-start; }
    .lot { position: sticky; bottom: 0; z-index: 5; display: flex; flex-wrap: wrap; gap: var(--espace-2); align-items: center; padding: var(--espace-3); margin-block: var(--espace-3); background: var(--couleur-surface); border-top: 1px solid var(--couleur-bordure); }
    .lot__compte { font-weight: 600; margin-inline-end: auto; }
    .modale { position: fixed; inset: 0; z-index: var(--z-modale, 100); display: grid; place-items: center; padding: var(--espace-4); background: rgb(0 0 0 / 0.5); }
    .modale__boite { width: min(40rem, 100%); max-height: 90dvh; overflow: auto; display: flex; flex-direction: column; gap: var(--espace-3); }
    .rapport { margin: 0; padding-inline-start: var(--espace-5); overflow-wrap: anywhere; }
    .rapport li + li { margin-top: var(--espace-1); }
    .motifs { color: var(--couleur-texte-secondaire); font-size: var(--taille-petite, 0.875rem); }
    @media (min-width: 64rem) {
      .barre { grid-template-columns: minmax(0, 1fr) auto; align-items: end; }
      .fiches { display: none; }
      .tableau { display: block; }
      .tableau img { width: 2.5rem; height: 2.5rem; object-fit: cover; border-radius: var(--rayon-sm); }
    }
  `,
  template: `
    <section class="conteneur adm-page">
      <h1 class="adm-titre">Produits</h1>
      @if (message()) { <p class="adm-info" role="status">{{ message() }}</p> }
      @if (erreur()) { <p class="adm-erreur" role="alert">{{ erreur() }}</p> }

      <form class="barre" (ngSubmit)="rechercher()" role="search">
        <label class="adm-etiquette">Rechercher (nom, slug ou SKU)
          <input class="adm-saisie" type="search" inputmode="search" name="q" autocomplete="off" [(ngModel)]="recherche" />
        </label>
        <div class="barre__outils">
          <label class="adm-etiquette">Statut
            <select class="adm-saisie" name="statut" [(ngModel)]="statut" (ngModelChange)="rechercher()">
              <option value="">Tous</option>
              <option value="PUBLIE">Publiés</option>
              <option value="BROUILLON">Masqués et brouillons</option>
              <option value="PUBLIABLE">Brouillons publiables</option>
              <option value="RETIRE">Retirés</option>
            </select>
          </label>
          <button biBouton type="submit" variante="secondaire">Chercher</button>
          <a biBouton routerLink="/admin/produits/nouveau">Nouveau produit</a>
          <a biBouton variante="contour" routerLink="/admin/produits/import">Import / export CSV</a>
        </div>
      </form>

      <p class="adm-info" aria-live="polite">{{ page()?.total ?? 0 }} produit(s)</p>

      @if (administration() && lignes().length) {
        <div class="adm-actions">
          <button biBouton type="button" variante="fantome" (click)="cocherLaPage()">Sélectionner cette page</button>
          @if ((page()?.total ?? 0) > lignes().length) {
            <button biBouton type="button" variante="fantome" [chargement]="selectionEnCours()" (click)="cocherTousLesResultats()">
              Sélectionner les {{ min(page()?.total ?? 0, lotMax) }} premiers résultats
            </button>
          }
        </div>
      }

      <div class="fiches">
        @for (p of lignes(); track p.id) {
          <article class="adm-carte fiche">
            @if (administration()) {
              <label class="choix choix--fiche">
                <input type="checkbox" [checked]="estCoche(p.id)" (change)="basculerChoix(p.id)" [attr.aria-label]="'Sélectionner ' + p.nom" />
              </label>
            }
            @if (p.vignette) {
              <img class="fiche__vignette" [src]="p.vignette" alt="" width="64" height="64" loading="lazy" />
            } @else {
              <span class="fiche__vignette" aria-hidden="true"></span>
            }
            <div>
              <a class="fiche__nom" [routerLink]="['/admin/produits', p.id]">{{ p.nom }}</a>
              <div class="fiche__meta">{{ p.marque }} · {{ p.categorie }}</div>
              <div class="fiche__meta">
                <span class="statut statut--{{ statut_(p) }}">{{ libelleStatut(p) }}</span>
                · {{ p.nombreVariantes }} variante(s) · stock {{ p.stockTotal ?? 0 }}
                @if (p.prixMinimum !== null) { · dès {{ p.prixMinimum | prixFcfa }} }
              </div>
            </div>
            <div class="fiche__actions">
              <a biBouton variante="secondaire" [routerLink]="['/admin/produits', p.id]">Modifier</a>
              <a biBouton variante="contour" [routerLink]="['/admin/produits', p.id, 'medias']">Photos</a>
              @if (!p.retire) {
                <button biBouton type="button" variante="contour" [chargement]="enCours() === p.id" (click)="basculer(p)">
                  {{ p.actif ? 'Masquer' : 'Publier' }}
                </button>
              }
            </div>
          </article>
        } @empty {
          @if (!chargement()) { <p class="adm-carte">Aucun produit ne correspond.</p> }
        }
      </div>

      <div class="tableau adm-tableau-conteneur">
        <table class="adm-tableau">
          <thead>
            <tr>@if (administration()) { <th><span class="visuellement-masque">Sélection</span></th> }<th></th><th>Produit</th><th>Marque</th><th>Catégorie</th><th>Statut</th><th>Variantes</th><th>Stock</th><th>Prix dès</th><th></th></tr>
          </thead>
          <tbody>
            @for (p of lignes(); track p.id) {
              <tr>
                @if (administration()) {
                  <td><label class="choix"><input type="checkbox" [checked]="estCoche(p.id)" (change)="basculerChoix(p.id)" [attr.aria-label]="'Sélectionner ' + p.nom" /></label></td>
                }
                <td>@if (p.vignette) { <img [src]="p.vignette" alt="" width="40" height="40" loading="lazy" /> }</td>
                <td><a [routerLink]="['/admin/produits', p.id]">{{ p.nom }}</a><div class="fiche__meta adm-mono">{{ p.slug }}</div></td>
                <td>{{ p.marque }}</td>
                <td>{{ p.categorie }}</td>
                <td><span class="statut statut--{{ statut_(p) }}">{{ libelleStatut(p) }}</span></td>
                <td>{{ p.nombreVariantes }}</td>
                <td>{{ p.stockTotal ?? 0 }}</td>
                <td>@if (p.prixMinimum !== null) { {{ p.prixMinimum | prixFcfa }} }</td>
                <td>
                  <a [routerLink]="['/admin/produits', p.id, 'medias']">Photos</a>
                  @if (!p.retire) {
                    · <button type="button" class="adm-lien" (click)="basculer(p)">{{ p.actif ? 'Masquer' : 'Publier' }}</button>
                  }
                </td>
              </tr>
            }
          </tbody>
        </table>
      </div>

      @if (selection().size) {
        <div class="lot" role="region" aria-label="Sélection">
          <span class="lot__compte">{{ selection().size }} produit(s) sélectionné(s)@if (selection().size >= lotMax) { (maximum) }</span>
          <button biBouton type="button" [chargement]="envoiLot()" (click)="previsualiser('PUBLIER')">Publier la sélection</button>
          <button biBouton type="button" variante="contour" [chargement]="envoiLot()" (click)="previsualiser('MASQUER')">Masquer la sélection</button>
          <button biBouton type="button" variante="fantome" (click)="viderSelection()">Vider</button>
        </div>
      }

      @if (rapport(); as r) {
        <div class="modale" role="dialog" aria-modal="true" aria-labelledby="titre-lot">
          <div class="adm-carte modale__boite">
            <h2 id="titre-lot">{{ titreRapport(r) }}</h2>
            @if (r.traites.length) {
              <p>{{ r.applique ? (r.action === 'PUBLIER' ? 'Publiés' : 'Masqués') : (r.action === 'PUBLIER' ? 'Seront publiés' : 'Seront masqués') }} : {{ r.traites.length }}</p>
            } @else if (!r.applique) {
              <p>Aucun produit de la sélection ne peut être {{ r.action === 'PUBLIER' ? 'publié' : 'masqué' }}.</p>
            }
            @if (r.dejaFaits.length) {
              <p>{{ r.action === 'PUBLIER' ? 'Déjà publiés' : 'Déjà hors ligne' }}, laissés tels quels : {{ r.dejaFaits.length }}</p>
            }
            @if (r.refus.length) {
              <h3>Refusés ({{ r.refus.length }})</h3>
              <ul class="rapport">
                @for (x of r.refus; track x.id) {
                  <li><a [routerLink]="['/admin/produits', x.id]">{{ x.nom }}</a>
                    <div class="motifs">{{ x.motifs.join(' ; ') }}</div></li>
                }
              </ul>
            }
            @if (r.introuvables.length) {
              <p class="motifs">{{ r.introuvables.length }} produit(s) introuvable(s) : supprimés entre-temps.</p>
            }
            <div class="adm-actions">
              @if (!r.applique && r.traites.length) {
                <button biBouton type="button" [chargement]="envoiLot()" (click)="appliquer(r.action)">
                  {{ r.action === 'PUBLIER' ? 'Publier' : 'Masquer' }} {{ r.traites.length }} produit(s)
                </button>
              }
              <button biBouton type="button" variante="fantome" (click)="rapport.set(null)">{{ r.applique ? 'Fermer' : 'Annuler' }}</button>
            </div>
          </div>
        </div>
      }

      @if (pages() > 1) {
        <nav class="pagination" aria-label="Pages">
          <button biBouton type="button" variante="contour" [disabled]="numeroPage() === 0" (click)="aller(numeroPage() - 1)">Précédente</button>
          <span>Page {{ numeroPage() + 1 }} / {{ pages() }}</span>
          <button biBouton type="button" variante="contour" [disabled]="numeroPage() + 1 >= pages()" (click)="aller(numeroPage() + 1)">Suivante</button>
        </nav>
      }
    </section>
  `,
})
export class ProduitsAdmin implements OnInit {
  private readonly api = inject(ApiAdminService);
  private readonly routeur = inject(Router);

  protected readonly page = signal<PageProduits | null>(null);
  protected readonly lignes = computed(() => this.page()?.elements ?? []);
  protected readonly numeroPage = signal(0);
  protected readonly pages = computed(() => Math.ceil((this.page()?.total ?? 0) / TAILLE_PAGE));
  protected readonly chargement = signal(true);
  protected readonly erreur = signal<string | null>(null);
  protected readonly message = signal<string | null>(null);
  protected readonly enCours = signal<number | null>(null);
  /** Publication groupée : réservée à l'administration (le serveur refuse les autres rôles). */
  protected readonly administration = computed(() => ['ADMIN', 'SUPER_ADMIN'].includes(this.session.utilisateur()?.role ?? ''));
  /** Produits cochés, gardés d'une page à l'autre (200 au plus). */
  protected readonly selection = signal<ReadonlySet<number>>(new Set());
  protected readonly rapport = signal<RapportGroupe | null>(null);
  protected readonly envoiLot = signal(false);
  protected readonly selectionEnCours = signal(false);
  protected readonly lotMax = LOT_MAX;
  protected readonly min = Math.min;
  private readonly session = inject(SessionService);

  protected recherche = '';
  protected statut = '';

  constructor() {
    inject(SeoService).definirPage({ titre: 'Produits', indexable: false });
  }

  ngOnInit(): void {
    void this.charger();
  }

  protected statut_(p: LigneProduit): string {
    return statutProduit(p);
  }

  protected libelleStatut(p: LigneProduit): string {
    return LIBELLES_STATUTS[statutProduit(p)];
  }

  protected rechercher(): void {
    this.numeroPage.set(0);
    void this.charger();
  }

  protected aller(page: number): void {
    this.numeroPage.set(page);
    void this.charger();
  }

  private async charger(): Promise<void> {
    this.chargement.set(true);
    try {
      const params: Record<string, string> = { page: String(this.numeroPage()), taille: String(TAILLE_PAGE) };
      if (this.recherche.trim()) params['q'] = this.recherche.trim();
      if (this.statut) params['statut'] = this.statut;
      this.page.set(await this.api.get<PageProduits>('/api/admin/produits', params));
      this.erreur.set(null);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.chargement.set(false);
    }
  }

  /** Masque un produit publié, ou publie un produit masqué (le serveur refuse si la fiche est incomplète). */
  protected async basculer(p: LigneProduit): Promise<void> {
    if (this.enCours() !== null) return;
    this.enCours.set(p.id);
    this.erreur.set(null);
    this.message.set(null);
    try {
      await this.api.post(`/api/admin/produits/${p.id}/${p.actif ? 'masquer' : 'publier'}`);
      this.message.set(`« ${p.nom} » est maintenant ${p.actif ? 'masqué' : 'publié'}.`);
      await this.charger();
    } catch (e) {
      const err = lireErreur(e);
      this.erreur.set(err.message);
      if (err.code === 'PUBLICATION_INCOMPLETE') void this.routeur.navigate(['/admin/produits', p.id]);
    } finally {
      this.enCours.set(null);
    }
  }

  // ------------------------------------------------------------------------------------------ publication groupée

  protected estCoche(id: number): boolean {
    return this.selection().has(id);
  }

  protected basculerChoix(id: number): void {
    const copie = new Set(this.selection());
    if (copie.has(id)) copie.delete(id);
    else if (copie.size < LOT_MAX) copie.add(id);
    else this.erreur.set(`${LOT_MAX} produits au plus par lot : publiez d'abord cette sélection.`);
    this.selection.set(copie);
  }

  protected cocherLaPage(): void {
    this.ajouterALaSelection(this.lignes().map((p) => p.id));
  }

  /** Coche les premiers résultats de la recherche en cours, toutes pages confondues (200 au plus). */
  protected async cocherTousLesResultats(): Promise<void> {
    if (this.selectionEnCours()) return;
    this.selectionEnCours.set(true);
    try {
      const ids: number[] = [];
      for (let numero = 0; ids.length < LOT_MAX; numero++) {
        const params: Record<string, string> = { page: String(numero), taille: '100' };
        if (this.recherche.trim()) params['q'] = this.recherche.trim();
        if (this.statut) params['statut'] = this.statut;
        const page = await this.api.get<PageProduits>('/api/admin/produits', params);
        ids.push(...page.elements.map((p) => p.id));
        if (page.elements.length < 100) break;
      }
      this.ajouterALaSelection(ids);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.selectionEnCours.set(false);
    }
  }

  private ajouterALaSelection(ids: number[]): void {
    const copie = new Set(this.selection());
    for (const id of ids) {
      if (copie.size >= LOT_MAX) break;
      copie.add(id);
    }
    this.selection.set(copie);
  }

  protected viderSelection(): void {
    this.selection.set(new Set());
  }

  protected titreRapport(r: RapportGroupe): string {
    if (!r.applique) return r.action === 'PUBLIER' ? 'Publier la sélection ?' : 'Masquer la sélection ?';
    return r.action === 'PUBLIER' ? 'Publication terminée' : 'Masquage terminé';
  }

  /** Aperçu : rien ne change avant la confirmation. */
  protected async previsualiser(action: ActionGroupee): Promise<void> {
    await this.envoyerLot('/api/admin/produits/publication-groupee/apercu', action);
  }

  protected async appliquer(action: ActionGroupee): Promise<void> {
    const r = await this.envoyerLot('/api/admin/produits/publication-groupee', action);
    if (!r) return;
    // Les refusés restent cochés : on les corrige puis on recommence
    this.selection.set(new Set(r.refus.map((x) => x.id)));
    this.message.set(`${r.traites.length} produit(s) ${action === 'PUBLIER' ? 'publié(s)' : 'masqué(s)'}`
      + (r.refus.length ? `, ${r.refus.length} refusé(s).` : '.'));
    await this.charger();
  }

  private async envoyerLot(url: string, action: ActionGroupee): Promise<RapportGroupe | null> {
    if (this.envoiLot() || !this.selection().size) return null;
    this.envoiLot.set(true);
    this.erreur.set(null);
    this.message.set(null);
    try {
      const r = await this.api.post<RapportGroupe>(url, { action, ids: [...this.selection()] });
      this.rapport.set(r);
      return r;
    } catch (e) {
      this.rapport.set(null);
      this.erreur.set(lireErreur(e).message);
      return null;
    } finally {
      this.envoiLot.set(false);
    }
  }
}
