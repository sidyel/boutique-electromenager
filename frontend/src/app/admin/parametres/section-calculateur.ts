import { ChangeDetectionStrategy, Component, OnInit, inject, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { ReglagesCalculateur } from '../../fonctionnalites/calculateur/calcul-puissance';
import { lireErreur } from '../../noyau/auth/erreurs-api';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { ApiAdminService } from '../noyau/api-admin.service';

const URL = '/api/admin/parametres/calculateur';

interface ReglagesAdmin {
  version: number;
  reglages: ReglagesCalculateur;
  parDefaut: ReglagesCalculateur;
  personnalise: boolean;
}

type Coefficient = Exclude<keyof ReglagesCalculateur, 'puissances' | 'articleGuide'>;

/** Coefficients du calculateur « Quelle puissance de climatiseur ? » (ADR 0015). */
@Component({
  selector: 'bi-section-calculateur',
  imports: [FormsModule, Bouton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .grille { display: grid; grid-template-columns: repeat(auto-fit, minmax(13rem, 1fr)); gap: var(--espace-3); align-items: end; }
    .palier { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr) auto; gap: var(--espace-2); align-items: end; }
    .avis { margin: 0; padding: var(--espace-3); background: var(--couleur-fond); border-left: 3px solid var(--couleur-promo); }
  `,
  template: `
    <form class="adm-carte adm-formulaire" (ngSubmit)="enregistrer()" aria-labelledby="titre-calculateur">
      <h2 id="titre-calculateur">Calculateur de puissance</h2>
      <p class="avis"><strong>À valider par un technicien.</strong> Ces valeurs décident de la puissance conseillée aux clients.
        BTU = surface × hauteur × BTU par m³ × ensoleillement × usage (× toiture) + personnes en plus.</p>
      @if (f(); as f) {
        <div class="grille">
          @for (c of champs; track c.cle) {
            <label class="adm-etiquette">{{ c.libelle }}
              <input class="adm-saisie" type="number" inputmode="decimal" step="any" required [name]="c.cle" [(ngModel)]="f[c.cle]" />
            </label>
          }
        </div>
        <h3>Puissances proposées</h3>
        @for (p of f.puissances; track $index) {
          <div class="palier">
            <label class="adm-etiquette">CV
              <input class="adm-saisie" [name]="'cv' + $index" inputmode="decimal" required [(ngModel)]="p.cv" />
            </label>
            <label class="adm-etiquette">BTU
              <input class="adm-saisie" type="number" inputmode="numeric" required [name]="'btu' + $index" [(ngModel)]="p.btu" />
            </label>
            <button biBouton type="button" variante="fantome" (click)="retirer($index)" [attr.aria-label]="'Retirer ' + p.cv + ' CV'">Retirer</button>
          </div>
        }
        <div class="adm-actions"><button biBouton type="button" variante="fantome" (click)="ajouter()">Ajouter une puissance</button></div>
        <small>La valeur en CV s'écrit comme dans la caractéristique « Puissance » des climatiseurs (« 1,5 »).</small>
        <label class="adm-etiquette">Article affiché sous le calculateur
          <input class="adm-saisie" name="article" autocapitalize="none" [(ngModel)]="f.articleGuide" />
          <small>Fin de l'adresse d'un article publié (après /blog/). Vide : aucun guide.</small>
        </label>
      }
      @if (info()) { <p class="adm-info" role="status">{{ info() }}</p> }
      @if (erreur()) { <p class="adm-erreur" role="alert">{{ erreur() }}</p> }
      <div class="adm-actions">
        <button biBouton type="submit" variante="principal" [chargement]="envoi()">Enregistrer le calculateur</button>
        <button biBouton type="button" variante="fantome" (click)="reprendreDefaut()">Reprendre les valeurs par défaut</button>
      </div>
    </form>
  `,
})
export class SectionCalculateur implements OnInit {
  private readonly api = inject(ApiAdminService);

  /** La version des paramètres a changé : la page les recharge. */
  readonly rechargement = output<void>();

  protected readonly erreur = signal<string | null>(null);
  protected readonly info = signal<string | null>(null);
  protected readonly envoi = signal(false);
  protected readonly f = signal<ReglagesCalculateur | null>(null);
  private donnees: ReglagesAdmin | null = null;

  protected readonly champs: { cle: Coefficient; libelle: string }[] = [
    { cle: 'btuParM3', libelle: 'BTU par m³' },
    { cle: 'expositionFaible', libelle: 'Peu de soleil (×)' },
    { cle: 'expositionMoyenne', libelle: 'Soleil moyen (×)' },
    { cle: 'expositionForte', libelle: 'Plein soleil (×)' },
    { cle: 'usageChambre', libelle: 'Chambre (×)' },
    { cle: 'usageSalonBureau', libelle: 'Salon et bureau (×)' },
    { cle: 'usageCommerce', libelle: 'Commerce (×)' },
    { cle: 'toiture', libelle: 'Sous toiture ou dernier étage (×)' },
    { cle: 'personnesIncluses', libelle: 'Personnes déjà comptées' },
    { cle: 'btuParPersonne', libelle: 'BTU par personne en plus' },
    { cle: 'tolerancePourcent', libelle: 'Tolérance au-dessus du palier (%)' },
  ];

  async ngOnInit(): Promise<void> {
    try {
      this.recevoir(await this.api.get<ReglagesAdmin>(URL));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  private recevoir(d: ReglagesAdmin): void {
    this.donnees = d;
    this.f.set(structuredClone(d.reglages));
  }

  protected ajouter(): void {
    this.f.update((f) => f && { ...f, puissances: [...f.puissances, { cv: '', btu: 0 }] });
  }

  protected retirer(index: number): void {
    this.f.update((f) => f && { ...f, puissances: f.puissances.filter((_, i) => i !== index) });
  }

  protected reprendreDefaut(): void {
    if (!this.donnees) return;
    this.f.set(structuredClone(this.donnees.parDefaut));
    this.info.set('Valeurs par défaut reprises : enregistrez pour les appliquer.');
  }

  protected async enregistrer(): Promise<void> {
    const f = this.f();
    if (!f || !this.donnees || this.envoi()) return;
    this.envoi.set(true);
    this.erreur.set(null);
    this.info.set(null);
    try {
      this.recevoir(await this.api.put<ReglagesAdmin>(`${URL}?version=${this.donnees.version}`, f));
      this.info.set('Calculateur enregistré.');
      this.rechargement.emit();
    } catch (e) {
      const lue = lireErreur(e);
      this.erreur.set(lue.message);
      if (lue.code === 'MODIFICATION_CONCURRENTE') await this.ngOnInit();
    } finally {
      this.envoi.set(false);
    }
  }
}
