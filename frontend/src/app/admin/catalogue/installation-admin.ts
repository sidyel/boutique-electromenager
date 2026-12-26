import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';

export interface PrestationLigne {
  id: number;
  code: string;
  nom: string;
  description: string | null;
  inclus: string | null;
  prix: number;
  dureeCreneaux: number;
  garantieMois: number;
  actif: boolean;
  categorieIds: number[];
  /** Produits et variantes qui la proposent. */
  produits: number;
  commandes: number;
  version: number;
  /** Plage de puissance couverte, en CV (facultative). */
  puissanceCvMin?: number | null;
  puissanceCvMax?: number | null;
}

export interface SupplementLigne {
  id: number;
  code: string;
  nom: string;
  description: string | null;
  unite: string;
  prix: number;
  actif: boolean;
  version: number;
}

interface FormPrestation {
  code: string;
  nom: string;
  inclus: string;
  prix: number;
  dureeCreneaux: number;
  garantieMois: number;
  actif: boolean;
  /** En CV, virgule ou point (« 2,5 ») ; vide = sans limite. */
  puissanceMin: string;
  puissanceMax: string;
}

interface FormSupplement {
  code: string;
  nom: string;
  unite: string;
  prix: number;
  actif: boolean;
}

const URL_PRESTATIONS = '/api/admin/prestations';
const URL_SUPPLEMENTS = '/api/admin/supplements';

/**
 * Installation : prestations à prix fixe par type d'appareil (ce qui est inclus, durée en demi-journées, garantie
 * d'installation) et suppléments facturés sur place. Une prestation vendue ne se supprime plus ; une prestation
 * exigée par un produit ne se désactive pas.
 */
