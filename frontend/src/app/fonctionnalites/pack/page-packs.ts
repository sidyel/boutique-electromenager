import { ChangeDetectionStrategy, Component, effect, inject } from '@angular/core';
import { RouterLink } from '@angular/router';

import { PackResume } from '../../noyau/api/modeles';
import { chargementMemorise } from '../../noyau/donnees/chargement-memorise';
import { ParametresSiteService } from '../../noyau/donnees/parametres-site.service';
import { filAriane } from '../../noyau/seo/donnees-structurees';
import { SeoService } from '../../noyau/seo/seo.service';
import { CartePack } from '../../partage/composants/carte-pack/carte-pack';
import { FilAriane } from '../../partage/composants/fil-ariane/fil-ariane';

/** Liste des packs en vente, `/packs`. Sans aucun pack : page non indexée. */
@Component({
  selector: 'bi-page-packs',
  imports: [CartePack, FilAriane, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="conteneur page">
      <bi-fil-ariane [etapes]="[{ nom: 'Packs' }]" />
      <header class="entete">
        <h1 class="entete__titre">Packs électroménager et climatisation</h1>
        <p class="entete__description">
          Plusieurs appareils, et souvent leur installation par nos techniciens, à un prix fixe.
        </p>
      </header>

      @if (packs.valeur(); as liste) {
        @if (liste.length) {
          <ul class="grille" role="list">
            @for (pack of liste; track pack.id; let premier = $first) {
              <li><bi-carte-pack [pack]="pack" [prioritaire]="premier" /></li>
            }
          </ul>
        } @else {
          <p>Aucun pack n'est proposé pour le moment. <a routerLink="/">Voir tous les produits</a></p>
        }
      }
    </div>
  `,
  styles: `
    @use 'page-liste';

    .grille {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(100%, 17rem), 1fr));
      gap: var(--espace-3);
      margin: 0;
      padding: 0;
      list-style: none;
    }
  `,
})
export class PagePacks {
  private readonly site = inject(ParametresSiteService);
  protected readonly packs = chargementMemorise<PackResume[]>(() => '/api/packs');

  constructor() {
    const seo = inject(SeoService);
    effect(() => {
      const liste = this.packs.valeur();
      seo.definirPage({
        titre: 'Packs électroménager et climatisation',
        description: `Packs ${this.site.nomSite()} : appareils et installation à prix fixe en FCFA, livraison à Dakar et en région.`,
        canonique: '/packs',
        indexable: liste === undefined || liste.length > 0,
        donneesStructurees: (url) => [filAriane([{ nom: 'Packs' }], url)],
      });
    });
  }
}
