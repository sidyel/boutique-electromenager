import { ChangeDetectionStrategy, Component, ElementRef, effect, inject, signal, viewChild } from '@angular/core';
import { RouterLink } from '@angular/router';

import { ConsentementService } from '../../noyau/consentement/consentement.service';

/**
 * Bandeau de consentement aux cookies : nécessaires (toujours actifs), mesure d'audience, publicité.
 *
 * - « Tout refuser » et « Tout accepter » : même composant, même taille, même variante (même poids visuel).
 * - Superposé en bas de l'écran (`position: fixed`) : il ne décale rien (CLS nul) et n'existe pas dans le HTML
 *   du serveur (affiché après l'hydratation), donc il n'entre pas dans le calcul du LCP de la page rendue.
 * - Rouvert par le lien « Gérer mes cookies » du pied de page : il s'ouvre alors sur le détail, avec le choix actuel.
 */
@Component({
  selector: 'bi-bandeau-consentement',
  imports: [RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (consentement.bandeauVisible()) {
      <section class="bandeau" role="dialog" aria-modal="false" aria-labelledby="bandeau-titre">
        <h2 id="bandeau-titre" class="bandeau__titre" tabindex="-1" #titre>Vos cookies</h2>

        @if (!detail()) {
          <!-- Une seule ligne courte : le texte du bandeau doit rester plus petit que le contenu de la page (LCP) -->
          <p class="bandeau__texte">Avec votre accord : audience et publicités.</p>
          <div class="bandeau__actions">
            <button type="button" class="b b--choix" (click)="consentement.toutRefuser()">Tout refuser</button>
            <button type="button" class="b b--choix" (click)="consentement.toutAccepter()">Tout accepter</button>
          </div>
          <div class="bandeau__pied">
            <button type="button" class="b b--lien" (click)="ouvrirDetail()">Personnaliser</button>
            <a routerLink="/confidentialite" class="b b--lien">En savoir plus</a>
          </div>
        } @else {
          <ul class="categories" role="list">
            <li class="categorie">
              <label class="categorie__libelle">
                <input type="checkbox" checked disabled />
                <span>
                  <strong>Nécessaires</strong>
                  <span class="categorie__aide">Panier, connexion, sécurité. Toujours actifs.</span>
                </span>
              </label>
            </li>
            <li class="categorie">
              <label class="categorie__libelle">
                <input type="checkbox" [checked]="audience()" (change)="audience.set($any($event.target).checked)" />
                <span>
                  <strong>Mesure d'audience</strong>
                  <span class="categorie__aide">Pages vues et parcours, pour améliorer le site (Google Analytics).</span>
                </span>
              </label>
            </li>
            <li class="categorie">
              <label class="categorie__libelle">
                <input type="checkbox" [checked]="publicite()" (change)="publicite.set($any($event.target).checked)" />
                <span>
                  <strong>Publicité</strong>
                  <span class="categorie__aide">Mesurer les ventes dues à nos annonces Google et Meta (Facebook, Instagram).</span>
                </span>
              </label>
            </li>
          </ul>
          <p class="bandeau__texte"><a routerLink="/confidentialite">Politique de confidentialité</a></p>
          <div class="bandeau__actions">
            <button type="button" class="b b--secondaire" (click)="retour()">Retour</button>
            <button type="button" class="b b--choix" (click)="enregistrer()">Enregistrer mon choix</button>
          </div>
        }
      </section>
    }
  `,
  styles: `
    .bandeau {
      position: fixed;
      inset-inline: 0;
      inset-block-end: 0;
      z-index: var(--z-modale);
      display: grid;
      gap: var(--espace-3);
      max-height: 85dvh;
      overflow-y: auto;
      padding: var(--espace-4) var(--espace-4) calc(var(--espace-4) + env(safe-area-inset-bottom));
      background: var(--couleur-surface);
      color: var(--couleur-texte);
      border-block-start: var(--epaisseur-bordure) solid var(--couleur-bordure);
      box-shadow: var(--ombre-2);
    }

    @media (min-width: 768px) {
      .bandeau {
        inset-inline: var(--espace-4) auto;
        inset-block-end: var(--espace-4);
        inline-size: 28rem;
        border: var(--epaisseur-bordure) solid var(--couleur-bordure);
        border-radius: var(--rayon-2);
      }
    }

    .bandeau__titre {
      margin: 0;
      font-size: var(--taille-base);
      font-family: var(--police-titre);
      outline: none;
    }

    .bandeau__texte {
      margin: 0;
      font-size: var(--taille-sm);
      line-height: 1.45;
      color: var(--couleur-texte-secondaire);
    }

    .bandeau__texte a {
      color: var(--couleur-texte);
      text-decoration: underline;
    }

    .bandeau__actions {
      display: grid;
      grid-template-columns: 1fr 1fr;
      gap: var(--espace-3);
    }

    /* Boutons simples (pas de composant) : le bandeau est chargé à la demande et doit rester léger */
    .b {
      min-height: 44px;
      padding-inline: var(--espace-4);
      border: var(--epaisseur-bordure) solid transparent;
      border-radius: var(--rayon-2);
      font: inherit;
      font-weight: 600;
      cursor: pointer;
    }

    .b--choix {
      background: var(--couleur-accent);
      color: var(--couleur-texte-inverse);
    }

    .b--choix:hover {
      background: var(--couleur-accent-survol);
    }

    .b--secondaire {
      background: var(--couleur-surface);
      border-color: var(--couleur-bordure);
      color: var(--couleur-texte);
    }

    .b--lien {
      background: none;
      color: var(--couleur-texte);
    }

    a.b {
      display: inline-flex;
      align-items: center;
      justify-content: center;
      text-decoration: underline;
    }

    .bandeau__pied {
      display: grid;
      grid-template-columns: 1fr 1fr;
      gap: var(--espace-3);
    }

    .categories {
      display: grid;
      gap: var(--espace-1);
      margin: 0;
      padding: 0;
      list-style: none;
    }

    .categorie__libelle {
      display: flex;
      align-items: flex-start;
      gap: var(--espace-3);
      min-height: 44px;
      padding-block: var(--espace-2);
      font-size: var(--taille-sm);
    }

    .categorie__libelle input {
      flex: none;
      inline-size: 1.4rem;
      block-size: 1.4rem;
      margin: 0;
      accent-color: var(--couleur-accent);
    }

    .categorie__aide {
      display: block;
      color: var(--couleur-texte-secondaire);
    }
  `,
})
export class BandeauConsentement {
  protected readonly consentement = inject(ConsentementService);

  /** Vue détaillée (trois catégories) ; la vue simple est celle de la première visite. */
  protected readonly detail = signal(false);
  protected readonly audience = signal(false);
  protected readonly publicite = signal(false);
  private readonly titre = viewChild<ElementRef<HTMLElement>>('titre');

  constructor() {
    effect(() => {
      // Le lien du pied de page ouvre directement le détail, avec le choix actuel, et place le focus sur le titre
      if (this.consentement.modificationDemandee()) {
        const choix = this.consentement.choix();
        this.audience.set(choix?.audience ?? false);
        this.publicite.set(choix?.publicite ?? false);
        this.detail.set(true);
        setTimeout(() => this.titre()?.nativeElement.focus());
      } else {
        this.detail.set(false);
      }
    });
  }

  protected ouvrirDetail(): void {
    this.audience.set(false);
    this.publicite.set(false);
    this.detail.set(true);
  }

  protected retour(): void {
    // Rouvert par le visiteur : on referme sans rien changer ; première visite : retour à la vue simple
    if (this.consentement.modificationDemandee()) this.consentement.fermer();
    else this.detail.set(false);
  }

  protected enregistrer(): void {
    this.consentement.enregistrer({ audience: this.audience(), publicite: this.publicite() });
  }
}
