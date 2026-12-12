import { ChangeDetectionStrategy, Component, computed, effect, inject } from '@angular/core';
import { RouterLink } from '@angular/router';

import { chargementMemorise } from '../../noyau/donnees/chargement-memorise';
import { ParametresSiteService, lienWhatsApp } from '../../noyau/donnees/parametres-site.service';
import { PageInstallationDonnees } from '../../noyau/installation/modeles-installation';
import { entrepriseLocale, filAriane, pageQuestions, serviceInstallation } from '../../noyau/seo/donnees-structurees';
import { reponseDefinitive } from '../../noyau/seo/reponse-definitive';
import { SeoService } from '../../noyau/seo/seo.service';
import { FilAriane } from '../../partage/composants/fil-ariane/fil-ariane';
import { formaterPrixFcfa } from '../../partage/pipes/prix-fcfa.pipe';
import { PageIntrouvable } from '../erreurs/page-introuvable/page-introuvable';
import { parametreChemin } from '../liste-produits/parametres-route';
import { questionsInstallation } from './questions-installation';

/**
 * « Installation de {service} à {zone} » : `/installation/:service/:zone`, rendue côté serveur. Le contenu vient des
 * réglages du service et de la zone (prix, durée, garantie, délai, déplacement, quartiers) ; service ou zone inconnus,
 * ou zone où l'installation n'est plus proposée : vraie 404.
 */
