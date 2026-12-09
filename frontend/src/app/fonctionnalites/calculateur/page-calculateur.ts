import { ChangeDetectionStrategy, Component, computed, effect, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';

import { chargementMemorise } from '../../noyau/donnees/chargement-memorise';
import { ParametresSiteService } from '../../noyau/donnees/parametres-site.service';
import { filAriane } from '../../noyau/seo/donnees-structurees';
import { SeoService } from '../../noyau/seo/seo.service';
import { FilAriane } from '../../partage/composants/fil-ariane/fil-ariane';
import { ArticlePublic } from '../contenu/modeles-contenu-public';
import { Exposition, ReglagesCalculateur, Usage, calculerPuissance, nombreSaisi } from './calcul-puissance';

const CHEMIN = '/quelle-puissance-climatiseur';
const TITRE = 'Quelle puissance de climatiseur pour ma pièce ?';

/**
 * Calculateur public (cahier électroménager §3.3, ADR 0015) : le résultat se met à jour dans le navigateur à chaque
 * saisie. Sous le calculateur, le guide est un article modifiable dans l'admin, rendu côté serveur.
 */
@Component({
  selector: 'bi-page-calculateur',
  imports: [FilAriane, FormsModule, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrls: ['../contenu/texte-riche.scss', './page-calculateur.scss'],
  templateUrl: './page-calculateur.html',
})
export class PageCalculateur {
  protected readonly site = inject(ParametresSiteService);
  protected readonly titre = TITRE;

  private readonly reglages = chargementMemorise<ReglagesCalculateur>(() => '/api/calculateur-climatisation');
  protected readonly guide = chargementMemorise<ArticlePublic>(() => {
    const slug = this.reglages.valeur()?.articleGuide;
    return slug ? `/api/articles/${encodeURIComponent(slug)}` : null;
  });

  protected readonly surface = signal('');
  protected readonly hauteur = signal('2,7');
  protected readonly personnes = signal('2');
  protected readonly exposition = signal<Exposition>('moyenne');
  protected readonly usage = signal<Usage>('chambre');
  protected readonly sousToiture = signal(false);

  protected readonly expositions: { valeur: Exposition; libelle: string; aide: string }[] = [
    { valeur: 'faible', libelle: 'Peu de soleil', aide: 'pièce à l’ombre' },
    { valeur: 'moyenne', libelle: 'Soleil moyen', aide: 'quelques heures par jour' },
    { valeur: 'forte', libelle: 'Plein soleil', aide: 'grandes vitres, après-midi' },
  ];
  protected readonly usages: { valeur: Usage; libelle: string }[] = [
    { valeur: 'chambre', libelle: 'Chambre' },
    { valeur: 'salon', libelle: 'Salon' },
    { valeur: 'bureau', libelle: 'Bureau' },
    { valeur: 'commerce', libelle: 'Commerce ou restaurant' },
  ];

  protected readonly conseil = computed(() => {
    const r = this.reglages.valeur();
    if (!r) return null;
    return calculerPuissance(
      {
        surface: nombreSaisi(this.surface()),
        hauteur: nombreSaisi(this.hauteur()),
        personnes: nombreSaisi(this.personnes()),
        exposition: this.exposition(),
        usage: this.usage(),
        sousToiture: this.sousToiture(),
      },
      r,
    );
  });

  constructor() {
    inject(SeoService).definirPage({
      titre: TITRE,
      description:
        'Calculez la puissance (CV et BTU) du climatiseur adapté à votre pièce : surface, hauteur, soleil, toiture, ' +
        'nombre de personnes. Résultat immédiat.',
      canonique: CHEMIN,
      donneesStructurees: (url) => [
        filAriane([{ nom: 'Puissance de climatiseur' }], url),
        { '@type': 'WebPage', name: TITRE, url: new URL(CHEMIN, url).href },
      ],
    });
  }

  protected milliers(n: number): string {
    return n.toLocaleString('fr-FR');
  }
}
