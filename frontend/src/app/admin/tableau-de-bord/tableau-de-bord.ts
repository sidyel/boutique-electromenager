import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { RouterLink } from '@angular/router';

import { SeoService } from '../../noyau/seo/seo.service';

/**
 * Coquille du tableau de bord d'administration (contenu en phase 6).
 */
@Component({
  selector: 'bi-tableau-de-bord',
  imports: [RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="conteneur tableau-de-bord">
      <h1>Administration</h1>
      <p><a routerLink="/admin/commandes/a-confirmer">Commandes à confirmer</a> · <a routerLink="/admin/commandes">Toutes les commandes</a></p>
    </section>
  `,
  styles: `
    .tableau-de-bord {
      padding-block: var(--espace-8);
    }
  `,
})
export class TableauDeBord {
  constructor() {
    inject(SeoService).definirPage({ titre: 'Administration', indexable: false });
  }
}
