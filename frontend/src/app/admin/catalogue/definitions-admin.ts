import { ChangeDetectionStrategy, Component, ElementRef, OnInit, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { ApiAdminService } from '../noyau/api-admin.service';
import { EtatFormulaire, avecConfirmation } from './etat-formulaire';
import { LIBELLES_TYPES, LigneDefinition, NoeudCategorie, TypeCaracteristique, construireArbre } from './modeles-catalogue';

interface Formulaire {
  cle: string;
  libelle: string;
  unite: string;
  type: TypeCaracteristique;
  groupe: string;
  filtrable: boolean;
  cleRecherche: boolean;
  ordreCarte: number | null;
  libelleCourt: string;
  /** Une option par ligne (type liste seulement). */
  options: string;
}

const URL = '/api/admin/definitions-caracteristiques';

/**
 * Caractéristiques techniques par catégorie : libellé, groupe, filtre du catalogue, clé de recherche, ordre, position et
 * libellé court sur la carte produit. Le type est figé dès qu'une valeur existe (le serveur refuse et l'écran le dit).
 * Supprimer une caractéristique utilisée efface ses valeurs : une fenêtre d'avertissement donne le nombre de valeurs et de
 * produits concernés, et ce nombre est renvoyé au serveur qui le recontrôle.
 */
@Component({
  selector: 'bi-definitions-admin',
  imports: [FormsModule, Bouton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .mise-en-page { display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--espace-4); }
    .mise-en-page > * { min-width: 0; }
    input, select, textarea { max-width: 100%; }
    @media (min-width: 64rem) { .mise-en-page { grid-template-columns: minmax(0, 1fr) minmax(0, 26rem); align-items: start; } }
    .liste { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: var(--espace-1); }
    .def { display: flex; align-items: center; gap: var(--espace-1); }
    .def__ouvrir { flex: 1; min-width: 0; min-height: 2.75rem; display: flex; flex-direction: column; justify-content: center; padding: var(--espace-1) var(--espace-3); font: inherit; text-align: start; color: inherit; background: var(--couleur-surface); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); cursor: pointer; }
    .def__ouvrir[aria-current='true'] { border-color: var(--couleur-accent); background: var(--couleur-accent-leger); }
    .def__ouvrir:disabled { cursor: default; background: var(--couleur-fond); }
    .def__nom { font-weight: 600; overflow-wrap: anywhere; }
    .def__meta { color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); }
    .etiquette { display: inline-block; margin-inline-end: var(--espace-1); padding: 0 var(--espace-2); font-size: var(--taille-xs, 0.75rem); background: var(--couleur-fond); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); }
    .fleche { width: 2.75rem; height: 2.75rem; flex: none; font: inherit; color: inherit; background: var(--couleur-fond); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); cursor: pointer; }
    .fleche:disabled { opacity: 0.35; cursor: default; }
    .rangee { display: grid; gap: var(--espace-3); }
    @media (min-width: 30rem) { .rangee { grid-template-columns: 1fr 1fr; } }
    .case { display: flex; align-items: center; gap: var(--espace-2); min-height: 2.75rem; }
    .case input { width: 1.5rem; height: 1.5rem; }
    .mono { font-family: var(--police-mono); overflow-wrap: anywhere; }
    textarea.adm-saisie { min-height: 6rem; resize: vertical; }
    .modale { position: fixed; inset: 0; z-index: var(--z-modale, 100); display: grid; place-items: center; padding: var(--espace-4); background: rgb(0 0 0 / 0.5); }
    .modale__boite { width: min(28rem, 100%); }
  `,
  template: `
    <main class="conteneur adm-page">
      <h1 class="adm-titre">Caractéristiques techniques</h1>

      <label class="adm-etiquette">Catégorie
        <select class="adm-saisie" name="categorie" [value]="categorieId() ?? ''" (change)="choisirCategorie($event)">
          <option value="">Choisir une catégorie…</option>
          @for (l of arbre(); track l.noeud.id) {
            <option [value]="l.noeud.id">{{ '— '.repeat(l.profondeur) }}{{ l.noeud.nom }}</option>
          }
        </select>
      </label>

      <div aria-live="polite">
        @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
        @if (confirmation(); as c) { <p class="adm-info" role="status">{{ c }}</p> }
      </div>

      @if (categorieId() !== null) {
        <div class="adm-actions"><button biBouton type="button" variante="principal" (click)="nouvelle()">Nouvelle caractéristique</button></div>

        <div class="mise-en-page">
          <ul class="liste" aria-label="Caractéristiques de la catégorie">
            @for (d of definitions(); track d.id) {
              <li class="def">
                <button type="button" class="def__ouvrir" [disabled]="d.herite" [attr.aria-current]="selection()?.id === d.id" (click)="ouvrir(d)">
                  <span class="def__nom">{{ d.libelle }}@if (d.unite) { <span class="def__meta"> ({{ d.unite }})</span> }</span>
                  <span class="def__meta"><span class="mono">{{ d.cle }}</span> · {{ libelleType(d.type) }} · {{ d.groupe }}</span>
                  <span>
                    @if (d.herite) { <span class="etiquette">Définie sur « {{ d.categorie }} »</span> }
                    @if (d.filtrable) { <span class="etiquette">Filtre</span> }
                    @if (d.cleRecherche) { <span class="etiquette">Recherche</span> }
                    @if (d.ordreCarte) { <span class="etiquette">Carte n° {{ d.ordreCarte }}</span> }
                    <span class="def__meta">{{ d.valeurs }} valeur(s)</span>
                  </span>
                </button>
                @if (!d.herite) {
                  <button type="button" class="fleche" [disabled]="!peutDeplacer(d, -1)" (click)="deplacer(d, -1)" [attr.aria-label]="'Monter ' + d.libelle">▲</button>
                  <button type="button" class="fleche" [disabled]="!peutDeplacer(d, 1)" (click)="deplacer(d, 1)" [attr.aria-label]="'Descendre ' + d.libelle">▼</button>
                }
              </li>
            } @empty {
              <li class="adm-info">Aucune caractéristique pour cette catégorie.</li>
            }
          </ul>

          @if (ouvert()) {
            <form class="adm-carte adm-formulaire" (ngSubmit)="enregistrer()" aria-labelledby="titre-def">
              <h2 id="titre-def">{{ selection() ? 'Modifier « ' + selection()!.libelle + ' »' : 'Nouvelle caractéristique' }}</h2>
              <label class="adm-etiquette">Libellé affiché
                <input class="adm-saisie" name="libelle" required maxlength="100" autocomplete="off" [(ngModel)]="f.libelle"
                     [attr.aria-invalid]="etat.erreur('libelle') ? true : null" [attr.aria-describedby]="etat.erreur('libelle') ? 'erreur-libelle' : null" />
              @if (etat.erreur('libelle'); as m) { <span class="adm-erreur-champ" id="erreur-libelle">{{ m }}</span> }
              </label>
              <label class="adm-etiquette">Clé technique (colonne « car_… » de l'import CSV)
                <input class="adm-saisie mono" name="cle" maxlength="60" autocomplete="off" autocapitalize="none" spellcheck="false"
                       [readOnly]="!!selection()" [required]="!selection()" placeholder="ram_go" [(ngModel)]="f.cle"
                     [attr.aria-invalid]="etat.erreur('cle') ? true : null" [attr.aria-describedby]="etat.erreur('cle') ? 'erreur-cle' : null" />
              @if (etat.erreur('cle'); as m) { <span class="adm-erreur-champ" id="erreur-cle">{{ m }}</span> }
              </label>
              @if (selection()) { <p class="adm-info">La clé ne change plus : l'import et les anciens fichiers s'en servent.</p> }
              <label class="adm-etiquette">Type de valeur
                <select class="adm-saisie" name="type" [(ngModel)]="f.type" [disabled]="typeFige()"
                     [attr.aria-invalid]="etat.erreur('type') ? true : null" [attr.aria-describedby]="etat.erreur('type') ? 'erreur-type' : null" >
                  @for (t of types; track t) { <option [value]="t">{{ libelleType(t) }}</option> }
                </select>
              @if (etat.erreur('type'); as m) { <span class="adm-erreur-champ" id="erreur-type">{{ m }}</span> }
              </label>
              @if (typeFige()) {
                <p class="adm-info">Le type est figé : {{ selection()!.valeurs }} valeur(s) sont déjà saisies sur des produits.</p>
              }
              @if (f.type === 'LISTE') {
                <label class="adm-etiquette">Choix possibles (un par ligne)
                  <textarea class="adm-saisie" name="options" [(ngModel)]="f.options"
                     [attr.aria-invalid]="etat.erreur('options') ? true : null" [attr.aria-describedby]="etat.erreur('options') ? 'erreur-options' : null" ></textarea>
              @if (etat.erreur('options'); as m) { <span class="adm-erreur-champ" id="erreur-options">{{ m }}</span> }
                </label>
              }
              <div class="rangee">
                <label class="adm-etiquette">Groupe du tableau
                  <input class="adm-saisie" name="groupe" required maxlength="60" autocomplete="off" placeholder="Puissance" [(ngModel)]="f.groupe"
                     [attr.aria-invalid]="etat.erreur('groupe') ? true : null" [attr.aria-describedby]="etat.erreur('groupe') ? 'erreur-groupe' : null" />
              @if (etat.erreur('groupe'); as m) { <span class="adm-erreur-champ" id="erreur-groupe">{{ m }}</span> }
                </label>
                <label class="adm-etiquette">Unité
                  <input class="adm-saisie" name="unite" maxlength="20" autocomplete="off" placeholder="Go, GHz, pouces…" [(ngModel)]="f.unite"
                     [attr.aria-invalid]="etat.erreur('unite') ? true : null" [attr.aria-describedby]="etat.erreur('unite') ? 'erreur-unite' : null" />
              @if (etat.erreur('unite'); as m) { <span class="adm-erreur-champ" id="erreur-unite">{{ m }}</span> }
                </label>
              </div>
              <label class="case"><input type="checkbox" name="filtrable" [(ngModel)]="f.filtrable" /> Proposer comme filtre dans la catégorie</label>
              <label class="case"><input type="checkbox" name="cleRecherche" [(ngModel)]="f.cleRecherche" /> Utiliser dans la recherche du site</label>
              <div class="rangee">
                <label class="adm-etiquette">Position sur la carte produit
                  <select class="adm-saisie" name="ordreCarte" [(ngModel)]="f.ordreCarte"
                     [attr.aria-invalid]="etat.erreur('ordreCarte') ? true : null" [attr.aria-describedby]="etat.erreur('ordreCarte') ? 'erreur-ordreCarte' : null" >
                    <option [ngValue]="null">Pas sur la carte</option>
                    @for (n of [1, 2, 3, 4]; track n) { <option [ngValue]="n">{{ n }}</option> }
                  </select>
              @if (etat.erreur('ordreCarte'); as m) { <span class="adm-erreur-champ" id="erreur-ordreCarte">{{ m }}</span> }
                </label>
                <label class="adm-etiquette">Libellé court sur la carte (20 max.)
                  <input class="adm-saisie" name="libelleCourt" maxlength="20" autocomplete="off" placeholder="Volume" [(ngModel)]="f.libelleCourt"
                     [attr.aria-invalid]="etat.erreur('libelleCourt') ? true : null" [attr.aria-describedby]="etat.erreur('libelleCourt') ? 'erreur-libelleCourt' : null" />
              @if (etat.erreur('libelleCourt'); as m) { <span class="adm-erreur-champ" id="erreur-libelleCourt">{{ m }}</span> }
                </label>
              </div>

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
                @if (selection()) { <button biBouton type="button" variante="danger" (click)="demanderSuppression()">Supprimer</button> }
              </div>
            </form>
          }
        </div>
      }
    </main>

    @if (suppression(); as d) {
      <div class="modale" role="dialog" aria-modal="true" aria-labelledby="titre-suppression">
        <div class="adm-carte adm-formulaire modale__boite">
          <h2 id="titre-suppression">Supprimer « {{ d.libelle }} » ?</h2>
          @if (d.valeurs > 0) {
            <p class="adm-alerte" role="alert">Cette caractéristique est renseignée sur <strong>{{ d.valeurs }} valeur(s)</strong>, sur
              <strong>{{ d.produits }} produit(s)</strong>. Les supprimer est <strong>irréversible</strong> : ces fiches perdent l'information
              (et le filtre correspondant disparaît de la catégorie).</p>
          } @else {
            <p>Aucun produit n'utilise cette caractéristique.</p>
          }
          @if (erreurSuppression(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
          <div class="adm-actions">
            <button biBouton type="button" variante="danger" [chargement]="envoi()" (click)="confirmerSuppression()">
              {{ d.valeurs > 0 ? 'Supprimer avec ses ' + d.valeurs + ' valeur(s)' : 'Supprimer' }}
            </button>
            <button biBouton type="button" variante="fantome" (click)="suppression.set(null)">Annuler</button>
          </div>
        </div>
      </div>
    }
  `,
})
export class DefinitionsAdmin implements OnInit {
  private readonly api = inject(ApiAdminService);

  protected readonly types: TypeCaracteristique[] = ['TEXTE', 'NOMBRE', 'BOOLEEN', 'LISTE'];
  protected readonly noeuds = signal<NoeudCategorie[]>([]);
  protected readonly arbre = computed(() => construireArbre(this.noeuds()));
  protected readonly categorieId = signal<number | null>(null);
  protected readonly definitions = signal<LigneDefinition[]>([]);
  protected readonly selection = signal<LigneDefinition | null>(null);
  protected readonly ouvert = signal(false);
  protected readonly suppression = signal<LigneDefinition | null>(null);
  protected readonly erreur = signal<string | null>(null);
  /** Erreurs du formulaire (sous les champs) et renommage à confirmer. */
  protected readonly etat = new EtatFormulaire();
  private readonly racine = inject(ElementRef<HTMLElement>);
  protected readonly erreurSuppression = signal<string | null>(null);
  protected readonly confirmation = signal<string | null>(null);
  protected readonly envoi = signal(false);
  protected f: Formulaire = vide();

  ngOnInit(): void {
    void this.chargerCategories();
  }

  protected libelleType(t: TypeCaracteristique): string {
    return LIBELLES_TYPES[t];
  }

  protected typeFige(): boolean {
    return (this.selection()?.valeurs ?? 0) > 0;
  }

  private async chargerCategories(): Promise<void> {
    try {
      this.noeuds.set(await this.api.get<NoeudCategorie[]>('/api/admin/categories'));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  protected async choisirCategorie(evenement: Event): Promise<void> {
    const valeur = (evenement.target as HTMLSelectElement).value;
    this.fermer();
    this.confirmation.set(null);
    if (!valeur) {
      this.categorieId.set(null);
      this.definitions.set([]);
      return;
    }
    this.categorieId.set(Number(valeur));
    await this.charger();
  }

  private async charger(): Promise<void> {
    const id = this.categorieId();
    if (id === null) return;
    this.erreur.set(null);
    try {
      const lignes = await this.api.get<LigneDefinition[]>(URL, { categorieId: String(id) });
      if (this.categorieId() === id) this.definitions.set(lignes);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  // ------------------------------------------------------------------------------------------ ordre

  private propres(): LigneDefinition[] {
    return this.definitions().filter((d) => !d.herite);
  }

  protected peutDeplacer(d: LigneDefinition, sens: -1 | 1): boolean {
    const propres = this.propres();
    const i = propres.findIndex((x) => x.id === d.id);
    return sens === -1 ? i > 0 : i >= 0 && i < propres.length - 1;
  }

  /** L'ordre est celui du tableau des caractéristiques ; il se règle à l'intérieur d'un même groupe, comme à l'affichage. */
  protected async deplacer(d: LigneDefinition, sens: -1 | 1): Promise<void> {
    const ids = this.propres().map((x) => x.id);
    const i = ids.indexOf(d.id);
    if (i < 0 || i + sens < 0 || i + sens >= ids.length) return;
    [ids[i], ids[i + sens]] = [ids[i + sens], ids[i]];
    try {
      this.definitions.set(await this.api.post<LigneDefinition[]>(`${URL}/ordre`, { categorieId: this.categorieId(), ids }));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  // ------------------------------------------------------------------------------------------ fiche

  protected nouvelle(): void {
    this.selection.set(null);
    this.f = vide();
    this.etat.effacer();
    this.ouvert.set(true);
  }

  protected ouvrir(d: LigneDefinition): void {
    this.selection.set(d);
    this.f = {
      cle: d.cle, libelle: d.libelle, unite: d.unite ?? '', type: d.type, groupe: d.groupe, filtrable: d.filtrable,
      cleRecherche: d.cleRecherche, ordreCarte: d.ordreCarte, libelleCourt: d.libelleCourt ?? '', options: (d.options ?? []).join('\n'),
    };
    this.etat.effacer();
    this.confirmation.set(null);
    this.ouvert.set(true);
  }

  protected fermer(): void {
    this.ouvert.set(false);
    this.selection.set(null);
  }

  /** `confirme` : l'utilisateur a accepté de renommer une caractéristique déjà renseignée (le serveur l'exige). */
  protected async enregistrer(confirme = false): Promise<void> {
    if (this.envoi()) return;
    this.envoi.set(true);
    this.etat.effacer();
    this.confirmation.set(null);
    const s = this.selection();
    const options = this.f.type === 'LISTE' ? this.f.options.split('\n').map((o) => o.trim()).filter((o) => o) : null;
    const corps = {
      categorieId: this.categorieId(), cle: this.f.cle.trim(), libelle: this.f.libelle.trim(), unite: this.f.unite.trim() || null,
      type: this.f.type, groupe: this.f.groupe.trim(), filtrable: this.f.filtrable, cleRecherche: this.f.cleRecherche,
      ordre: s?.ordre ?? null, ordreCarte: this.f.ordreCarte, libelleCourt: this.f.libelleCourt.trim() || null, options,
      version: s?.version ?? null,
    };
    try {
      if (s) await this.api.put<LigneDefinition>(avecConfirmation(`${URL}/${s.id}`, confirme), corps);
      else await this.api.post<LigneDefinition>(URL, corps);
      this.confirmation.set(s ? 'Caractéristique enregistrée.' : 'Caractéristique créée.');
      this.fermer();
      await this.charger();
    } catch (e) {
      if (this.etat.traiter(e, this.racine.nativeElement) === 'MODIFICATION_CONCURRENTE') await this.charger();
    } finally {
      this.envoi.set(false);
    }
  }

  // ------------------------------------------------------------------------------------------ suppression

  /** Relit d'abord la définition : le nombre de valeurs annoncé est celui du moment, pas celui de l'ouverture de la page. */
  protected async demanderSuppression(): Promise<void> {
    const s = this.selection();
    if (!s) return;
    this.erreurSuppression.set(null);
    try {
      this.suppression.set(await this.api.get<LigneDefinition>(`${URL}/${s.id}`));
    } catch (e) {
      this.etat.traiter(e);
    }
  }

  protected async confirmerSuppression(): Promise<void> {
    const d = this.suppression();
    if (!d || this.envoi()) return;
    this.envoi.set(true);
    this.erreurSuppression.set(null);
    try {
      await this.api.supprimer(d.valeurs > 0 ? `${URL}/${d.id}?valeurs=${d.valeurs}` : `${URL}/${d.id}`);
      this.suppression.set(null);
      this.fermer();
      this.confirmation.set(`« ${d.libelle} » supprimée${d.valeurs > 0 ? ` avec ses ${d.valeurs} valeur(s)` : ''}.`);
      await this.charger();
    } catch (e) {
      const lue = lireErreur(e);
      this.erreurSuppression.set(lue.message);
      // Des valeurs ont été ajoutées entre-temps : le nouvel avertissement remplace l'ancien
      if (lue.code === 'CONFIRMATION_REQUISE') {
        await this.demanderSuppression();
        this.erreurSuppression.set("Le nombre de valeurs a changé depuis l'ouverture : vérifiez-le et confirmez de nouveau.");
      }
    } finally {
      this.envoi.set(false);
    }
  }
}

function vide(): Formulaire {
  return { cle: '', libelle: '', unite: '', type: 'TEXTE', groupe: '', filtrable: false, cleRecherche: false, ordreCarte: null, libelleCourt: '', options: '' };
}
