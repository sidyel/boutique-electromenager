import { NgOptimizedImage } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject, input, output } from '@angular/core';
import { RouterLink } from '@angular/router';

import { LignePack as Pack } from '../../../noyau/api/modeles';
import { PanierService } from '../../../noyau/panier/panier.service';
import { Icone } from '../../../partage/composants/icone/icone';
import { PrixFcfaPipe } from '../../../partage/pipes/prix-fcfa.pipe';

/** Un pack dans le panier : un seul article, sa composition (non modifiable), sa quantité et son retrait. */
@Component({
  selector: 'bi-ligne-pack',
  imports: [Icone, NgOptimizedImage, PrixFcfaPipe, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let l = pack();
    <article class="ligne" [class.ligne--indisponible]="l.probleme === 'INDISPONIBLE'">
      <a class="ligne__image" [routerLink]="['/pack', l.slug]" tabindex="-1" aria-hidden="true"
        (click)="navigation.emit()">
        @if (l.image) {
          <img [ngSrc]="l.image.url" fill sizes="5rem" [alt]="''" />
        }
      </a>
      <div class="ligne__infos">
        <a class="ligne__nom" [routerLink]="['/pack', l.slug]" (click)="navigation.emit()">{{ l.nom }}</a>
        @for (element of l.composition; track $index) {
          <p class="ligne__variante">{{ element }}</p>
        }
        <p class="ligne__prix">
          <span class="ligne__unitaire">{{ l.prixUnitaire | prixFcfa }}</span>
          @if (l.quantite > 1) {
            <span class="ligne__detail">× {{ l.quantite }} = {{ l.totalLigne | prixFcfa }}</span>
          }
        </p>
        @if (l.economie) {
          <p class="ligne__variante"><strong>Vous économisez {{ l.economie * l.quantite | prixFcfa }}</strong></p>
        }
        @if (l.avecInstallation) {
          <p class="ligne__variante">Installation comprise</p>
        }
      </div>

      @if (l.prixPrecedent !== null && l.probleme !== 'INDISPONIBLE') {
        <p class="ligne__alerte" role="status">
          <bi-icone nom="alerte" taille="1rem" />
          <span>
            Le prix de ce pack est passé de
            <strong>{{ l.prixPrecedent | prixFcfa }}</strong> à <strong>{{ l.prixUnitaire | prixFcfa }}</strong>.
          </span>
        </p>
      }
      @if (l.probleme === 'INDISPONIBLE') {
        <p class="ligne__alerte ligne__alerte--danger" role="status">
          <bi-icone nom="alerte" taille="1rem" />
          <span>Ce pack n'est plus disponible : retirez-le pour commander.</span>
        </p>
      } @else if (l.probleme === 'QUANTITE_TROP_ELEVEE') {
        <p class="ligne__alerte ligne__alerte--danger" role="status">
          <bi-icone nom="alerte" taille="1rem" />
          @if (l.quantiteMax >= 1 && l.quantiteMax < l.quantite) {
            <span>Vous pouvez en commander {{ l.quantiteMax }} au plus.</span>
            <button type="button" class="ligne__lien" [disabled]="panier.enCours()" (click)="changer(l.quantiteMax)">
              Passer à {{ l.quantiteMax }}
            </button>
          } @else {
            <span>Le stock ne suffit pas avec les autres articles du panier : diminuez une quantité.</span>
          }
        </p>
      }

      <div class="ligne__actions">
        @if (l.probleme !== 'INDISPONIBLE') {
          <div class="quantite" role="group" [attr.aria-label]="'Quantité de ' + l.nom">
            <button type="button" class="quantite__bouton" aria-label="Diminuer la quantité"
              [disabled]="panier.enCours() || l.quantite <= 1" (click)="changer(l.quantite - 1)">
              <bi-icone nom="moins" taille="1.125rem" />
            </button>
            <output class="quantite__valeur" aria-live="polite">{{ l.quantite }}</output>
            <button type="button" class="quantite__bouton" aria-label="Augmenter la quantité"
              [disabled]="panier.enCours() || l.quantite >= l.quantiteMax" (click)="changer(l.quantite + 1)">
              <bi-icone nom="plus" taille="1.125rem" />
            </button>
          </div>
        }
        <button type="button" class="ligne__retirer" [disabled]="panier.enCours()" (click)="retirer()">
          <bi-icone nom="corbeille" taille="1.125rem" />
          <span>Retirer</span>
        </button>
      </div>
    </article>
  `,
  styleUrl: '../ligne-panier/ligne-panier.scss',
})
export class LignePack {
  protected readonly panier = inject(PanierService);

  readonly pack = input.required<Pack>();
  /** Clic vers la fiche du pack (le tiroir se ferme). */
  readonly navigation = output();

  protected changer(quantite: number): void {
    void this.panier.modifierQuantitePack(this.pack().id, quantite);
  }

  protected retirer(): void {
    void this.panier.supprimerPack(this.pack().id);
  }
}
