import { ChangeDetectionStrategy, Component, computed, effect, inject } from '@angular/core';

import { chargementMemorise } from '../../noyau/donnees/chargement-memorise';
import { filAriane } from '../../noyau/seo/donnees-structurees';
import { reponseDefinitive } from '../../noyau/seo/reponse-definitive';
import { SeoService } from '../../noyau/seo/seo.service';
import { FilAriane } from '../../partage/composants/fil-ariane/fil-ariane';
import { Squelette } from '../../partage/composants/squelette/squelette';
import { PageIntrouvable } from '../erreurs/page-introuvable/page-introuvable';
import { parametreChemin } from '../liste-produits/parametres-route';
import { PageContenu } from './modeles-contenu-public';

/**
 * Page de contenu fixe `/:slug` (CGV, mentions légales, livraison, à propos…), rendue côté serveur. Une page en brouillon ou
 * inconnue répond une vraie 404 ; un ancien slug répond 301 vers le nouveau. Le HTML vient du serveur, déjà nettoyé.
 */
@Component({
  selector: 'bi-page-contenu',
  imports: [FilAriane, PageIntrouvable, Squelette],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: './texte-riche.scss',
  template: `
    @if (introuvable()) {
      <bi-page-introuvable />
    } @else {
      <div class="conteneur contenu-page">
        @if (courante(); as p) {
          <bi-fil-ariane [etapes]="[{ nom: p.titre }]" />
          <article>
            <h1 class="contenu-page__titre">{{ p.titre }}</h1>
            <div class="texte-riche" [innerHTML]="p.contenu"></div>
          </article>
        } @else {
          <div aria-hidden="true">
            <bi-squelette largeur="14rem" hauteur="2rem" />
            <bi-squelette largeur="100%" hauteur="12rem" />
          </div>
        }
      </div>
    }
  `,
})
export class PageContenuPublique {
  private readonly slug = parametreChemin('slug');
  private readonly page = chargementMemorise<PageContenu>(() => `/api/pages/${encodeURIComponent(this.slug())}`);

  private readonly definitive = reponseDefinitive(() =>
    !this.page.chargement() && this.page.statutErreur() === 404 ? `/${this.slug()}` : null,
  );
  protected readonly introuvable = computed(() => this.definitive.introuvable());
  protected readonly courante = computed(() => {
    const p = this.page.valeur();
    return p?.slug === this.slug() ? p : undefined;
  });

  constructor() {
    const seo = inject(SeoService);
    effect(() => {
      const p = this.courante();
      if (!p) return;
      seo.definirPage({
        titre: p.metaTitre?.trim() || p.titre,
        description: p.metaDescription?.trim() || undefined,
        canonique: `/${p.slug}`,
        donneesStructurees: (url) => [filAriane([{ nom: p.titre }], url)],
      });
    });
  }
}
