import { DOCUMENT } from '@angular/common';
import { ChangeDetectionStrategy, Component, afterNextRender, inject } from '@angular/core';
import { RouterOutlet } from '@angular/router';

import { TiroirPanier } from '../fonctionnalites/panier/tiroir-panier/tiroir-panier';
import { AttributionService } from '../noyau/attribution/attribution.service';
import { ConsentementService } from '../noyau/consentement/consentement.service';
import { quandInactif } from '../noyau/inactivite';
import { PanierService } from '../noyau/panier/panier.service';
import { SuiviService } from '../noyau/suivi/suivi.service';
import { BandeauConsentement } from './bandeau-consentement/bandeau-consentement';
import { BoutonWhatsapp } from './bouton-whatsapp/bouton-whatsapp';
import { Entete } from './entete/entete';
import { PiedDePage } from './pied-de-page/pied-de-page';

/** Cadre des pages publiques : en-tête, contenu, pied de page, bouton WhatsApp. L'admin a le sien. */
@Component({
  selector: 'bi-mise-en-page-publique',
  imports: [BandeauConsentement, BoutonWhatsapp, Entete, PiedDePage, RouterOutlet, TiroirPanier],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <a class="lien-evitement" href="#contenu">Aller au contenu</a>
    <bi-entete />
    <main id="contenu" tabindex="-1">
      <router-outlet />
    </main>
    @defer (hydrate on viewport) {
      <bi-pied-de-page />
    }
    <bi-bouton-whatsapp />
    <!-- Code du bandeau téléchargé seulement si le visiteur n'a pas de choix valable (cookie absent ou expiré) -->
    @defer (when consentement.bandeauVisible()) {
      <bi-bandeau-consentement />
    }
    <!-- Panier latéral : code chargé à la première ouverture seulement -->
    @defer (when panier.tiroirOuvert()) {
      <bi-tiroir-panier />
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      min-height: 100dvh;
    }

    main {
      flex: 1;
      outline: none;
    }

    .lien-evitement {
      position: absolute;
      inset-inline-start: var(--espace-4);
      inset-block-start: calc(-1 * var(--espace-12));
      z-index: var(--z-superieur);
      padding: var(--espace-2) var(--espace-4);
      background: var(--couleur-sombre);
      color: var(--couleur-texte-inverse);
      border-radius: var(--rayon-2);

      &:focus {
        inset-block-start: var(--espace-4);
      }
    }
  `,
})
export class MiseEnPagePublique {
  protected readonly panier = inject(PanierService);
  protected readonly consentement = inject(ConsentementService);
  private readonly attribution = inject(AttributionService);
  /** Créé ici pour que le consentement atteigne dataLayer et fbq dès l'ouverture d'une page publique (jamais dans /admin). */
  private readonly suivi = inject(SuiviService);
  private readonly document = inject(DOCUMENT);

  constructor() {
    afterNextRender(() => {
      // Le bandeau n'apparaît qu'une fois la page chargée et le navigateur inactif : rien dans le HTML du serveur,
      // aucun décalage de page, et il ne peut pas devenir l'élément LCP ni alourdir le premier affichage
      quandInactif(this.document, () => this.consentement.initialiser());
      // Origine de la visite (UTM, référent) pour savoir quelle publicité a vendu : cookie premier-partie, 90 jours
      this.attribution.capturer();
      // Compteur de l'en-tête : panier chargé dans le navigateur seulement, s'il en existe un
      this.panier.initialiser();
    });
  }
}
