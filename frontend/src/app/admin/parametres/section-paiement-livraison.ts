import { ChangeDetectionStrategy, Component, OnInit, input, output } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { DemandeSauvegarde, ParametresSiteAdmin } from './modeles-parametres';

/**
 * Paiement à la livraison : activation, plafond, nombre de commandes non confirmées par numéro, délai d'annulation, délai
 * du paiement mobile. Réglages sensibles : l'enregistrement demande le code de l'application d'authentification.
 */
@Component({
  selector: 'bi-section-paiement-livraison',
  imports: [FormsModule, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .case { display: flex; align-items: center; gap: var(--espace-2); min-height: 2.75rem; }
    .case input { width: 1.5rem; height: 1.5rem; flex: none; }
    .apercu { margin: 0; padding: var(--espace-3); background: var(--couleur-fond); border-left: 3px solid var(--couleur-accent); }
  `,
  template: `
    <form class="adm-carte adm-formulaire" (ngSubmit)="enregistrer()" aria-labelledby="titre-paiement">
      <h2 id="titre-paiement">Paiement à la livraison</h2>
      <p class="adm-info">Réglages sensibles : le code de votre application d'authentification sera demandé à l'enregistrement.</p>
      <label class="case"><input type="checkbox" name="actif" [(ngModel)]="f.actif" /> Proposer le paiement à la livraison</label>
      <label class="adm-etiquette">Montant maximal d'une commande payée à la livraison (FCFA)
        <input class="adm-saisie" name="montantMax" type="number" inputmode="numeric" min="0" step="1000" required [(ngModel)]="f.montantMax" />
      </label>
      <label class="adm-etiquette">Commandes non confirmées par téléphone, au plus, pour un même numéro
        <input class="adm-saisie" name="maxNonConfirmees" type="number" inputmode="numeric" min="1" max="20" required [(ngModel)]="f.maxNonConfirmees" />
      </label>
      <label class="adm-etiquette">Annulation d'une commande non confirmée après (heures)
        <input class="adm-saisie" name="delaiAnnulationHeures" type="number" inputmode="numeric" min="1" max="168" required [(ngModel)]="f.delaiAnnulationHeures" />
      </label>
      <label class="adm-etiquette">Délai pour régler un paiement mobile (minutes)
        <input class="adm-saisie" name="delaiMobile" type="number" inputmode="numeric" min="5" max="1440" required [(ngModel)]="f.delaiPaiementMobileMinutes" />
        <small>Passé ce délai sans paiement, la commande est annulée et le stock libéré.</small>
      </label>
      <div class="apercu" aria-live="polite">
        <strong>Ce que verra le client :</strong>
        @if (f.actif) {
          <p>Paiement à la livraison possible jusqu'à {{ f.montantMax | prixFcfa }}. Au-delà, paiement en ligne. Une commande non confirmée par téléphone sous {{ f.delaiAnnulationHeures }} h est annulée.</p>
        } @else {
          <p>Le paiement à la livraison n'est pas proposé : seul le paiement en ligne reste disponible.</p>
        }
        <p>Un paiement mobile non réglé sous {{ f.delaiPaiementMobileMinutes }} min annule la commande.</p>
      </div>
      <div class="adm-actions"><button biBouton type="submit" variante="principal" [chargement]="occupe()">Enregistrer (code demandé)</button></div>
    </form>
  `,
})
export class SectionPaiementLivraison implements OnInit {
  readonly p = input.required<ParametresSiteAdmin>();
  readonly occupe = input(false);
  readonly sauver = output<DemandeSauvegarde>();

  protected f = { actif: true, montantMax: 500000, maxNonConfirmees: 2, delaiAnnulationHeures: 24, delaiPaiementMobileMinutes: 30 };

  ngOnInit(): void {
    this.f = { ...this.p().paiementLivraison };
  }

  protected enregistrer(): void {
    this.sauver.emit({ section: 'paiement-livraison', corps: { ...this.f } });
  }
}
