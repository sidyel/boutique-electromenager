import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';

import { PackResume } from '../../../noyau/api/modeles';
import { chargementMemorise } from '../../../noyau/donnees/chargement-memorise';
import { CartePack } from './carte-pack';

/**
 * Packs liés à un rayon ou à une recherche, au-dessus de la liste des produits. Rien n'est affiché s'il n'y en a
 * aucun.
 */
@Component({
  selector: 'bi-bloc-packs',
  imports: [CartePack],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (packs().length) {
      <section class="bloc" aria-labelledby="titre-bloc-packs">
        <h2 class="titre" id="titre-bloc-packs">Packs</h2>
        <ul class="grille" role="list">
          @for (pack of packs(); track pack.id) {
            <li><bi-carte-pack [pack]="pack" [compacte]="true" /></li>
          }
        </ul>
      </section>
    }
  `,
  styles: `
    .bloc {
      margin-block-end: var(--espace-6);
    }
    .titre {
      margin: 0 0 var(--espace-3);
      font-size: var(--taille-xl);
    }
    .grille {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(100%, 16rem), 1fr));
      gap: var(--espace-3);
      margin: 0;
      padding: 0;
      list-style: none;
    }
  `,
})
export class BlocPacks {
  /** `{ categorie: slug }` ou `{ q: terme }` ; null : rien à chercher. */
  // Facultative : chargementMemorise lit l’adresse dès la construction, avant que l’entrée soit posée
  readonly filtre = input<{ categorie?: string; q?: string } | null>(null);

  private readonly resultat = chargementMemorise<PackResume[]>(() => {
    const filtre = this.filtre();
    if (!filtre) return null;
    const [cle, valeur] = Object.entries(filtre)[0];
    return `/api/packs?${cle}=${encodeURIComponent(valeur)}`;
  });

  protected readonly packs = computed(() => (this.filtre() ? (this.resultat.valeur() ?? []) : []));
}
