import { NgOptimizedImage } from '@angular/common';
import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { RouterLink } from '@angular/router';

import { PackResume } from '../../../noyau/api/modeles';
import { PrixFcfaPipe } from '../../pipes/prix-fcfa.pipe';

/** Carte d'un pack dans une liste : photo, composition, prix et économie réelle. */
@Component({
  selector: 'bi-carte-pack',
  imports: [NgOptimizedImage, PrixFcfaPipe, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let p = pack();
    <article class="carte" [class.carte--compacte]="compacte()">
      <div class="photo">
        @if (p.image) {
          <img [ngSrc]="p.image.url" fill sizes="(min-width: 48rem) 18rem, 90vw" [priority]="prioritaire()"
            [alt]="p.image.texteAlternatif ?? p.nom" />
        }
      </div>
      <div class="corps">
        <h3 class="titre"><a class="lien" [routerLink]="['/pack', p.slug]">{{ p.nom }}</a></h3>
        <ul class="composition">
          @for (element of p.composition; track $index) {
            <li>{{ element }}</li>
          }
        </ul>
        <p class="prix">{{ p.prix | prixFcfa }}</p>
        @if (p.economie) {
          <p class="economie">Vous économisez {{ p.economie | prixFcfa }}</p>
        }
        @if (!p.disponible) {
          <p class="rupture">Rupture de stock</p>
        }
      </div>
    </article>
  `,
  styles: `
    :host {
      display: block;
      height: 100%;
    }
    .carte {
      position: relative;
      display: flex;
      flex-direction: column;
      height: 100%;
      border: var(--epaisseur-bordure) solid var(--couleur-bordure);
      border-radius: var(--rayon-2);
      background: var(--couleur-surface);

      &:has(.lien:focus-visible) {
        box-shadow: var(--anneau-focus);
      }
    }
    /* Au-dessus d'une liste de produits : photo à gauche, pour ne pas la repousser sous l'écran */
    .carte--compacte {
      display: grid;
      grid-template-columns: 6rem minmax(0, 1fr);
      align-items: center;
    }
    .carte--compacte .corps {
      gap: var(--espace-1);
      padding: var(--espace-3);
    }
    .carte--compacte .composition {
      display: none;
    }
    .carte--compacte .photo img {
      padding: var(--espace-1);
    }
    .photo {
      position: relative;
      aspect-ratio: 4 / 3;

      img {
        object-fit: contain;
        padding: var(--espace-3);
      }
    }
    .corps {
      display: grid;
      gap: var(--espace-2);
      padding: var(--espace-3) var(--espace-4) var(--espace-4);
    }
    .titre {
      margin: 0;
      font-size: var(--taille-lg);
    }
    /* Toute la carte est cliquable */
    .lien {
      color: var(--couleur-texte);
      text-decoration: none;

      &::after {
        content: '';
        position: absolute;
        inset: 0;
      }
    }
    .composition {
      margin: 0;
      padding-inline-start: var(--espace-4);
      color: var(--couleur-texte-secondaire);
      font-size: var(--taille-sm);
    }
    .prix,
    .economie,
    .rupture {
      margin: 0;
    }
    .prix {
      font-size: var(--taille-xl);
      font-weight: var(--graisse-gras);
    }
    .economie {
      font-size: var(--taille-sm);
      font-weight: var(--graisse-semi-gras);
    }
    .rupture {
      color: var(--couleur-texte-secondaire);
      font-size: var(--taille-sm);
    }
  `,
})
export class CartePack {
  readonly pack = input.required<PackResume>();
  readonly prioritaire = input(false);
  readonly compacte = input(false);
}
