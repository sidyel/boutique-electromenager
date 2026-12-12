import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { RouterLink } from '@angular/router';

import { ParametresSiteService } from '../../noyau/donnees/parametres-site.service';
import { filAriane, pageQuestions } from '../../noyau/seo/donnees-structurees';
import { SeoService } from '../../noyau/seo/seo.service';
import { FilAriane } from '../../partage/composants/fil-ariane/fil-ariane';
import { GROUPES_FAQ, TOUTES_LES_QUESTIONS } from './questions-faq';

/** Questions fréquentes `/faq` : garantie, délais, installation, paiement, devis, après-vente. */
@Component({
  selector: 'bi-page-faq',
  imports: [FilAriane, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="conteneur page">
      <bi-fil-ariane [etapes]="[{ nom: 'Questions fréquentes' }]" />
      <header class="entete">
        <h1 class="entete__titre">Questions fréquentes</h1>
        <p class="entete__description">
          Garantie, livraison, installation, paiement en plusieurs fois, devis, après-vente : les réponses à ce qu’on nous demande le plus.
        </p>
      </header>
      @for (g of groupes; track g.titre) {
        <section [attr.aria-label]="g.titre">
          <h2>{{ g.titre }}</h2>
          @for (q of g.questions; track q.question) {
            <h3>{{ q.question }}</h3>
            <p>{{ q.reponse }}</p>
          }
        </section>
      }
      <p>Une autre question ? Contactez-nous, ou faites une demande après-vente depuis votre compte.</p>
      <ul class="contacts">
        @if (telephone(); as t) {
          <li><a [href]="lienTelephone()">Appeler le {{ t }}</a></li>
        }
        <li><a routerLink="/compte/sav">Demande après-vente (votre compte)</a></li>
      </ul>
    </div>
  `,
  styles: `
    @use 'page-liste';
    section { margin-block: var(--espace-5); }
    h3 { margin-block: var(--espace-4) var(--espace-1); }
    .contacts { margin: 0; padding: 0; list-style: none; }
    .contacts a { display: inline-flex; align-items: center; min-height: var(--cible-tactile); }
  `,
})
export class PageFaq {
  private readonly site = inject(ParametresSiteService);
  protected readonly groupes = GROUPES_FAQ;
  protected readonly telephone = this.site.telephoneAffiche;
  protected readonly lienTelephone = this.site.lienTelephone;

  constructor() {
    inject(SeoService).definirPage({
      titre: 'Questions fréquentes',
      description: `Garantie, délais de livraison, installation, paiement en plusieurs fois, devis et après-vente chez ${this.site.nomSite()}.`,
      canonique: '/faq',
      donneesStructurees: (url) => [filAriane([{ nom: 'Questions fréquentes' }], url), pageQuestions(TOUTES_LES_QUESTIONS)],
    });
  }
}
