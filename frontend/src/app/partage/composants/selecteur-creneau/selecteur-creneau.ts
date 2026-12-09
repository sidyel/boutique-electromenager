import { ChangeDetectionStrategy, Component, computed, input, output, signal } from '@angular/core';

import {
  ChoixCreneau,
  Creneau,
  JourCreneaux,
  libelleCreneau,
  libelleDate,
} from '../../../noyau/rendez-vous/modeles-rendez-vous';

const JOURS_AFFICHES = 5;

/**
 * Choix d'une demi-journée d'intervention : une ligne par jour proposé, les premiers jours d'abord. Un créneau plein
 * reste visible, marqué « Complet » et inactif.
 */
@Component({
  selector: 'bi-selecteur-creneau',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (jours().length === 0) {
      <p class="vide">Aucune date n’est proposée en ligne pour le moment : nous fixerons le rendez-vous avec vous par téléphone.</p>
    } @else {
      <ul class="jours">
        @for (jour of visibles(); track jour.date) {
          <li class="jour" role="group" [attr.aria-label]="date(jour.date)">
            <span class="jour__date">{{ date(jour.date) }}</span>
            <span class="jour__creneaux">
              @for (c of jour.creneaux; track c.creneau) {
                <button type="button" class="creneau" [class.creneau--choisi]="estChoisi(jour.date, c.creneau)"
                  [attr.aria-pressed]="estChoisi(jour.date, c.creneau)" [disabled]="!c.disponible"
                  (click)="choisir.emit({ date: jour.date, creneau: c.creneau })">
                  <span>{{ libelle(c.creneau) }}</span>
                  @if (!c.disponible) { <span class="creneau__complet">Complet</span> }
                  @if (c.mention) { <span class="creneau__mention">{{ c.mention }}</span> }
                </button>
              }
            </span>
          </li>
        }
      </ul>
      @if (jours().length > visibles().length) {
        <button type="button" class="plus" (click)="nombre.set(nombre() + 10)">Voir d’autres dates</button>
      }
    }
  `,
  styles: `
    :host { display: block; }
    .vide { margin: 0; color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); }
    .jours { list-style: none; margin: 0; padding: 0; display: grid; gap: var(--espace-3); }
    .jour { display: grid; gap: var(--espace-2); }
    .jour__date { font-weight: 600; font-size: var(--taille-sm); }
    .jour__date::first-letter { text-transform: uppercase; }
    .jour__creneaux { display: grid; gap: var(--espace-2); grid-template-columns: repeat(auto-fit, minmax(9rem, 1fr)); }
    .creneau {
      display: grid;
      align-content: center;
      min-height: var(--cible-tactile);
      padding: var(--espace-2);
      font: inherit;
      font-size: var(--taille-sm);
      color: var(--couleur-texte);
      background: var(--couleur-surface);
      border: var(--epaisseur-bordure) solid var(--couleur-bordure-champ);
      border-radius: var(--rayon-2);
      cursor: pointer;
    }
    .creneau--choisi { background: var(--couleur-accent); border-color: var(--couleur-accent); color: var(--couleur-texte-inverse); font-weight: 600; }
    .creneau:disabled { cursor: not-allowed; color: var(--couleur-texte-secondaire); background: var(--couleur-surface-alt); }
    .creneau:focus-visible, .plus:focus-visible { outline: none; box-shadow: var(--anneau-focus); }
    .creneau__complet { font-size: var(--taille-xs); text-transform: uppercase; }
    .creneau__mention { font-size: var(--taille-xs); }
    .plus {
      min-height: var(--cible-tactile);
      margin-block-start: var(--espace-2);
      padding: 0;
      font: inherit;
      color: var(--couleur-accent);
      text-decoration: underline;
      background: none;
      border: 0;
      cursor: pointer;
    }
  `,
})
export class SelecteurCreneau {
  readonly jours = input.required<JourCreneaux[]>();
  readonly duree = input(1);
  readonly valeur = input<ChoixCreneau | null>(null);
  readonly choisir = output<ChoixCreneau>();

  protected readonly nombre = signal(JOURS_AFFICHES);
  /** Les premiers jours, et toujours celui qui est choisi. */
  protected readonly visibles = computed(() => {
    const choisi = this.jours().findIndex((j) => j.date === this.valeur()?.date);
    return this.jours().slice(0, Math.max(this.nombre(), choisi + 1));
  });

  protected readonly date = libelleDate;

  protected libelle(creneau: Creneau): string {
    return libelleCreneau(creneau, this.duree());
  }

  protected estChoisi(date: string, creneau: Creneau): boolean {
    const v = this.valeur();
    return v?.date === date && v.creneau === creneau;
  }
}
