import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { ParametresSiteService } from '../../noyau/donnees/parametres-site.service';
import { SeoService } from '../../noyau/seo/seo.service';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { ApiAdminService } from '../noyau/api-admin.service';
import { ApercuGoogle } from './apercu-google';
import { EditeurHtml } from './editeur-html';
import { DetailPage, LignePage, ModelePage, slugDepuis } from './modeles-contenu';

const URL = '/api/admin/pages';

interface Formulaire {
  slug: string;
  titre: string;
  contenu: string;
  metaTitre: string;
  metaDescription: string;
  publiee: boolean;
  aRelire: boolean;
}

/**
 * Pages de contenu fixe (CGV, mentions légales, livraison…) : éditeur HTML léger, aperçu Google, changement d'adresse
 * (l'ancienne redirige en 301). Les modèles légaux partent en brouillon « à faire relire par un juriste » : les publier
 * demande une confirmation explicite.
 */
@Component({
  selector: 'bi-pages-admin',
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
    .modeles { display: flex; flex-wrap: wrap; gap: var(--espace-2); }
    .case { display: flex; align-items: center; gap: var(--espace-2); min-height: 2.75rem; }
    .case input { width: 1.5rem; height: 1.5rem; flex: none; }
    .avert { border: 2px solid var(--couleur-promo); }
    .avert ul { margin: 0; padding-inline-start: var(--espace-4); }
    .a-relire { color: var(--couleur-promo); font-weight: 600; }
  `,
  template: `
    <main class="conteneur adm-page">
      <h1 class="adm-titre">Pages</h1>
      <div class="adm-actions"><button biBouton type="button" variante="principal" (click)="nouvelle()">Nouvelle page</button></div>
      <div aria-live="polite">
        @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
        @if (confirmation(); as c) { <p class="adm-info" role="status">{{ c }}</p> }
      </div>

      @if (modelesAbsents().length) {
        <section class="adm-carte" aria-labelledby="titre-modeles">
          <h2 id="titre-modeles">Pages légales à créer</h2>
          <p>Modèles de départ, créés en brouillon. <strong>À FAIRE RELIRE PAR UN JURISTE</strong> avant publication.</p>
          <div class="modeles">
            @for (m of modelesAbsents(); track m.slug) {
              <button biBouton type="button" variante="contour" (click)="creerModele(m)">Créer « {{ m.titre }} »</button>
            }
          </div>
        </section>
      }

      <div class="mise-en-page">
        <ul class="liste" aria-label="Pages">
          @for (p of pages(); track p.id) {
            <li>
              <button type="button" class="ligne" [attr.aria-current]="selection()?.id === p.id" (click)="ouvrir(p.id)">
                <span class="ligne__nom">{{ p.titre }}</span>
                <span class="ligne__meta">/{{ p.slug }} · {{ p.publiee ? 'Publiée' : 'Brouillon' }}@if (p.aRelire) { · <span class="a-relire">À relire</span> }</span>
              </button>
            </li>
          } @empty {
            <li class="ligne__meta">Aucune page.</li>
          }
        </ul>

        @if (ouvert()) {
          <form class="adm-carte adm-formulaire" (ngSubmit)="enregistrer(false)" #form="ngForm" aria-label="Page">
            <h2>{{ selection() ? 'Modifier la page' : 'Nouvelle page' }}</h2>
            <label class="adm-etiquette">Titre
              <input class="adm-saisie" name="titre" required maxlength="150" [(ngModel)]="f.titre" (ngModelChange)="proposerAdresse()" />
            </label>
            <label class="adm-etiquette">Adresse (en minuscules, chiffres et tirets)
              <input class="adm-saisie" name="slug" maxlength="100" autocapitalize="none" autocomplete="off" [(ngModel)]="f.slug" (ngModelChange)="adresseSaisie = true" />
            </label>
            @if (selection() && f.slug !== selection()!.slug) {
              <p class="adm-info" role="status">L'ancienne adresse « /{{ selection()!.slug }} » redirigera vers la nouvelle (301).</p>
            }
            <div class="adm-etiquette">
              <span id="lib-contenu-page">Contenu</span>
              <bi-editeur-html idChamp="contenu-page" [(valeur)]="f.contenu" />
            </div>
            <label class="adm-etiquette">Titre pour Google (facultatif)
              <input class="adm-saisie" name="metaTitre" maxlength="70" [(ngModel)]="f.metaTitre" />
            </label>
            <label class="adm-etiquette">Description pour Google (facultatif)
              <textarea class="adm-saisie" name="metaDescription" rows="3" maxlength="170" [(ngModel)]="f.metaDescription"></textarea>
            </label>
            <bi-apercu-google [titre]="f.titre" [metaTitre]="f.metaTitre" [description]="f.metaDescription" [adresse]="adresseGoogle()" />
            <label class="case"><input type="checkbox" name="publiee" [(ngModel)]="f.publiee" /> Page publiée (visible par les visiteurs)</label>
            <label class="case"><input type="checkbox" name="aRelire" [(ngModel)]="f.aRelire" /> Modèle à faire relire par un juriste</label>

            @if (avertissements().length) {
              <div class="adm-carte avert" role="alert">
                <strong>À vérifier avant de publier</strong>
                <ul>@for (a of avertissements(); track a) { <li>{{ a }}</li> }</ul>
                <div class="adm-actions">
                  <button biBouton type="button" variante="principal" [chargement]="envoi()" (click)="enregistrer(true)">Publier quand même</button>
                  <button biBouton type="button" variante="fantome" (click)="avertissements.set([])">Continuer à modifier</button>
                </div>
              </div>
            }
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
export class PagesAdmin implements OnInit {
  private readonly api = inject(ApiAdminService);
  private readonly site = inject(ParametresSiteService);

  protected readonly pages = signal<LignePage[]>([]);
  protected readonly modeles = signal<ModelePage[]>([]);
  protected readonly selection = signal<DetailPage | null>(null);
  protected readonly ouvert = signal(false);
  protected readonly erreur = signal<string | null>(null);
  protected readonly erreurFiche = signal<string | null>(null);
  protected readonly confirmation = signal<string | null>(null);
  protected readonly avertissements = signal<string[]>([]);
  protected readonly envoi = signal(false);
  protected f: Formulaire = vide();
  /** Faux tant que l'adresse n'a pas été saisie à la main : elle suit alors le titre (nouvelle page seulement). */
  protected adresseSaisie = false;

  constructor() {
    inject(SeoService).definirPage({ titre: 'Pages', indexable: false });
  }

  ngOnInit(): void {
    void this.charger();
  }

  protected modelesAbsents(): ModelePage[] {
    return this.modeles().filter((m) => !m.existe);
  }

  protected adresseGoogle(): string {
    const hote = this.site.nomSite().toLowerCase().replace(/\s+/g, '');
    return `${hote ? hote + ' › ' : ''}${this.f.slug || '…'}`;
  }

  private async charger(): Promise<void> {
    try {
      const [pages, modeles] = await Promise.all([this.api.get<LignePage[]>(URL), this.api.get<ModelePage[]>(`${URL}/modeles`)]);
      this.pages.set(pages);
      this.modeles.set(modeles);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  protected nouvelle(): void {
    this.selection.set(null);
    this.f = vide();
    this.adresseSaisie = false;
    this.avertissements.set([]);
    this.erreurFiche.set(null);
    this.ouvert.set(true);
  }

  protected proposerAdresse(): void {
    if (!this.selection() && !this.adresseSaisie) this.f.slug = slugDepuis(this.f.titre);
  }

  protected async creerModele(m: ModelePage): Promise<void> {
    this.erreur.set(null);
    this.confirmation.set(null);
    try {
      const d = await this.api.post<DetailPage>(`${URL}/modeles/${m.slug}`);
      this.confirmation.set(`« ${m.titre} » créée en brouillon : relisez-la, complétez les passages [À COMPLÉTER], puis faites-la relire par un juriste.`);
      await this.charger();
      this.afficher(d);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  protected async ouvrir(id: number): Promise<void> {
    this.erreur.set(null);
    this.confirmation.set(null);
    try {
      this.afficher(await this.api.get<DetailPage>(`${URL}/${id}`));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  private afficher(d: DetailPage): void {
    this.selection.set(d);
    this.f = { slug: d.slug, titre: d.titre, contenu: d.contenu, metaTitre: d.metaTitre ?? '', metaDescription: d.metaDescription ?? '', publiee: d.publiee, aRelire: d.aRelire };
    this.adresseSaisie = true;
    this.avertissements.set([]);
    this.erreurFiche.set(null);
    this.ouvert.set(true);
  }

  protected fermer(): void {
    this.ouvert.set(false);
    this.selection.set(null);
  }

  protected async enregistrer(confirmer: boolean): Promise<void> {
    if (this.envoi()) return;
    this.envoi.set(true);
    this.erreurFiche.set(null);
    this.confirmation.set(null);
    const s = this.selection();
    const corps = {
      slug: this.f.slug.trim(), titre: this.f.titre.trim(), contenu: this.f.contenu, metaTitre: this.f.metaTitre.trim() || null,
      metaDescription: this.f.metaDescription.trim() || null, publiee: this.f.publiee, aRelire: this.f.aRelire, version: s?.version ?? null,
    };
    const suffixe = confirmer ? '?confirmer=true' : '';
    try {
      const d = s ? await this.api.put<DetailPage>(`${URL}/${s.id}${suffixe}`, corps) : await this.api.post<DetailPage>(`${URL}${suffixe}`, corps);
      this.confirmation.set(s ? 'Page enregistrée.' : 'Page créée.');
      await this.charger();
      this.afficher(d);
    } catch (e) {
      const lue = lireErreur(e);
      const avert = (e as { error?: { avertissements?: string[] } }).error?.avertissements;
      if (lue.code === 'AVERTISSEMENT' && avert?.length) {
        this.avertissements.set(avert);
      } else {
        this.erreurFiche.set(lue.message);
        if (lue.code === 'MODIFICATION_CONCURRENTE') await this.charger();
      }
    } finally {
      this.envoi.set(false);
    }
  }

  protected async supprimer(): Promise<void> {
    const s = this.selection();
    if (!s || !confirm(`Supprimer définitivement la page « ${s.titre} » ? Son adresse ne redirigera plus nulle part.`)) return;
    try {
      await this.api.supprimer(`${URL}/${s.id}`);
      this.fermer();
      this.confirmation.set('Page supprimée.');
      await this.charger();
    } catch (e) {
      this.erreurFiche.set(lireErreur(e).message);
    }
  }
}

function vide(): Formulaire {
  return { slug: '', titre: '', contenu: '', metaTitre: '', metaDescription: '', publiee: false, aRelire: false };
}