@Component({
  selector: 'bi-page-installation-zone',
  imports: [FilAriane, PageIntrouvable, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (introuvable()) {
      <bi-page-introuvable />
    } @else if (page(); as d) {
      <div class="conteneur page">
        <bi-fil-ariane [etapes]="[{ nom: 'Installation', lien: '/installation' }, { nom: d.service.nom + ' à ' + d.zone.nom }]" />
        <header class="entete">
          <h1 class="entete__titre">{{ d.service.nom }} à {{ d.zone.nom }}</h1>
          <p class="entete__description">
            {{ prix(d.service.prix) }} pour la prestation@if (d.zone.deplacement > 0) { , plus {{ prix(d.zone.deplacement) }} de déplacement }
            — garantie d’installation de {{ d.service.garantieMois }} mois.
          </p>
        </header>

        <section aria-labelledby="t-service">
          <h2 id="t-service">Ce que comprend le service</h2>
          @if (d.service.description) { <p>{{ d.service.description }}</p> }
          @if (d.service.inclus) { <p>Inclus : {{ d.service.inclus }}.</p> }
          <p>Durée prévue : {{ d.service.dureeCreneaux >= 2 ? 'une journée entière' : 'une demi-journée' }}.</p>
        </section>

        <section aria-labelledby="t-zone">
          <h2 id="t-zone">Intervention à {{ d.zone.nom }}</h2>
          <p>
            Livraison de l’appareil sous {{ d.zone.delaiLivraisonJours }} jour{{ d.zone.delaiLivraisonJours > 1 ? 's' : '' }} ouvré{{ d.zone.delaiLivraisonJours > 1 ? 's' : '' }},
            installation @if (d.zone.delaiInstallationJours > 0) { au plus tôt {{ d.zone.delaiInstallationJours }} jour{{ d.zone.delaiInstallationJours > 1 ? 's' : '' }} après la commande } @else { dès la livraison }.
          </p>
          @if (d.zone.quartiers.length) { <p>Quartiers et villes couverts : {{ d.zone.quartiers.join(', ') }}.</p> }
        </section>

        <section aria-labelledby="t-faq">
          <h2 id="t-faq">Questions fréquentes</h2>
          @for (q of questions(); track q.question) {
            <h3>{{ q.question }}</h3>
            <p>{{ q.reponse }}</p>
          }
        </section>

        <p class="actions">
          <a class="lien-action" routerLink="/">Choisir mon appareil et ajouter l’installation</a>
          @if (whatsapp(); as lien) { <a class="lien-action" [href]="lien" rel="noopener">Poser une question sur WhatsApp</a> }
        </p>

        @if (d.autresZones.length) {
          <nav aria-label="Autres zones">
            <h2>{{ d.service.nom }} dans d’autres zones</h2>
            <ul class="liens" role="list">
              @for (z of d.autresZones; track z.slug) { <li><a [routerLink]="['/installation', d.service.slug, z.slug]">{{ z.nom }}</a></li> }
            </ul>
          </nav>
        }
        @if (d.autresServices.length) {
          <nav aria-label="Autres services">
            <h2>Autres installations à {{ d.zone.nom }}</h2>
            <ul class="liens" role="list">
              @for (s of d.autresServices; track s.slug) { <li><a [routerLink]="['/installation', s.slug, d.zone.slug]">{{ s.nom }}</a></li> }
            </ul>
          </nav>
        }
      </div>
    }
  `,
  styles: `
    @use 'page-liste';

    section, nav { margin-block: var(--espace-5); }
    .actions { display: flex; flex-wrap: wrap; gap: var(--espace-3); }
    .lien-action, .liens a { display: inline-block; padding: var(--espace-2) 0; min-height: 2.75rem; }
    .liens { list-style: none; margin: 0; padding: 0; display: flex; flex-wrap: wrap; gap: var(--espace-1) var(--espace-4); }
  `,
})
export class PageInstallationZone {
  private readonly site = inject(ParametresSiteService);
  protected readonly service = parametreChemin('service');
  protected readonly zone = parametreChemin('zone');
  private readonly charge = chargementMemorise<PageInstallationDonnees>(() => `/api/installation/${this.service()}/${this.zone()}`);

  private readonly definitive = reponseDefinitive(() =>
    !this.charge.chargement() && this.charge.statutErreur() === 404 ? `/installation/${this.service()}/${this.zone()}` : null,
  );
  protected readonly introuvable = this.definitive.introuvable;
  protected readonly prix = formaterPrixFcfa;

  protected readonly page = computed(() => {
    const d = this.charge.valeur();
    return d && d.service.slug === this.service() && d.zone.slug === this.zone() ? d : undefined;
  });
  protected readonly questions = computed(() => {
    const d = this.page();
    return d ? questionsInstallation(d) : [];
  });
  protected readonly whatsapp = computed(() => {
    const d = this.page();
    return d
      ? lienWhatsApp(this.site.parametres()?.whatsapp, `Bonjour, j'ai une question sur : ${d.service.nom} à ${d.zone.nom}.`)
      : null;
  });

  constructor() {
    const seo = inject(SeoService);
    effect(() => {
      const d = this.page();
      if (!d) return;
      const chemin = `/installation/${d.service.slug}/${d.zone.slug}`;
      const titre = `${d.service.nom} à ${d.zone.nom}`;
      seo.definirPage({
        titre,
        description:
          `${titre} : ${formaterPrixFcfa(d.service.prix)}` +
          (d.zone.deplacement > 0 ? ` + ${formaterPrixFcfa(d.zone.deplacement)} de déplacement` : ', déplacement inclus') +
          `, intervention ${d.zone.delaiInstallationJours > 0 ? `sous ${d.zone.delaiInstallationJours} jours` : 'dès la livraison'}, garantie ${d.service.garantieMois} mois.`,
        canonique: chemin,
        donneesStructurees: (url) => {
          const parametres = this.site.parametres();
          return [
            filAriane([{ nom: 'Installation', lien: '/installation' }, { nom: titre }], url),
            serviceInstallation(
              { nom: d.service.nom, description: d.service.description || d.service.inclus, prix: d.service.prix },
              d.zone.nom,
              chemin,
              url,
            ),
            parametres ? entrepriseLocale(parametres, this.site.nomSite(), url, [d.zone.nom]) : null,
            // Les questions sont affichées à l'écran avec les mêmes textes (condition de Google pour FAQPage)
            pageQuestions(this.questions()),
          ];
        },
      });
    });
  }
}
