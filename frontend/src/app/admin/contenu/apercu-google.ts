import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';

import { LONGUEUR_DESCRIPTION_GOOGLE, LONGUEUR_TITRE_GOOGLE } from './modeles-contenu';

/**
 * Aperçu du résultat Google d'une page ou d'un article : titre, adresse, description, tels qu'ils seront tronqués,
 * avec le décompte des caractères. Le titre vide retombe sur le titre de la page, la description sur l'extrait.
 */
@Component({
  selector: 'bi-apercu-google',
  changeDetection: ChangeDetectionStrategy.OnPush,
  styles: `
    :host { display: block; }
    .apercu { padding: var(--espace-3); background: var(--couleur-surface); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); }
    .apercu__url { margin: 0; color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); overflow-wrap: anywhere; }
    .apercu__titre { margin: var(--espace-1) 0; color: var(--couleur-apercu-google); font-size: 1.125rem; font-weight: 500; overflow-wrap: anywhere; }
    .apercu__description { margin: 0; color: var(--couleur-texte); font-size: var(--taille-sm); overflow-wrap: anywhere; }
    .compteurs { display: flex; flex-wrap: wrap; gap: var(--espace-3); margin: var(--espace-2) 0 0; color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); }
    .depasse { color: var(--couleur-promo); font-weight: 600; }
  `,
  template: `
    <div class="apercu" aria-label="Aperçu dans Google">
      <p class="apercu__url">{{ adresse() }}</p>
      <p class="apercu__titre">{{ titreAffiche() }}</p>
      <p class="apercu__description">{{ descriptionAffichee() }}</p>
    </div>
    <p class="compteurs">
      <span [class.depasse]="titreLong()">Titre : {{ titreSource().length }} / {{ limiteTitre }} caractères</span>
      <span [class.depasse]="descriptionLongue()">Description : {{ descriptionSource().length }} / {{ limiteDescription }} caractères</span>
    </p>
  `,
})
export class ApercuGoogle {
  readonly titre = input('');
  readonly metaTitre = input<string | null>(null);
  readonly description = input<string | null>(null);
  readonly extrait = input<string | null>(null);
  /** Adresse complète affichée, ex. « https://exemple.sn › blog › guide ». */
  readonly adresse = input('');

  protected readonly limiteTitre = LONGUEUR_TITRE_GOOGLE;
  protected readonly limiteDescription = LONGUEUR_DESCRIPTION_GOOGLE;

  protected readonly titreSource = computed(() => (this.metaTitre()?.trim() || this.titre()).trim());
  protected readonly descriptionSource = computed(() => (this.description()?.trim() || this.extrait()?.trim() || '').trim());
  protected readonly titreLong = computed(() => this.titreSource().length > LONGUEUR_TITRE_GOOGLE);
  protected readonly descriptionLongue = computed(() => this.descriptionSource().length > LONGUEUR_DESCRIPTION_GOOGLE);
  protected readonly titreAffiche = computed(() => tronquer(this.titreSource() || 'Sans titre', LONGUEUR_TITRE_GOOGLE));
  protected readonly descriptionAffichee = computed(() => tronquer(this.descriptionSource() || 'Aucune description : Google choisira un extrait de la page.', LONGUEUR_DESCRIPTION_GOOGLE));
}

function tronquer(texte: string, max: number): string {
  return texte.length > max ? texte.slice(0, max - 1).trimEnd() + '…' : texte;
}