@Component({
  selector: 'bi-installation-admin',
  imports: [FormsModule, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .liste { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: var(--espace-2); }
    .ligne { display: flex; flex-direction: column; gap: var(--espace-1); width: 100%; min-height: 2.75rem; padding: var(--espace-3); font: inherit; text-align: start; color: inherit; background: var(--couleur-surface); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); cursor: pointer; }
    .ligne[aria-current='true'] { border-color: var(--couleur-accent); background: var(--couleur-accent-leger); }
    .ligne--inactive { opacity: .7; }
    .ligne__tete { display: flex; justify-content: space-between; gap: var(--espace-3); flex-wrap: wrap; font-weight: 600; }
    .ligne__meta { color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); overflow-wrap: anywhere; }
    .case { display: flex; align-items: center; gap: var(--espace-2); min-height: 2.75rem; }
    .case input { width: 1.5rem; height: 1.5rem; flex: none; }
    .grille { display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--espace-3); }
    @media (min-width: 40rem) { .grille { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); } }
  `,
  template: `
    <main class="conteneur adm-page">
      <h1 class="adm-titre">Installation</h1>
      <div aria-live="polite">
        @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
        @if (info(); as i) { <p class="adm-info" role="status">{{ i }}</p> }
      </div>

      <section class="adm-carte adm-formulaire" aria-labelledby="titre-prestations">
        <h2 id="titre-prestations">Prestations d'installation</h2>
        <ul class="liste" aria-label="Prestations">
          @for (p of prestations(); track p.id) {
            <li>
              <button type="button" class="ligne" [class.ligne--inactive]="!p.actif" [attr.aria-current]="prestation()?.id === p.id" (click)="ouvrirPrestation(p)">
                <span class="ligne__tete"><span>{{ p.nom }}@if (!p.actif) { (désactivée) }</span><span>{{ p.prix | prixFcfa }}</span></span>
                <span class="ligne__meta">{{ p.code }} · {{ p.dureeCreneaux === 1 ? 'une demi-journée' : 'une journée' }} · garantie {{ p.garantieMois }} mois · {{ p.produits }} produit(s) ou variante(s) · {{ p.commandes }} vente(s){{ plage(p) }}</span>
              </button>
            </li>
          } @empty {
            <li class="adm-info">Aucune prestation.</li>
          }
        </ul>
        <div class="adm-actions"><button biBouton type="button" variante="contour" (click)="nouvellePrestation()">Nouvelle prestation</button></div>
      </section>

      @if (formPrestation()) {
        <form class="adm-carte adm-formulaire" (ngSubmit)="enregistrerPrestation()" aria-labelledby="titre-presta">
          <h2 id="titre-presta">{{ prestation() ? 'Modifier « ' + prestation()!.nom + ' »' : 'Nouvelle prestation' }}</h2>
          <div class="grille">
            <label class="adm-etiquette">Code (majuscules, chiffres, tirets)
              <input class="adm-saisie" name="code" required maxlength="40" autocomplete="off" autocapitalize="characters" [(ngModel)]="p.code" />
            </label>
            <label class="adm-etiquette">Nom affiché au client
              <input class="adm-saisie" name="nom" required maxlength="150" autocomplete="off" [(ngModel)]="p.nom" />
            </label>
          </div>
          <label class="adm-etiquette">Ce qui est inclus
            <textarea class="adm-saisie" name="inclus" rows="3" maxlength="1000" [(ngModel)]="p.inclus"></textarea>
          </label>
          <div class="grille">
            <label class="adm-etiquette">Prix fixe TTC (FCFA)
              <input class="adm-saisie" name="prix" type="number" inputmode="numeric" min="0" step="500" required [(ngModel)]="p.prix" />
            </label>
            <label class="adm-etiquette">Durée
              <select class="adm-saisie" name="duree" [(ngModel)]="p.dureeCreneaux">
                <option [ngValue]="1">Une demi-journée</option>
                <option [ngValue]="2">Une journée</option>
              </select>
            </label>
            <label class="adm-etiquette">Garantie d'installation (mois)
              <input class="adm-saisie" name="garantie" type="number" inputmode="numeric" min="0" max="120" required [(ngModel)]="p.garantieMois" />
            </label>
            <label class="adm-etiquette">Puissance minimale couverte (CV, facultatif)
              <input class="adm-saisie mono" name="puissanceMin" inputmode="decimal" autocomplete="off" placeholder="Ex. 2" [(ngModel)]="p.puissanceMin" />
            </label>
            <label class="adm-etiquette">Puissance maximale couverte (CV, facultatif)
              <input class="adm-saisie mono" name="puissanceMax" inputmode="decimal" autocomplete="off" placeholder="Ex. 2,5" [(ngModel)]="p.puissanceMax" />
            </label>
          </div>
          <p class="adm-info">La plage de puissance sert d'aide dans la fiche produit : un avertissement s'affiche si une variante en sort. Chaque variante choisit son installation dans la fiche produit.</p>
          <label class="case"><input type="checkbox" name="actifP" [(ngModel)]="p.actif" /> Prestation active</label>
          @if (erreurPrestation(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
          <div class="adm-actions">
            <button biBouton type="submit" variante="principal" [chargement]="envoi()">Enregistrer</button>
            <button biBouton type="button" variante="fantome" (click)="formPrestation.set(false)">Fermer</button>
            @if (prestation(); as s) {
              <button biBouton type="button" variante="danger" [disabled]="s.commandes > 0 || s.produits > 0" (click)="supprimerPrestation()">Supprimer</button>
            }
          </div>
          @if (prestation(); as s) {
            @if (s.commandes > 0) {
              <p class="adm-info">Suppression impossible : cette prestation a déjà été vendue ({{ s.commandes }} ligne(s) de commande). Décochez « Prestation active » pour ne plus la proposer ; les commandes et factures gardent leur libellé et leur prix.</p>
            } @else if (s.produits > 0) {
              <p class="adm-info">Suppression impossible : {{ s.produits }} produit(s) ou variante(s) proposent cette prestation. Retirez-la de ces produits et variantes, ou décochez « Prestation active ».</p>
            }
          }
        </form>
      }

      <section class="adm-carte adm-formulaire" aria-labelledby="titre-supplements">
        <h2 id="titre-supplements">Suppléments sur place</h2>
        <p class="adm-info">Facturés par le technicien quand l'installation demande plus que le forfait (mètre de liaison en plus, support, percement).</p>
        <ul class="liste" aria-label="Suppléments">
          @for (s of supplements(); track s.id) {
            <li>
              <button type="button" class="ligne" [class.ligne--inactive]="!s.actif" [attr.aria-current]="supplement()?.id === s.id" (click)="ouvrirSupplement(s)">
                <span class="ligne__tete"><span>{{ s.nom }}@if (!s.actif) { (désactivé) }</span><span>{{ s.prix | prixFcfa }} / {{ s.unite }}</span></span>
                <span class="ligne__meta">{{ s.code }}</span>
              </button>
            </li>
          } @empty {
            <li class="adm-info">Aucun supplément.</li>
          }
        </ul>
        <div class="adm-actions"><button biBouton type="button" variante="contour" (click)="nouveauSupplement()">Nouveau supplément</button></div>
      </section>

      @if (formSupplement()) {
        <form class="adm-carte adm-formulaire" (ngSubmit)="enregistrerSupplement()" aria-labelledby="titre-supp">
          <h2 id="titre-supp">{{ supplement() ? 'Modifier « ' + supplement()!.nom + ' »' : 'Nouveau supplément' }}</h2>
          <div class="grille">
            <label class="adm-etiquette">Code
              <input class="adm-saisie" name="codeS" required maxlength="40" autocomplete="off" autocapitalize="characters" [(ngModel)]="s.code" />
            </label>
            <label class="adm-etiquette">Nom
              <input class="adm-saisie" name="nomS" required maxlength="150" autocomplete="off" [(ngModel)]="s.nom" />
            </label>
            <label class="adm-etiquette">Unité (mètre, support…)
              <input class="adm-saisie" name="unite" required maxlength="30" autocomplete="off" [(ngModel)]="s.unite" />
            </label>
            <label class="adm-etiquette">Prix par unité (FCFA)
              <input class="adm-saisie" name="prixS" type="number" inputmode="numeric" min="0" step="500" required [(ngModel)]="s.prix" />
            </label>
          </div>
          <label class="case"><input type="checkbox" name="actifS" [(ngModel)]="s.actif" /> Supplément actif</label>
          @if (erreurSupplement(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
          <div class="adm-actions">
            <button biBouton type="submit" variante="principal" [chargement]="envoi()">Enregistrer</button>
            <button biBouton type="button" variante="fantome" (click)="formSupplement.set(false)">Fermer</button>
            @if (supplement()) { <button biBouton type="button" variante="danger" (click)="supprimerSupplement()">Supprimer</button> }
          </div>
        </form>
      }
    </main>
  `,
})
export class InstallationAdmin implements OnInit {
  private readonly api = inject(ApiAdminService);

  protected readonly prestations = signal<PrestationLigne[]>([]);
  protected readonly supplements = signal<SupplementLigne[]>([]);
  protected readonly prestation = signal<PrestationLigne | null>(null);
  protected readonly supplement = signal<SupplementLigne | null>(null);
  protected readonly formPrestation = signal(false);
  protected readonly formSupplement = signal(false);
  protected readonly erreur = signal<string | null>(null);
  protected readonly erreurPrestation = signal<string | null>(null);
  protected readonly erreurSupplement = signal<string | null>(null);
  protected readonly info = signal<string | null>(null);
  protected readonly envoi = signal(false);
  protected p: FormPrestation = videPrestation();
  protected s: FormSupplement = videSupplement();

  ngOnInit(): void {
    void this.charger();
  }

  private async charger(): Promise<void> {
    try {
      this.prestations.set(await this.api.get<PrestationLigne[]>(URL_PRESTATIONS));
      this.supplements.set(await this.api.get<SupplementLigne[]>(URL_SUPPLEMENTS));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  protected nouvellePrestation(): void {
    this.prestation.set(null);
    this.p = videPrestation();
    this.erreurPrestation.set(null);
    this.formPrestation.set(true);
  }

  /** « · 2 à 2,5 CV » dans la liste ; rien sans plage. */
  protected plage(l: PrestationLigne): string {
    const min = l.puissanceCvMin ?? null;
    const max = l.puissanceCvMax ?? null;
    if (min === null && max === null) return '';
    if (min === null) return ` · jusqu'à ${versSaisie(max)} CV`;
    if (max === null) return ` · à partir de ${versSaisie(min)} CV`;
    return ` · ${versSaisie(min)} à ${versSaisie(max)} CV`;
  }

  protected ouvrirPrestation(l: PrestationLigne): void {
    this.prestation.set(l);
    this.p = {
      code: l.code, nom: l.nom, inclus: l.inclus ?? '', prix: l.prix, dureeCreneaux: l.dureeCreneaux, garantieMois: l.garantieMois,
      actif: l.actif, puissanceMin: versSaisie(l.puissanceCvMin), puissanceMax: versSaisie(l.puissanceCvMax),
    };
    this.erreurPrestation.set(null);
    this.info.set(null);
    this.formPrestation.set(true);
  }

  protected async enregistrerPrestation(): Promise<void> {
    if (this.envoi()) return;
    this.envoi.set(true);
    this.erreurPrestation.set(null);
    const courante = this.prestation();
    const { puissanceMin, puissanceMax, ...champs } = this.p;
    const corps = {
      ...champs,
      puissanceCvMin: depuisSaisie(puissanceMin),
      puissanceCvMax: depuisSaisie(puissanceMax),
      code: this.p.code.trim().toUpperCase(),
      nom: this.p.nom.trim(),
      inclus: this.p.inclus.trim() || null,
      // les catégories liées (réglées à la création des données) sont conservées ; vide = toutes les catégories
      categorieIds: courante?.categorieIds ?? [],
      version: courante?.version ?? null,
    };
    try {
      const l = courante
        ? await this.api.put<PrestationLigne>(`${URL_PRESTATIONS}/${courante.id}`, corps)
        : await this.api.post<PrestationLigne>(URL_PRESTATIONS, corps);
      this.info.set(courante ? 'Prestation enregistrée.' : 'Prestation créée.');
      await this.charger();
      this.ouvrirPrestation(this.prestations().find((x) => x.id === l.id) ?? l);
    } catch (e) {
      const lue = lireErreur(e);
      this.erreurPrestation.set(lue.message);
      if (lue.code === 'MODIFICATION_CONCURRENTE') await this.charger();
    } finally {
      this.envoi.set(false);
    }
  }

  protected async supprimerPrestation(): Promise<void> {
    const l = this.prestation();
    if (!l || !confirm(`Supprimer définitivement la prestation « ${l.nom} » ?`)) return;
    try {
      await this.api.supprimer(`${URL_PRESTATIONS}/${l.id}`);
      this.formPrestation.set(false);
      this.prestation.set(null);
      this.info.set('Prestation supprimée.');
      await this.charger();
    } catch (e) {
      this.erreurPrestation.set(lireErreur(e).message);
    }
  }

  protected nouveauSupplement(): void {
    this.supplement.set(null);
    this.s = videSupplement();
    this.erreurSupplement.set(null);
    this.formSupplement.set(true);
  }

  protected ouvrirSupplement(l: SupplementLigne): void {
    this.supplement.set(l);
    this.s = { code: l.code, nom: l.nom, unite: l.unite, prix: l.prix, actif: l.actif };
    this.erreurSupplement.set(null);
    this.info.set(null);
    this.formSupplement.set(true);
  }

  protected async enregistrerSupplement(): Promise<void> {
    if (this.envoi()) return;
    this.envoi.set(true);
    this.erreurSupplement.set(null);
    const courant = this.supplement();
    const corps = {
      ...this.s,
      code: this.s.code.trim().toUpperCase(),
      nom: this.s.nom.trim(),
      unite: this.s.unite.trim(),
      description: courant?.description ?? null,
      version: courant?.version ?? null,
    };
    try {
      const l = courant
        ? await this.api.put<SupplementLigne>(`${URL_SUPPLEMENTS}/${courant.id}`, corps)
        : await this.api.post<SupplementLigne>(URL_SUPPLEMENTS, corps);
      this.info.set(courant ? 'Supplément enregistré.' : 'Supplément créé.');
      await this.charger();
      this.ouvrirSupplement(this.supplements().find((x) => x.id === l.id) ?? l);
    } catch (e) {
      const lue = lireErreur(e);
      this.erreurSupplement.set(lue.message);
      if (lue.code === 'MODIFICATION_CONCURRENTE') await this.charger();
    } finally {
      this.envoi.set(false);
    }
  }

  protected async supprimerSupplement(): Promise<void> {
    const l = this.supplement();
    if (!l || !confirm(`Supprimer définitivement le supplément « ${l.nom} » ?`)) return;
    try {
      await this.api.supprimer(`${URL_SUPPLEMENTS}/${l.id}`);
      this.formSupplement.set(false);
      this.supplement.set(null);
      this.info.set('Supplément supprimé.');
      await this.charger();
    } catch (e) {
      this.erreurSupplement.set(lireErreur(e).message);
    }
  }
}

function videPrestation(): FormPrestation {
  return { code: '', nom: '', inclus: '', prix: 0, dureeCreneaux: 1, garantieMois: 12, actif: true, puissanceMin: '', puissanceMax: '' };
}

function videSupplement(): FormSupplement {
  return { code: '', nom: '', unite: 'unité', prix: 0, actif: true };
}

/** « 2.5 » → « 2,5 » ; null → vide. */
export function versSaisie(valeur: number | null | undefined): string {
  return valeur === null || valeur === undefined ? '' : String(valeur).replace('.', ',');
}

/** « 2,5 » → 2.5 ; vide → null (le serveur valide le reste). */
export function depuisSaisie(saisie: string): number | null {
  const texte = (saisie ?? '').trim().replace(',', '.');
  return texte === '' ? null : Number(texte);
}
