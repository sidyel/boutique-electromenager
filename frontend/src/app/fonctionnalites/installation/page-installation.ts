import { ChangeDetectionStrategy, Component, effect, inject } from '@angular/core';
import { RouterLink } from '@angular/router';

import { chargementMemorise } from '../../noyau/donnees/chargement-memorise';
import { ParametresSiteService } from '../../noyau/donnees/parametres-site.service';
import { IndexInstallation } from '../../noyau/installation/modeles-installation';
import { entrepriseLocale, filAriane } from '../../noyau/seo/donnees-structurees';
import { SeoService } from '../../noyau/seo/seo.service';
import { FilAriane } from '../../partage/composants/fil-ariane/fil-ariane';
import { formaterPrixFcfa } from '../../partage/pipes/prix-fcfa.pipe';

/** Rubrique `/installation` : nos services de pose et les zones où nos techniciens interviennent. */
@Component({
  selector: 'bi-page-installation',
  imports: [FilAriane, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="conteneur page">
      <bi-fil-ariane [etapes]="[{ nom: 'Installation' }]" />
      <header class="entete">
        <h1 class="entete__titre">Installation par nos techniciens</h1>
        <p class="entete__description">
          Climatiseurs, réfrigérateurs, congélateurs : nous installons ce que nous vendons, à prix fixe, avec une garantie
          d’installation. Choisissez votre service, puis votre zone.
        </p>
      </header>

      @if (donnees.valeur(); as d) {
        @if (d.services.length && d.zones.length) {
          <ul class="liste" role="list">
            @for (s of d.services; track s.slug) {
              <li class="service">
                <h2>{{ s.nom }}</h2>
                <p>À partir de {{ prix(s.prix) }}</p>
                <ul class="zones" role="list">
                  @for (z of d.zones; track z.slug) {
                    <li><a [routerLink]="['/installation', s.slug, z.slug]">Installation à {{ z.nom }}</a></li>
                  }
                </ul>
              </li>
            }
          </ul>
        } @else {
          <p>L’installation n’est pas encore proposée en ligne. <a routerLink="/demande-de-devis">Demander un devis</a></p>
        }
      }
    </div>
  `,
  styles: `
    @use 'page-liste';

    .liste, .zones { list-style: none; margin: 0; padding: 0; }
    .liste { display: grid; gap: var(--espace-4); }
    .service { border-top: 2px solid var(--couleur-bordure-forte); padding-top: var(--espace-3); }
    .zones { display: flex; flex-wrap: wrap; gap: var(--espace-2) var(--espace-4); }
    .zones a { display: inline-block; padding: var(--espace-2) 0; min-height: 2.75rem; }
  `,
})
export class PageInstallation {
  private readonly site = inject(ParametresSiteService);
  protected readonly donnees = chargementMemorise<IndexInstallation>(() => '/api/installation');
  protected readonly prix = formaterPrixFcfa;

  constructor() {
    const seo = inject(SeoService);
    effect(() => {
      const d = this.donnees.valeur();
      seo.definirPage({
        titre: 'Installation de climatiseurs et d’appareils de froid',
        description: `Installation par les techniciens de ${this.site.nomSite()} : services à prix fixe, zones desservies, délais et garantie d’installation.`,
        canonique: '/installation',
        indexable: d === undefined || (d.services.length > 0 && d.zones.length > 0),
        donneesStructurees: (url) => {
          const parametres = this.site.parametres();
          return [
            filAriane([{ nom: 'Installation' }], url),
            parametres && d ? entrepriseLocale(parametres, this.site.nomSite(), url, d.zones.map((z) => z.nom)) : null,
          ];
        },
      });
    });
  }
}
