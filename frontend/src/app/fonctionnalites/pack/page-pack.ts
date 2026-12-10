import { NgOptimizedImage } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  afterRenderEffect,
  computed,
  effect,
  inject,
  signal,
  untracked,
} from '@angular/core';
import { RouterLink } from '@angular/router';

import { PackFiche } from '../../noyau/api/modeles';
import { chargementMemorise } from '../../noyau/donnees/chargement-memorise';
import { ParametresSiteService, lienWhatsApp } from '../../noyau/donnees/parametres-site.service';
import { articlePack } from '../../noyau/panier/articles-suivis';
import { PanierService } from '../../noyau/panier/panier.service';
import { filAriane, pack as packLd } from '../../noyau/seo/donnees-structurees';
import { reponseDefinitive } from '../../noyau/seo/reponse-definitive';
import { SeoService } from '../../noyau/seo/seo.service';
import { SuiviService } from '../../noyau/suivi/suivi.service';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { FilAriane } from '../../partage/composants/fil-ariane/fil-ariane';
import { Icone } from '../../partage/composants/icone/icone';
import { Squelette } from '../../partage/composants/squelette/squelette';
import { PrixFcfaPipe, formaterPrixFcfa } from '../../partage/pipes/prix-fcfa.pipe';
import { PageIntrouvable } from '../erreurs/page-introuvable/page-introuvable';
import { parametreChemin } from '../liste-produits/parametres-route';

/**
 * Fiche d'un pack `/pack/:slug`, rendue côté serveur : photos, composition détaillée, prix fixe, économie réelle et
 * ajout au panier. Pack inconnu, désactivé ou hors de ses dates : vraie 404 ; ancien slug : 301.
 */
@Component({
  selector: 'bi-page-pack',
  imports: [Bouton, FilAriane, Icone, NgOptimizedImage, PageIntrouvable, PrixFcfaPipe, RouterLink, Squelette],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './page-pack.html',
  styleUrl: './page-pack.scss',
})
export class PagePack {
  private readonly suivi = inject(SuiviService);
  protected readonly panier = inject(PanierService);
  private readonly site = inject(ParametresSiteService);

  protected readonly slug = parametreChemin('slug');
  private readonly charge = chargementMemorise<PackFiche>(() => `/api/packs/${this.slug()}`);

  private readonly definitive = reponseDefinitive(() =>
    !this.charge.chargement() && this.charge.statutErreur() === 404 ? `/pack/${this.slug()}` : null,
  );
  protected readonly introuvable = this.definitive.introuvable;

  protected readonly fiche = computed(() => {
    const fiche = this.charge.valeur();
    return fiche?.slug === this.slug() ? fiche : undefined;
  });

  /** Photo affichée en grand. */
  protected readonly rang = signal(0);
  protected readonly image = computed(() => this.fiche()?.images[this.rang()] ?? this.fiche()?.images[0]);

  protected readonly paragraphes = computed(() =>
    (this.fiche()?.description ?? '')
      .split(/\n+/)
      .map((p) => p.trim())
      .filter(Boolean),
  );

  protected readonly lienWhatsApp = computed(() => {
    const fiche = this.fiche();
    return fiche
      ? lienWhatsApp(this.site.parametres()?.whatsapp, `Bonjour, j'ai une question sur le ${fiche.nom} (${fiche.sku}).`)
      : null;
  });

  constructor() {
    const seo = inject(SeoService);
    effect(() => {
      const fiche = this.fiche();
      if (!fiche) return;
      const ariane = [{ nom: 'Packs', lien: '/packs' }, { nom: fiche.nom }];
      seo.definirPage({
        titre: fiche.metaTitre?.trim() || fiche.nom,
        description:
          fiche.metaDescription?.trim() ||
          fiche.descriptionCourte?.trim() ||
          `${fiche.nom} à ${formaterPrixFcfa(fiche.prix)} : ${fiche.composition.map((e) => e.nom).join(', ')}.`,
        canonique: `/pack/${fiche.slug}`,
        type: 'product',
        image: fiche.images[0]?.url ?? null,
        prix: fiche.prix,
        donneesStructurees: (url) => [packLd(fiche, url), filAriane(ariane, url)],
      });
    });

    // Navigateur uniquement : view_item une fois par pack affiché
    let dernier: number | null = null;
    afterRenderEffect(() => {
      const fiche = this.fiche();
      if (!fiche || fiche.id === dernier) return;
      dernier = fiche.id;
      untracked(() => this.suivi.voirArticle(articlePack(fiche, fiche.prix, 1)));
    });

    effect(() => {
      this.slug();
      untracked(() => this.rang.set(0));
    });
  }

  protected ajouter(): void {
    const fiche = this.fiche();
    if (fiche) void this.panier.ajouterPack(fiche.id);
  }

  protected contacter(): void {
    this.suivi.contactWhatsApp('fiche-produit', this.fiche()?.sku);
  }
}
