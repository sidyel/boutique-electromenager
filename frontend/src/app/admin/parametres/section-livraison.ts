import { ChangeDetectionStrategy, Component, OnInit, input, output } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { Bouton } from '../../partage/composants/bouton/bouton';
import { DemandeSauvegarde, ParametresSiteAdmin } from './modeles-parametres';

/** Délai de livraison affiché près du bouton d'achat (les zones et tarifs ont leur propre section). */
@Component({
  selector: 'bi-section-livraison',
  imports: [FormsModule, Bouton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `.apercu { margin: 0; padding: var(--espace-3); background: var(--couleur-fond); border-left: 3px solid var(--couleur-accent); }`,
  template: `
    <form class="adm-carte adm-formulaire" (ngSubmit)="enregistrer()" aria-labelledby="titre-livraison">
      <h2 id="titre-livraison">Livraison : délai affiché</h2>
      <label class="adm-etiquette">Délai affiché sur la fiche produit
        <input class="adm-saisie" name="delai" maxlength="120" autocomplete="off" placeholder="Livré à Dakar en 24 h, en régions en 2 à 4 jours" [(ngModel)]="delai" />
        <small>Vide : rien n'est affiché. Jamais affiché pour une variante en rupture de stock. Les tarifs se règlent dans « Zones et tarifs ».</small>
      </label>
      <p class="apercu" aria-live="polite"><strong>Sur la fiche produit :</strong> {{ delai.trim() || 'rien (champ vide)' }}</p>
      <div class="adm-actions"><button biBouton type="submit" variante="principal" [chargement]="occupe()">Enregistrer le délai</button></div>
    </form>
  `,
})
export class SectionLivraison implements OnInit {
  readonly p = input.required<ParametresSiteAdmin>();
  readonly occupe = input(false);
  readonly sauver = output<DemandeSauvegarde>();

  protected delai = '';

  ngOnInit(): void {
    this.delai = this.p().livraison.delaiAffiche ?? '';
  }

  protected enregistrer(): void {
    this.sauver.emit({ section: 'livraison', corps: { delaiAffiche: this.delai.trim() } });
  }
}
