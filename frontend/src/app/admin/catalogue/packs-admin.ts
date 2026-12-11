import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';
import { COTE_MIN_PRODUIT, reduirePhoto } from '../noyau/reduire-photo';
import {
  ApercuPack,
  ChoixPack,
  DetailPack,
  ElementPackAdmin,
  FormulairePack,
  LignePackAdmin,
  corpsPack,
  formulaireDe,
  formulaireVide,
  referenceElement,
} from './modeles-packs';

const URL = '/api/admin/packs';

/**
 * Packs : composition (produits et installations), prix fixe avec aperçu de la ventilation de la facture, somme des
 * prix séparés et économie, photos. Un pack vendu ne se supprime plus : il se désactive.
 */
@Component({
  selector: 'bi-packs-admin',
  imports: [FormsModule, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .liste { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: var(--espace-2); }
    .ligne { display: flex; flex-direction: column; gap: var(--espace-1); width: 100%; min-height: 2.75rem; padding: var(--espace-3); font: inherit; text-align: start; color: inherit; background: var(--couleur-surface); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); cursor: pointer; }
    .ligne[aria-current='true'] { border-color: var(--couleur-accent); background: var(--couleur-accent-leger); }
    .ligne__tete { display: flex; justify-content: space-between; gap: var(--espace-3); flex-wrap: wrap; font-weight: 600; }
    .meta { color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); overflow-wrap: anywhere; }
    .case { display: flex; align-items: center; gap: var(--espace-2); min-height: 2.75rem; }
    .case input { width: 1.5rem; height: 1.5rem; flex: none; }
    .grille { display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--espace-3); }
    @media (min-width: 40rem) { .grille { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); } }
    .element { display: grid; grid-template-columns: minmax(0, 1fr) auto; gap: var(--espace-2); align-items: center; padding-block-end: var(--espace-2); border-block-end: 1px solid var(--couleur-bordure); }
    .element > span { grid-column: 1 / -1; overflow-wrap: anywhere; }
    .element input { width: 100%; min-width: 0; }
    @media (min-width: 40rem) { .element { grid-template-columns: minmax(0, 1fr) 5rem auto; } .element > span { grid-column: auto; } }
    fieldset { margin: 0; padding: var(--espace-3); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); display: flex; flex-direction: column; gap: var(--espace-2); min-width: 0; }
    .photos { display: flex; flex-wrap: wrap; gap: var(--espace-3); list-style: none; margin: 0; padding: 0; }
    .photos img { display: block; object-fit: contain; }
  `,
  template: `
    <main class="conteneur adm-page">
      <h1 class="adm-titre">Packs</h1>
      <div aria-live="polite">
        @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
        @if (info(); as i) { <p class="adm-info" role="status">{{ i }}</p> }
      </div>

      <section class="adm-carte adm-formulaire" aria-label="Liste des packs">
        <ul class="liste">
          @for (p of packs(); track p.id) {
            <li>
              <button type="button" class="ligne" [attr.aria-current]="pack()?.id === p.id" (click)="ouvrir(p.id)">
                <span class="ligne__tete"><span>{{ p.nom }}</span><span>{{ p.prix | prixFcfa }}</span></span>
                <span class="meta">{{ etat(p) }} · {{ p.sku }} · stock {{ p.stock }} · {{ p.vendus }} facturé(s)</span>
                @if (p.economie <= 0) {
                  <span class="adm-alerte">Aucune économie : les éléments séparés coûtent {{ p.prixSepare | prixFcfa }}. Le site n'affiche pas « Vous économisez ».</span>
                } @else {
                  <span class="meta">Économie affichée : {{ p.economie | prixFcfa }}</span>
                }
              </button>
            </li>
          } @empty {
            <li class="meta">Aucun pack.</li>
          }
        </ul>
        <div class="adm-actions"><button biBouton type="button" variante="contour" (click)="nouveau()">Nouveau pack</button></div>
      </section>

      @if (formulaire()) {
        <form class="adm-carte adm-formulaire" (ngSubmit)="enregistrer()" aria-labelledby="titre-pack">
          <h2 id="titre-pack">{{ pack() ? 'Modifier « ' + pack()!.nom + ' »' : 'Nouveau pack' }}</h2>
          <div class="grille">
            <label class="adm-etiquette">Nom
              <input class="adm-saisie" name="nom" required maxlength="200" autocomplete="off" [(ngModel)]="f.nom" />
            </label>
            <label class="adm-etiquette">Référence (SKU, utilisée par les flux et la publicité)
              <input class="adm-saisie" name="sku" required maxlength="50" autocomplete="off" autocapitalize="characters" [(ngModel)]="f.sku" />
            </label>
            <label class="adm-etiquette">Adresse de la page (vide : d'après le nom)
              <input class="adm-saisie" name="slug" maxlength="220" autocomplete="off" [(ngModel)]="f.slug" />
            </label>
            <label class="adm-etiquette">Prix fixe TTC du pack (FCFA)
              <input class="adm-saisie" name="prix" type="number" inputmode="numeric" min="1" step="500" required [(ngModel)]="f.prix" (change)="previsualiser()" />
            </label>
          </div>
          <label class="adm-etiquette">Résumé (listes et recherche)
            <input class="adm-saisie" name="resume" maxlength="500" autocomplete="off" [(ngModel)]="f.descriptionCourte" />
          </label>
          <label class="adm-etiquette">Description (un paragraphe par ligne)
            <textarea class="adm-saisie" name="description" rows="4" maxlength="10000" [(ngModel)]="f.description"></textarea>
          </label>

          <fieldset>
            <legend>Composition</legend>
            @for (e of f.elements; track reference(e)) {
              <div class="element">
                <span>{{ e.nom }}<br /><span class="meta">{{ e.sku }} · {{ e.prixUnitaire | prixFcfa }}{{ e.varianteId ? ' · stock ' + e.stock : ' · installation' }}</span></span>
                <label><span class="visuellement-masque">Quantité de {{ e.nom }}</span>
                  <input class="adm-saisie" type="number" inputmode="numeric" min="1" max="99" [name]="'q-' + reference(e)" [(ngModel)]="e.quantite" (change)="previsualiser()" />
                </label>
                <button biBouton type="button" variante="fantome" (click)="retirer(e)">Retirer</button>
              </div>
            } @empty {
              <p class="meta">Ajoutez au moins un produit.</p>
            }
            <label class="adm-etiquette">Ajouter un produit ou une installation (nom ou référence)
              <input class="adm-saisie" type="search" name="recherche" autocomplete="off" [ngModel]="recherche()" (ngModelChange)="chercher($event)" />
            </label>
            @if (choix().length) {
              <ul class="liste" aria-label="Résultats">
                @for (c of choix(); track reference(c)) {
                  <li>
                    <button type="button" class="ligne" (click)="ajouter(c)">
                      <span class="ligne__tete"><span>{{ c.nom }}</span><span>{{ c.prix | prixFcfa }}</span></span>
                      <span class="meta">{{ c.sku }} · {{ c.varianteId ? 'stock ' + c.stock : 'installation' }}</span>
                    </button>
                  </li>
                }
              </ul>
            }
          </fieldset>

          @if (apercu(); as a) {
            <section aria-labelledby="titre-apercu">
              <h3 id="titre-apercu">Aperçu de la facture d'un pack</h3>
              <div class="adm-tableau-conteneur">
                <table class="adm-tableau adm-tableau--fiches">
                  <thead><tr><th>Ligne</th><th>Quantité</th><th>Prix séparé</th><th>Prix dans le pack</th><th>Total</th></tr></thead>
                  <tbody>
                    @for (l of a.lignes; track $index) {
                      <tr>
                        <td data-libelle="Ligne">{{ l.nom }}</td>
                        <td data-libelle="Quantité">{{ l.quantite }}</td>
                        <td data-libelle="Prix séparé">{{ l.prixSepare | prixFcfa }}</td>
                        <td data-libelle="Prix dans le pack">{{ l.prixVentile | prixFcfa }}</td>
                        <td data-libelle="Total">{{ l.total | prixFcfa }}</td>
                      </tr>
                    }
                  </tbody>
                </table>
              </div>
              <p>Achetés séparément : <strong>{{ a.prixSepare | prixFcfa }}</strong> · Prix du pack : <strong>{{ f.prix | prixFcfa }}</strong> · Stock : <strong>{{ a.stock }}</strong></p>
              @if (a.economie > 0) {
                <p class="adm-info">Le site affichera « Vous économisez {{ a.economie | prixFcfa }} ».</p>
              } @else {
                <p class="adm-alerte">Aucune économie : le site n'affichera rien.</p>
              }
            </section>
          }

          <div class="grille">
            <label class="adm-etiquette">Durée de la visite d'installation
              <select class="adm-saisie" name="duree" [(ngModel)]="f.dureeCreneaux">
                <option [ngValue]="1">Une demi-journée (1 créneau)</option>
                <option [ngValue]="2">Une journée (2 créneaux)</option>
              </select>
            </label>
            <span></span>
            <label class="adm-etiquette">En vente à partir du (facultatif, heure de Dakar)
              <input class="adm-saisie" name="debut" type="datetime-local" [(ngModel)]="f.dateDebut" />
            </label>
            <label class="adm-etiquette">Jusqu'au (facultatif)
              <input class="adm-saisie" name="fin" type="datetime-local" [(ngModel)]="f.dateFin" />
            </label>
            <label class="adm-etiquette">Titre pour Google (facultatif)
              <input class="adm-saisie" name="metaTitre" maxlength="70" autocomplete="off" [(ngModel)]="f.metaTitre" />
            </label>
            <label class="adm-etiquette">Description pour Google (facultative)
              <input class="adm-saisie" name="metaDescription" maxlength="170" autocomplete="off" [(ngModel)]="f.metaDescription" />
            </label>
          </div>
          <label class="case"><input type="checkbox" name="actif" [(ngModel)]="f.actif" /> Pack en vente</label>
          @if (erreurFormulaire(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
          <div class="adm-actions">
            <button biBouton type="submit" variante="principal" [chargement]="envoi()">Enregistrer</button>
            <button biBouton type="button" variante="fantome" (click)="formulaire.set(false)">Fermer</button>
            @if (pack(); as p) {
              <button biBouton type="button" variante="danger" [disabled]="p.commandes > 0" (click)="supprimer()">Supprimer</button>
            }
          </div>
          @if (pack()?.commandes) {
            <p class="meta">Ce pack a déjà été commandé : il ne se supprime plus et sa référence ne change plus. Décochez « Pack en vente » pour le retirer du site.</p>
          }
        </form>

        @if (pack(); as p) {
          <section class="adm-carte adm-formulaire" aria-labelledby="titre-photos">
            <h2 id="titre-photos">Photos</h2>
            <p class="meta">Sans photo propre au pack, le site montre celles de ses produits. La première est la photo principale (flux publicitaires).</p>
            <ul class="photos">
              @for (photo of p.photos; track photo.id; let premiere = $first) {
                <li>
                  <img [src]="photo.url" width="120" height="120" [alt]="photo.texteAlternatif ?? ''" />
                  <div class="adm-actions">
                    @if (!premiere) { <button biBouton type="button" variante="fantome" (click)="principale(photo.id)">Principale</button> }
                    <button biBouton type="button" variante="fantome" (click)="supprimerPhoto(photo.id)">Supprimer</button>
                  </div>
                </li>
              }
            </ul>
            <label class="adm-etiquette">Ajouter des photos (8 au plus)
              <input class="adm-saisie" type="file" multiple accept="image/jpeg,image/png,image/webp" [disabled]="envoi()" (change)="televerser($event)" />
            </label>
          </section>
        }
      }
    </main>
  `,
})
export class PacksAdmin implements OnInit {
  private readonly api = inject(ApiAdminService);

  protected readonly packs = signal<LignePackAdmin[]>([]);
  protected readonly pack = signal<DetailPack | null>(null);
  protected readonly formulaire = signal(false);
  protected readonly apercu = signal<ApercuPack | null>(null);
  protected readonly recherche = signal('');
  protected readonly choix = signal<ChoixPack[]>([]);
  protected readonly erreur = signal<string | null>(null);
  protected readonly erreurFormulaire = signal<string | null>(null);
  protected readonly info = signal<string | null>(null);
  protected readonly envoi = signal(false);
  protected f: FormulairePack = formulaireVide();

  protected readonly reference = referenceElement;

  ngOnInit(): void {
    void this.charger();
  }

  protected etat(p: LignePackAdmin): string {
    if (!p.actif) return 'Désactivé';
    if (!p.visible) return 'Hors de ses dates';
    return p.disponible ? 'En vente' : 'En rupture';
  }

  private async charger(): Promise<void> {
    try {
      this.packs.set(await this.api.get<LignePackAdmin[]>(URL));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  protected nouveau(): void {
    this.pack.set(null);
    this.f = formulaireVide();
    this.apercu.set(null);
    this.ouvrirFormulaire();
  }

  protected async ouvrir(id: number): Promise<void> {
    this.info.set(null);
    try {
      this.recevoir(await this.api.get<DetailPack>(`${URL}/${id}`));
      this.ouvrirFormulaire();
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  private ouvrirFormulaire(): void {
    this.recherche.set('');
    this.choix.set([]);
    this.erreurFormulaire.set(null);
    this.formulaire.set(true);
  }

  private recevoir(detail: DetailPack): void {
    this.pack.set(detail);
    this.f = formulaireDe(detail);
    this.apercu.set(detail.apercu);
  }

  protected async chercher(terme: string): Promise<void> {
    this.recherche.set(terme);
    if (terme.trim().length < 2) {
      this.choix.set([]);
      return;
    }
    try {
      const resultats = await this.api.get<ChoixPack[]>(`${URL}/choix`, { q: terme.trim() });
      // Une réponse en retard sur la saisie est ignorée
      if (terme === this.recherche()) this.choix.set(resultats);
    } catch (e) {
      this.erreurFormulaire.set(lireErreur(e).message);
    }
  }

  protected ajouter(c: ChoixPack): void {
    if (!this.f.elements.some((e) => referenceElement(e) === referenceElement(c))) {
      const element: ElementPackAdmin = {
        varianteId: c.varianteId,
        prestationId: c.prestationId,
        quantite: 1,
        nom: c.nom,
        sku: c.sku,
        prixUnitaire: c.prix,
        stock: c.stock,
      };
      this.f.elements = [...this.f.elements, element];
    }
    this.recherche.set('');
    this.choix.set([]);
    void this.previsualiser();
  }

  protected retirer(element: ElementPackAdmin): void {
    this.f.elements = this.f.elements.filter((e) => e !== element);
    void this.previsualiser();
  }

  protected async previsualiser(): Promise<void> {
    if (!(this.f.prix > 0) || !this.f.elements.length) {
      this.apercu.set(null);
      return;
    }
    try {
      const { prix, elements } = corpsPack(this.f, null);
      this.apercu.set(await this.api.post<ApercuPack>(`${URL}/apercu`, { prix, elements }));
    } catch (e) {
      this.apercu.set(null);
      this.erreurFormulaire.set(lireErreur(e).message);
    }
  }

  protected async enregistrer(): Promise<void> {
    const courant = this.pack();
    await this.executer(
      () => {
        const corps = corpsPack(this.f, courant?.version ?? null);
        return courant
          ? this.api.put<DetailPack>(`${URL}/${courant.id}`, corps)
          : this.api.post<DetailPack>(URL, corps);
      },
      courant ? 'Pack enregistré.' : 'Pack créé.',
    );
  }

  protected async supprimer(): Promise<void> {
    const p = this.pack();
    if (!p || !confirm(`Supprimer définitivement le pack « ${p.nom} » ?`)) return;
    try {
      await this.api.supprimer(`${URL}/${p.id}`);
      this.formulaire.set(false);
      this.pack.set(null);
      this.info.set('Pack supprimé.');
      await this.charger();
    } catch (e) {
      this.erreurFormulaire.set(lireErreur(e).message);
    }
  }

  protected async televerser(evenement: Event): Promise<void> {
    const champ = evenement.target as HTMLInputElement;
    const fichiers = Array.from(champ.files ?? []);
    const p = this.pack();
    if (!p || !fichiers.length) return;
    await this.executer(async () => {
      const corps = new FormData();
      // Une photo à la fois : plusieurs grandes images en mémoire feraient tomber un téléphone modeste
      for (const fichier of fichiers) {
        corps.append('fichiers', await reduirePhoto(fichier, COTE_MIN_PRODUIT));
        corps.append('textesAlternatifs', p.nom);
      }
      return this.api.post<DetailPack>(`${URL}/${p.id}/photos`, corps);
    }, 'Photos ajoutées.');
    champ.value = '';
  }

  protected principale(photoId: number): Promise<void> {
    return this.executer(
      () => this.api.put<DetailPack>(`${URL}/${this.pack()!.id}/photos/${photoId}/principale`, {}),
      'Photo principale changée.',
    );
  }

  protected supprimerPhoto(photoId: number): Promise<void> {
    return this.executer(
      () => this.api.supprimer<DetailPack>(`${URL}/${this.pack()!.id}/photos/${photoId}`),
      'Photo supprimée.',
    );
  }

  private async executer(action: () => Promise<DetailPack>, message: string): Promise<void> {
    if (this.envoi()) return;
    this.envoi.set(true);
    this.erreurFormulaire.set(null);
    this.info.set(null);
    try {
      this.recevoir(await action());
      this.info.set(message);
      await this.charger();
    } catch (e) {
      const lue = lireErreur(e);
      this.erreurFormulaire.set(Object.values(lue.champs)[0] ?? lue.message);
    } finally {
      this.envoi.set(false);
    }
  }
}
