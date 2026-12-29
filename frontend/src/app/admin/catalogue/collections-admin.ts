import { ChangeDetectionStrategy, Component, ElementRef, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';
import { EtatFormulaire, RENOMMAGE_A_CONFIRMER, avecConfirmation } from './etat-formulaire';
import {
  DetailCollection, LIBELLES_ETATS, LigneCollection, ProduitCollection, ProduitRecherche, depuisChampDate, versChampDate,
} from './modeles-catalogue';

interface Formulaire {
  titre: string;
  slug: string;
  description: string;
  actif: boolean;
  indexable: boolean;
  dateDebut: string;
  dateFin: string;
  metaTitre: string;
  metaDescription: string;
}

const URL = '/api/admin/collections';

/**
 * Collections (pages de campagne) : produits dans l'ordre d'affichage (boutons monter / descendre / retirer, ajout par
 * recherche), période de visibilité, indexation par Google ou non (une page réservée aux publicités reste hors de Google).
 */
@Component({
  selector: 'bi-collections-admin',
  imports: [FormsModule, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .mise-en-page { display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--espace-4); }
    .mise-en-page > * { min-width: 0; }
    input, select, textarea { max-width: 100%; }
    @media (min-width: 64rem) { .mise-en-page { grid-template-columns: minmax(0, 1fr) minmax(0, 32rem); align-items: start; } }
    .liste { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: var(--espace-1); }
    .coll { width: 100%; min-height: 2.75rem; display: flex; flex-direction: column; padding: var(--espace-2) var(--espace-3); font: inherit; text-align: start; color: inherit; background: var(--couleur-surface); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); cursor: pointer; }
    .coll[aria-current='true'] { border-color: var(--couleur-accent); background: var(--couleur-accent-leger); }
    .coll__nom { font-weight: 600; overflow-wrap: anywhere; }
    .coll__meta { color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); }
    .etat { display: inline-block; padding: 0 var(--espace-2); font-size: var(--taille-xs, 0.75rem); font-weight: 600; border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); }
    .etat--ACTIVE { color: var(--couleur-succes); border-color: var(--couleur-succes); }
    .etat--PROGRAMMEE { color: var(--couleur-info); border-color: var(--couleur-info); }
    .rangee { display: grid; gap: var(--espace-3); }
    @media (min-width: 30rem) { .rangee { grid-template-columns: 1fr 1fr; } }
    .case { display: flex; align-items: center; gap: var(--espace-2); min-height: 2.75rem; }
    .case input { width: 1.5rem; height: 1.5rem; }
    .mono { font-family: var(--police-mono); overflow-wrap: anywhere; }
    textarea.adm-saisie { min-height: 5rem; resize: vertical; }
    .produits { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: var(--espace-1); }
    .produit { display: flex; align-items: center; gap: var(--espace-1); }
    .produit__texte { flex: 1; min-width: 0; display: flex; flex-direction: column; }
    .produit__nom { font-weight: 600; overflow-wrap: anywhere; }
    .produit__meta { color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); }
    .produit--masque .produit__nom { text-decoration: line-through; }
    .petit { width: 2.75rem; height: 2.75rem; flex: none; font: inherit; color: inherit; background: var(--couleur-fond); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); cursor: pointer; }
    .petit:disabled { opacity: 0.35; cursor: default; }
    .recherche { display: flex; gap: var(--espace-2); }
    .recherche input { flex: 1; min-width: 0; }
  `,
  template: `
    <main class="conteneur adm-page">
      <h1 class="adm-titre">Collections</h1>
      <div class="adm-actions"><button biBouton type="button" variante="principal" (click)="nouvelle()">Nouvelle collection</button></div>
      <div aria-live="polite">
        @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
        @if (confirmation(); as c) {
          <p class="adm-info" role="status">{{ c }}
            @if (creee(); as m) { <button biBouton type="button" variante="fantome" (click)="ouvrir(m.id)">Ouvrir « {{ m.nom }} »</button> }
          </p>
        }
      </div>

      <div class="mise-en-page">
        <ul class="liste" aria-label="Collections">
          @for (c of collections(); track c.id) {
            <li>
              <button type="button" class="coll" [attr.aria-current]="selection()?.id === c.id" (click)="ouvrir(c.id)">
                <span class="coll__nom">{{ c.titre }}</span>
                <span class="coll__meta"><span class="etat" [class]="'etat etat--' + c.etat">{{ libelleEtat(c.etat) }}</span>
                  {{ c.produits }} produit(s)@if (!c.indexable) { · hors Google }</span>
              </button>
            </li>
          } @empty {
            <li class="adm-info">Aucune collection.</li>
          }
        </ul>

        @if (ouvert()) {
          <form class="adm-carte adm-formulaire" (ngSubmit)="enregistrer()" aria-labelledby="titre-collection">
            <h2 id="titre-collection">{{ selection() ? 'Modifier « ' + selection()!.titre + ' »' : 'Nouvelle collection' }}</h2>
            <label class="adm-etiquette">Titre
              <input class="adm-saisie" name="titre" required maxlength="150" autocomplete="off" [(ngModel)]="f.titre"
                     [attr.aria-invalid]="etat.erreur('titre') ? true : null" [attr.aria-describedby]="etat.erreur('titre') ? 'erreur-titre' : null" />
              @if (etat.erreur('titre'); as m) { <span class="adm-erreur-champ" id="erreur-titre">{{ m }}</span> }
            </label>
            <label class="adm-etiquette">Adresse (/promo/…)
              <input class="adm-saisie mono" name="slug" maxlength="120" autocomplete="off" autocapitalize="none" spellcheck="false"
                     [placeholder]="selection() ? 'inchangée si vide' : 'tirée du titre si vide'" [(ngModel)]="f.slug"
                     [attr.aria-invalid]="etat.erreur('slug') ? true : null" [attr.aria-describedby]="etat.erreur('slug') ? 'erreur-slug' : null" />
              @if (etat.erreur('slug'); as m) { <span class="adm-erreur-champ" id="erreur-slug">{{ m }}</span> }
            </label>
            <label class="adm-etiquette">Description
              <textarea class="adm-saisie" name="description" maxlength="5000" [(ngModel)]="f.description"
                     [attr.aria-invalid]="etat.erreur('description') ? true : null" [attr.aria-describedby]="etat.erreur('description') ? 'erreur-description' : null" ></textarea>
              @if (etat.erreur('description'); as m) { <span class="adm-erreur-champ" id="erreur-description">{{ m }}</span> }
            </label>

            <div class="rangee">
              <label class="adm-etiquette">Début (facultatif)
                <input class="adm-saisie" type="datetime-local" name="dateDebut" [(ngModel)]="f.dateDebut"
                     [attr.aria-invalid]="etat.erreur('dateDebut') ? true : null" [attr.aria-describedby]="etat.erreur('dateDebut') ? 'erreur-dateDebut' : null" />
              @if (etat.erreur('dateDebut'); as m) { <span class="adm-erreur-champ" id="erreur-dateDebut">{{ m }}</span> }
              </label>
              <label class="adm-etiquette">Fin (facultatif)
                <input class="adm-saisie" type="datetime-local" name="dateFin" [(ngModel)]="f.dateFin"
                     [attr.aria-invalid]="etat.erreur('dateFin') ? true : null" [attr.aria-describedby]="etat.erreur('dateFin') ? 'erreur-dateFin' : null" />
              @if (etat.erreur('dateFin'); as m) { <span class="adm-erreur-champ" id="erreur-dateFin">{{ m }}</span> }
              </label>
            </div>
            <label class="case"><input type="checkbox" name="actif" [(ngModel)]="f.actif" /> Collection activée</label>
            <label class="case"><input type="checkbox" name="indexable" [(ngModel)]="f.indexable" /> Visible pour Google (sinon la page est en « noindex »)</label>

            <label class="adm-etiquette">Titre pour Google (70 max.)
              <input class="adm-saisie" name="metaTitre" maxlength="70" autocomplete="off" [(ngModel)]="f.metaTitre"
                     [attr.aria-invalid]="etat.erreur('metaTitre') ? true : null" [attr.aria-describedby]="etat.erreur('metaTitre') ? 'erreur-metaTitre' : null" />
              @if (etat.erreur('metaTitre'); as m) { <span class="adm-erreur-champ" id="erreur-metaTitre">{{ m }}</span> }
            </label>
            <label class="adm-etiquette">Description pour Google (170 max.)
              <textarea class="adm-saisie" name="metaDescription" maxlength="170" [(ngModel)]="f.metaDescription"
                     [attr.aria-invalid]="etat.erreur('metaDescription') ? true : null" [attr.aria-describedby]="etat.erreur('metaDescription') ? 'erreur-metaDescription' : null" ></textarea>
              @if (etat.erreur('metaDescription'); as m) { <span class="adm-erreur-champ" id="erreur-metaDescription">{{ m }}</span> }
            </label>

            <fieldset class="adm-formulaire">
              <legend>Produits ({{ produits().length }}) — dans l'ordre d'affichage</legend>
              <ul class="produits" aria-label="Produits de la collection">
                @for (p of produits(); track p.id; let i = $index; let dernier = $last) {
                  <li class="produit" [class.produit--masque]="!p.actif">
                    <span class="produit__texte">
                      <span class="produit__nom">{{ i + 1 }}. {{ p.nom }}</span>
                      <span class="produit__meta">{{ p.marque }}@if (p.prixMinimum !== null) { · dès {{ p.prixMinimum | prixFcfa }} }
                        @if (!p.actif) { · masqué sur le site } @else if (!p.enStock) { · en rupture }</span>
                    </span>
                    <button type="button" class="petit" [disabled]="i === 0" (click)="deplacer(i, -1)" [attr.aria-label]="'Monter ' + p.nom">▲</button>
                    <button type="button" class="petit" [disabled]="dernier" (click)="deplacer(i, 1)" [attr.aria-label]="'Descendre ' + p.nom">▼</button>
                    <button type="button" class="petit" (click)="retirer(i)" [attr.aria-label]="'Retirer ' + p.nom">✕</button>
                  </li>
                } @empty {
                  <li class="adm-info">Aucun produit pour l'instant.</li>
                }
              </ul>

              <div class="recherche" role="search">
                <input class="adm-saisie" type="search" name="rechercheProduit" inputmode="search" autocomplete="off" enterkeyhint="search"
                       aria-label="Ajouter un produit (nom, marque ou SKU)" placeholder="Ajouter : nom, marque ou SKU"
                       [value]="saisie()" (input)="saisie.set(valeur($event))" (keydown.enter)="$event.preventDefault(); chercher()" />
                <button biBouton type="button" variante="secondaire" [chargement]="recherche()" (click)="chercher()">Chercher</button>
              </div>
              @if (resultats(); as liste) {
                <ul class="produits" aria-label="Produits à ajouter">
                  @for (r of liste; track r.id) {
                    <li class="produit">
                      <span class="produit__texte">
                        <span class="produit__nom">{{ r.nom }}</span>
                        <span class="produit__meta">{{ r.marque }}@if (r.prixMinimum !== null) { · dès {{ r.prixMinimum | prixFcfa }} }</span>
                      </span>
                      <button biBouton type="button" variante="secondaire" [disabled]="dejaDedans(r.id)" (click)="ajouter(r)">
                        {{ dejaDedans(r.id) ? 'Ajouté' : 'Ajouter' }}
                      </button>
                    </li>
                  } @empty {
                    <li class="adm-info">Aucun produit en ligne ne correspond.</li>
                  }
                </ul>
              }
            </fieldset>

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
              @if (selection()) { <button biBouton type="button" variante="danger" (click)="supprimer()">Supprimer</button> }
            </div>
          </form>
        }
      </div>
    </main>
  `,
})
export class CollectionsAdmin implements OnInit {
  private readonly api = inject(ApiAdminService);

  protected readonly collections = signal<LigneCollection[]>([]);
  protected readonly selection = signal<DetailCollection | null>(null);
  protected readonly produits = signal<ProduitCollection[]>([]);
  protected readonly ouvert = signal(false);
  protected readonly erreur = signal<string | null>(null);
  /** Erreurs du formulaire (sous les champs) et renommage à confirmer. */
  protected readonly etat = new EtatFormulaire();
  /** Élément qui vient d'être créé : le formulaire est vidé, un bouton permet de l'ouvrir. */
  protected readonly creee = signal<{ id: number; nom: string } | null>(null);
  private readonly racine = inject(ElementRef<HTMLElement>);
  protected readonly confirmation = signal<string | null>(null);
  protected readonly envoi = signal(false);
  protected readonly saisie = signal('');
  protected readonly resultats = signal<ProduitRecherche[] | null>(null);
  protected readonly recherche = signal(false);
  protected f: Formulaire = vide();

  ngOnInit(): void {
    void this.charger();
  }

  protected libelleEtat(e: keyof typeof LIBELLES_ETATS): string {
    return LIBELLES_ETATS[e];
  }

  protected valeur(evenement: Event): string {
    return (evenement.target as HTMLInputElement).value;
  }

  private async charger(): Promise<void> {
    try {
      this.collections.set(await this.api.get<LigneCollection[]>(URL));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  protected nouvelle(): void {
    this.creee.set(null);
    this.selection.set(null);
    this.produits.set([]);
    this.f = vide();
    this.resultats.set(null);
    this.etat.effacer();
    this.ouvert.set(true);
  }

  protected async ouvrir(id: number): Promise<void> {
    this.erreur.set(null);
    this.confirmation.set(null);
    this.creee.set(null);
    try {
      this.afficher(await this.api.get<DetailCollection>(`${URL}/${id}`));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  private afficher(d: DetailCollection): void {
    this.selection.set(d);
    this.produits.set(d.produits);
    this.f = {
      titre: d.titre, slug: d.slug, description: d.description ?? '', actif: d.actif, indexable: d.indexable,
      dateDebut: versChampDate(d.dateDebut), dateFin: versChampDate(d.dateFin), metaTitre: d.metaTitre ?? '',
      metaDescription: d.metaDescription ?? '',
    };
    this.resultats.set(null);
    this.etat.effacer();
    this.ouvert.set(true);
  }

  protected fermer(): void {
    this.ouvert.set(false);
    this.selection.set(null);
  }

  // ------------------------------------------------------------------------------------------ produits

  protected deplacer(i: number, sens: -1 | 1): void {
    this.produits.update((liste) => {
      const copie = [...liste];
      [copie[i], copie[i + sens]] = [copie[i + sens], copie[i]];
      return copie;
    });
  }

  protected retirer(i: number): void {
    this.produits.update((liste) => liste.filter((_, rang) => rang !== i));
  }

  protected dejaDedans(id: number): boolean {
    return this.produits().some((p) => p.id === id);
  }

  protected ajouter(r: ProduitRecherche): void {
    if (this.dejaDedans(r.id)) return;
    this.produits.update((liste) => [
      ...liste,
      { id: r.id, slug: r.slug, nom: r.nom, marque: r.marque, prixMinimum: r.prixMinimum, actif: true, enStock: r.enStock },
    ]);
  }

  protected async chercher(): Promise<void> {
    const q = this.saisie().trim();
    if (q.length < 2 || this.recherche()) {
      this.resultats.set(null);
      return;
    }
    this.recherche.set(true);
    try {
      this.resultats.set(await this.api.get<ProduitRecherche[]>(`${URL}/produits`, { q }));
    } catch (e) {
      this.etat.traiter(e);
    } finally {
      this.recherche.set(false);
    }
  }

  // ------------------------------------------------------------------------------------------ enregistrement

  /** `confirme` : l'utilisateur a accepté le renommage d'une collection qui contient des produits (le serveur l'exige). */
  protected async enregistrer(confirme = false): Promise<void> {
    if (this.envoi()) return;
    this.envoi.set(true);
    this.etat.effacer();
    this.confirmation.set(null);
    this.creee.set(null);
    const s = this.selection();
    const corps = {
      titre: this.f.titre.trim(), slug: this.f.slug.trim(), description: this.f.description.trim() || null, actif: this.f.actif,
      indexable: this.f.indexable, dateDebut: depuisChampDate(this.f.dateDebut), dateFin: depuisChampDate(this.f.dateFin),
      metaTitre: this.f.metaTitre.trim() || null, metaDescription: this.f.metaDescription.trim() || null,
      produitIds: this.produits().map((p) => p.id), version: s?.version ?? null,
    };
    try {
      if (s) {
        const d = await this.api.put<DetailCollection>(avecConfirmation(`${URL}/${s.id}`, confirme), corps);
        this.confirmation.set('Collection enregistrée.');
        await this.charger();
        this.afficher(d);
      } else {
        // Formulaire vidé : le titre tapé ensuite crée une autre collection au lieu de renommer celle-ci
        const d = await this.api.post<DetailCollection>(URL, corps);
        await this.charger();
        this.nouvelle();
        this.creee.set({ id: d.id, nom: d.titre });
        this.confirmation.set(`Collection « ${d.titre} » créée.`);
      }
    } catch (e) {
      const code = this.etat.traiter(e, this.racine.nativeElement);
      if (code === 'MODIFICATION_CONCURRENTE' || code === RENOMMAGE_A_CONFIRMER) await this.charger();
    } finally {
      this.envoi.set(false);
    }
  }

  protected async supprimer(): Promise<void> {
    const s = this.selection();
    if (!s || !confirm(`Supprimer la collection « ${s.titre} » ? Les produits ne sont pas touchés.`)) return;
    try {
      await this.api.supprimer(`${URL}/${s.id}`);
      this.fermer();
      this.confirmation.set('Collection supprimée.');
      await this.charger();
    } catch (e) {
      this.etat.traiter(e);
    }
  }
}

function vide(): Formulaire {
  return { titre: '', slug: '', description: '', actif: true, indexable: true, dateDebut: '', dateFin: '', metaTitre: '', metaDescription: '' };
}
