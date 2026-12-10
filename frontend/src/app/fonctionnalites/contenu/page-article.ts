import { DatePipe, NgOptimizedImage } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, effect, inject } from '@angular/core';
import { RouterLink } from '@angular/router';

import { chargementMemorise } from '../../noyau/donnees/chargement-memorise';
import { article, filAriane } from '../../noyau/seo/donnees-structurees';
import { reponseDefinitive } from '../../noyau/seo/reponse-definitive';
import { SeoService } from '../../noyau/seo/seo.service';
import { FilAriane } from '../../partage/composants/fil-ariane/fil-ariane';
import { Squelette } from '../../partage/composants/squelette/squelette';
import { PageIntrouvable } from '../erreurs/page-introuvable/page-introuvable';
import { parametreChemin } from '../liste-produits/parametres-route';
import { ArticlePublic } from './modeles-contenu-public';

/**
 * Article de blog `/blog/:slug`, rendu côté serveur : image de couverture, contenu, maillage interne (catégorie et produits
 * liés), données structurées `Article`. Brouillon ou inconnu : vraie 404 ; ancien slug : 301.
 */
@Component({
  selector: 'bi-page-article',
  imports: [DatePipe, FilAriane, NgOptimizedImage, PageIntrouvable, RouterLink, Squelette],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: './texte-riche.scss',
  styles: `
    .meta { margin-block: 0 var(--espace-4); color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); }
    .couverture { position: relative; width: 100%; max-width: 48rem; aspect-ratio: 16 / 9; margin-block-end: var(--espace-4); overflow: hidden; background: var(--couleur-fond); border-radius: var(--rayon-sm); }
    .couverture img { width: 100%; height: 100%; object-fit: cover; }
    .extrait { max-width: 70ch; margin-block: 0 var(--espace-4); font-size: 1.125rem; color: var(--couleur-texte-secondaire); }
    .liens { max-width: 70ch; margin-block-start: var(--espace-8); padding-block-start: var(--espace-4); border-block-start: 1px solid var(--couleur-bordure); }
    .liens h2 { margin-block: 0 var(--espace-2); font-family: var(--police-titre); font-size: 1.125rem; }
    .liens ul { margin: 0; padding: 0; list-style: none; display: flex; flex-wrap: wrap; gap: var(--espace-2); }
    .liens a { display: inline-flex; align-items: center; min-height: 2.75rem; padding-inline: var(--espace-3); color: var(--couleur-accent); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); text-decoration: none; }
  `,
  template: `
    @if (introuvable()) {
      <bi-page-introuvable />
    } @else {
      <div class="conteneur contenu-page">
        @if (courant(); as a) {
          <bi-fil-ariane [etapes]="[{ nom: 'Blog' }, { nom: a.titre }]" />
          <article>
            <h1 class="contenu-page__titre">{{ a.titre }}</h1>
            <p class="meta">
              {{ a.nomAuteur }}@if (a.datePublication) { · <time [attr.datetime]="a.datePublication">{{ a.datePublication | date: 'd MMMM y' : undefined : 'fr' }}</time> }
            </p>
            @if (a.imageCouverture) {
              <div class="couverture"><img [ngSrc]="a.imageCouverture" fill priority [alt]="'Illustration : ' + a.titre" /></div>
            }
            @if (a.extrait) { <p class="extrait">{{ a.extrait }}</p> }
            @if (a.contenu) { <div class="texte-riche" [innerHTML]="a.contenu"></div> }
          </article>
          @if (a.categorie || a.produits.length) {
            <aside class="liens" aria-label="Pour aller plus loin">
              <h2>Pour aller plus loin</h2>
              <ul>
                @if (a.categorie; as c) { <li><a [routerLink]="['/categorie', c.slug]">Tous nos {{ c.nom }}</a></li> }
                @for (p of a.produits; track p.slug) { <li><a [routerLink]="['/produit', p.slug]">{{ p.nom }}</a></li> }
              </ul>
            </aside>
          }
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
export class PageArticle {
  private readonly slug = parametreChemin('slug');
  private readonly donnees = chargementMemorise<ArticlePublic>(() => `/api/articles/${encodeURIComponent(this.slug())}`);

  private readonly definitive = reponseDefinitive(() =>
    !this.donnees.chargement() && this.donnees.statutErreur() === 404 ? `/blog/${this.slug()}` : null,
  );
  protected readonly introuvable = computed(() => this.definitive.introuvable());
  protected readonly courant = computed(() => {
    const a = this.donnees.valeur();
    return a?.slug === this.slug() ? a : undefined;
  });

  constructor() {
    const seo = inject(SeoService);
    effect(() => {
      const a = this.courant();
      if (!a) return;
      seo.definirPage({
        titre: a.metaTitre?.trim() || a.titre,
        description: a.metaDescription?.trim() || a.extrait?.trim() || undefined,
        canonique: a.canonique ?? `/blog/${a.slug}`,
        image: a.imageCouverture,
        type: 'article',
        donneesStructurees: (url) => [
          filAriane([{ nom: 'Blog' }, { nom: a.titre }], url),
          article(
            { titre: a.titre, extrait: a.extrait, slug: a.slug, image: a.imageCouverture, auteur: a.nomAuteur, datePublication: a.datePublication, dateModification: a.dateModification },
            url,
          ),
        ],
      });
    });
  }
}
