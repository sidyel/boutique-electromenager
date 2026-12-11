import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { SeoService } from '../../noyau/seo/seo.service';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';
import { NoeudCategorie } from '../catalogue/modeles-catalogue';
import {
  DetailCodePromo, LIBELLES_ETAT_CODE, LIBELLES_TYPE, LigneCodePromo, TypeCodePromo, depuisChampDate, versChampDate,
} from './modeles-marketing';

const URL = '/api/admin/codes-promo';

interface Formulaire {
  code: string;
  type: TypeCodePromo;
  valeur: number;
  montantMinimum: number;
  dateDebut: string;
  dateFin: string;
  utilisationsMax: number | null;
  utilisationsParClient: number | null;
  categorieIds: number[];
  actif: boolean;
  autorisePacks: boolean;
}

/**
 * Codes promo : création, période, limites, catégories ciblées et statistiques d'utilisation. Un code déjà utilisé ne se
 * supprime pas, il se désactive (les commandes passées gardent leur remise).
 */
@Component({
  selector: 'bi-codes-promo-admin',
  imports: [FormsModule, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .mise-en-page { display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--espace-4); }
    .mise-en-page > * { min-width: 0; }
    input, select, textarea { max-width: 100%; }
    @media (min-width: 64rem) { .mise-en-page { grid-template-columns: minmax(0, 1fr) minmax(0, 28rem); align-items: start; } }
    .liste { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: var(--espace-1); }
    .code { display: flex; align-items: center; justify-content: space-between; gap: var(--espace-3); flex-wrap: wrap; width: 100%; min-height: 2.75rem; padding: var(--espace-2) var(--espace-3); font: inherit; text-align: start; color: inherit; background: var(--couleur-surface); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); cursor: pointer; }
    .code[aria-current='true'] { border-color: var(--couleur-accent); background: var(--couleur-accent-leger); }
    .code__nom { font-family: var(--police-mono); font-weight: 600; overflow-wrap: anywhere; }
    .code__meta { color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); }
    .etat { padding: 0 var(--espace-2); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); font-size: var(--taille-sm); }
    .etat--ACTIF { border-color: var(--couleur-succes); color: var(--couleur-succes); }
    .etat--EPUISE, .etat--EXPIRE { color: var(--couleur-texte-secondaire); }
    .grille { display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--espace-3); }
    @media (min-width: 40rem) { .grille { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); } }
    .case { display: flex; align-items: center; gap: var(--espace-2); min-height: 2.75rem; }
    .case input { width: 1.5rem; height: 1.5rem; flex: none; }
    .categories { max-height: 14rem; overflow: auto; border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); padding: var(--espace-2); display: flex; flex-direction: column; }
    .stats { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: var(--espace-2); margin: 0; }
    .stats div { padding: var(--espace-2); background: var(--couleur-fond); border-radius: var(--rayon-sm); text-align: center; overflow-wrap: anywhere; }
    .stats dt { color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); }
    .stats dd { margin: 0; font-family: var(--police-mono); font-weight: 600; }
    .mono { font-family: var(--police-mono); text-transform: uppercase; }
  `,
  template: `
    <main class="conteneur adm-page">
      <h1 class="adm-titre">Codes promo</h1>
      <div class="adm-actions"><button biBouton type="button" variante="principal" (click)="nouveau()">Nouveau code</button></div>
      <div aria-live="polite">
        @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
        @if (confirmation(); as c) { <p class="adm-info" role="status">{{ c }}</p> }
      </div>

      <div class="mise-en-page">
        <ul class="liste" aria-label="Codes promo">
          @for (c of codes(); track c.id) {
            <li>
              <button type="button" class="code" [attr.aria-current]="selection()?.id === c.id" (click)="ouvrir(c.id)">
                <span>
                  <span class="code__nom">{{ c.code }}</span><br />
                  <span class="code__meta">{{ resume(c) }} · {{ c.nombreUtilisations }}{{ c.utilisationsMax ? ' / ' + c.utilisationsMax : '' }} utilisation(s)</span>
                </span>
                <span class="etat" [class]="'etat etat--' + c.etat">{{ libellesEtat[c.etat] }}</span>
              </button>
            </li>
          } @empty {
            <li class="adm-info">Aucun code promo.</li>
          }
        </ul>

        @if (ouvert()) {
          <form class="adm-carte adm-formulaire" (ngSubmit)="enregistrer()" aria-labelledby="titre-code">
            <h2 id="titre-code">{{ selection() ? 'Code ' + selection()!.code : 'Nouveau code promo' }}</h2>

            @if (selection(); as s) {
              <dl class="stats" aria-label="Statistiques d'utilisation">
                <div><dt>Commandes</dt><dd>{{ s.statistiques.commandes }}</dd></div>
                <div><dt>Remises</dt><dd>{{ s.statistiques.remiseTotale | prixFcfa }}</dd></div>
                <div><dt>Chiffre d'affaires</dt><dd>{{ s.statistiques.chiffreAffaires | prixFcfa }}</dd></div>
              </dl>
            }

            <label class="adm-etiquette">Code (lettres, chiffres, - et _ ; 3 à 40)
              <input class="adm-saisie mono" name="code" required maxlength="40" autocomplete="off" autocapitalize="characters" spellcheck="false"
                     [disabled]="codeVerrouille()" [(ngModel)]="f.code" />
              @if (codeVerrouille()) { <small>Un code déjà utilisé ne change plus de nom.</small> }
            </label>
            <div class="grille">
              <label class="adm-etiquette">Type
                <select class="adm-saisie" name="type" [(ngModel)]="f.type">
                  @for (t of types; track t) { <option [value]="t">{{ libellesType[t] }}</option> }
                </select>
              </label>
              @if (f.type !== 'LIVRAISON_OFFERTE') {
                <label class="adm-etiquette">{{ f.type === 'POURCENTAGE' ? 'Réduction (%)' : 'Réduction (FCFA)' }}
                  <input class="adm-saisie" name="valeur" type="number" inputmode="numeric" min="1" [max]="f.type === 'POURCENTAGE' ? 100 : 100000000" required [(ngModel)]="f.valeur" />
                </label>
              }
            </div>
            <label class="adm-etiquette">Sous-total minimum (FCFA, 0 = aucun)
              <input class="adm-saisie" name="minimum" type="number" inputmode="numeric" min="0" step="1000" required [(ngModel)]="f.montantMinimum" />
            </label>
            <div class="grille">
              <label class="adm-etiquette">Début (heure de Dakar)
                <input class="adm-saisie" name="debut" type="datetime-local" [(ngModel)]="f.dateDebut" />
              </label>
              <label class="adm-etiquette">Fin (heure de Dakar)
                <input class="adm-saisie" name="fin" type="datetime-local" [(ngModel)]="f.dateFin" />
              </label>
              <label class="adm-etiquette">Utilisations au total (vide = illimité)
                <input class="adm-saisie" name="max" type="number" inputmode="numeric" min="1" [(ngModel)]="f.utilisationsMax" />
              </label>
              <label class="adm-etiquette">Utilisations par client (vide = illimité)
                <input class="adm-saisie" name="parClient" type="number" inputmode="numeric" min="1" [(ngModel)]="f.utilisationsParClient" />
              </label>
            </div>
            <fieldset class="adm-formulaire">
              <legend>Catégories ciblées ({{ f.categorieIds.length === 0 ? 'tout le catalogue' : f.categorieIds.length + ' choisie(s)' }})</legend>
              <div class="categories">
                @for (c of categories(); track c.id) {
                  <label class="case"><input type="checkbox" [name]="'cat-' + c.id" [checked]="f.categorieIds.includes(c.id)" (change)="basculerCategorie(c.id)" /> {{ c.nom }}</label>
                }
              </div>
            </fieldset>
            <label class="case"><input type="checkbox" name="autorisePacks" [(ngModel)]="f.autorisePacks" /> S'applique aussi aux packs</label>
            <label class="case"><input type="checkbox" name="actif" [(ngModel)]="f.actif" /> Code actif</label>

            @if (erreurFiche(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
            <div class="adm-actions">
              <button biBouton type="submit" variante="principal" [chargement]="envoi()">Enregistrer</button>
              <button biBouton type="button" variante="fantome" (click)="fermer()">Fermer</button>
              @if (selection(); as s) {
                <button biBouton type="button" variante="danger" [disabled]="s.nombreUtilisations > 0 || s.statistiques.commandes > 0" (click)="supprimer()">Supprimer</button>
              }
            </div>
            @if (selection(); as s) {
              @if (s.nombreUtilisations > 0 || s.statistiques.commandes > 0) {
                <p class="adm-info">Suppression impossible : ce code a déjà été utilisé. Décochez « Code actif » pour le désactiver.</p>
              }
            }
          </form>
        }
      </div>
    </main>
  `,
})
export class CodesPromoAdmin implements OnInit {
  private readonly api = inject(ApiAdminService);

  protected readonly types: TypeCodePromo[] = ['POURCENTAGE', 'MONTANT_FIXE', 'LIVRAISON_OFFERTE'];
  protected readonly libellesType = LIBELLES_TYPE;
  protected readonly libellesEtat = LIBELLES_ETAT_CODE;
  protected readonly codes = signal<LigneCodePromo[]>([]);
  protected readonly categories = signal<{ id: number; nom: string }[]>([]);
  protected readonly selection = signal<DetailCodePromo | null>(null);
  protected readonly ouvert = signal(false);
  protected readonly erreur = signal<string | null>(null);
  protected readonly erreurFiche = signal<string | null>(null);
  protected readonly confirmation = signal<string | null>(null);
  protected readonly envoi = signal(false);
  protected f: Formulaire = vide();

  constructor() {
    inject(SeoService).definirPage({ titre: 'Codes promo', indexable: false });
  }

  ngOnInit(): void {
    void this.charger();
    void this.chargerCategories();
  }

  private async charger(): Promise<void> {
    try {
      this.codes.set(await this.api.get<LigneCodePromo[]>(URL));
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

  protected resume(c: LigneCodePromo): string {
    if (c.type === 'POURCENTAGE') return `−${c.valeur} %`;
    if (c.type === 'MONTANT_FIXE') return `−${c.valeur.toLocaleString('fr-FR')} FCFA`;
    return 'Livraison offerte';
  }

  protected codeVerrouille(): boolean {
    return !!this.selection() && this.selection()!.nombreUtilisations > 0;
  }

  protected nouveau(): void {
    this.selection.set(null);
    this.f = vide();
    this.erreurFiche.set(null);
    this.ouvert.set(true);
  }

  protected async ouvrir(id: number): Promise<void> {
    this.erreur.set(null);
    this.confirmation.set(null);
    try {
      this.afficher(await this.api.get<DetailCodePromo>(`${URL}/${id}`));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  private afficher(d: DetailCodePromo): void {
    this.selection.set(d);
    this.f = {
      code: d.code, type: d.type, valeur: d.valeur, montantMinimum: d.montantMinimum, dateDebut: versChampDate(d.dateDebut), dateFin: versChampDate(d.dateFin),
      utilisationsMax: d.utilisationsMax, utilisationsParClient: d.utilisationsParClient, categorieIds: d.categories.map((c) => c.id), actif: d.actif, autorisePacks: d.autorisePacks,
    };
    this.erreurFiche.set(null);
    this.ouvert.set(true);
  }

  protected fermer(): void {
    this.ouvert.set(false);
    this.selection.set(null);
  }

  protected basculerCategorie(id: number): void {
    this.f.categorieIds = this.f.categorieIds.includes(id) ? this.f.categorieIds.filter((c) => c !== id) : [...this.f.categorieIds, id];
  }

  protected async enregistrer(): Promise<void> {
    if (this.envoi()) return;
    this.envoi.set(true);
    this.erreurFiche.set(null);
    this.confirmation.set(null);
    const s = this.selection();
    const corps = {
      code: this.f.code.trim().toUpperCase(), type: this.f.type, valeur: this.f.type === 'LIVRAISON_OFFERTE' ? 0 : this.f.valeur,
      montantMinimum: this.f.montantMinimum || 0, dateDebut: depuisChampDate(this.f.dateDebut), dateFin: depuisChampDate(this.f.dateFin),
      utilisationsMax: this.f.utilisationsMax || null, utilisationsParClient: this.f.utilisationsParClient || null,
      categorieIds: this.f.categorieIds, actif: this.f.actif, autorisePacks: this.f.autorisePacks, version: s?.version ?? null,
    };
    try {
      const d = s ? await this.api.put<DetailCodePromo>(`${URL}/${s.id}`, corps) : await this.api.post<DetailCodePromo>(URL, corps);
      this.confirmation.set(s ? 'Code enregistré.' : 'Code créé.');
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
    if (!s || !confirm(`Supprimer définitivement le code « ${s.code} » ?`)) return;
    try {
      await this.api.supprimer(`${URL}/${s.id}`);
      this.fermer();
      this.confirmation.set('Code supprimé.');
      await this.charger();
    } catch (e) {
      this.erreurFiche.set(lireErreur(e).message);
    }
  }
}

function vide(): Formulaire {
  return { code: '', type: 'POURCENTAGE', valeur: 10, montantMinimum: 0, dateDebut: '', dateFin: '', utilisationsMax: null, utilisationsParClient: null, categorieIds: [], actif: true, autorisePacks: false };
}
