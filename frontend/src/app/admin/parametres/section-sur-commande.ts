import { ChangeDetectionStrategy, Component, OnInit, input, output } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { Bouton } from '../../partage/composants/bouton/bouton';
import { DemandeSauvegarde, ParametresSiteAdmin } from './modeles-parametres';

/**
 * Vente sur commande : interrupteur général (coupé par défaut ; coupé, rien ne change sur le site), acompte, quantité par
 * ligne et délais. Réglages sensibles : l'enregistrement demande le code de l'application d'authentification.
 */
@Component({
  selector: 'bi-section-sur-commande',
  imports: [FormsModule, Bouton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .case { display: flex; align-items: center; gap: var(--espace-2); min-height: 2.75rem; }
    .case input { width: 1.5rem; height: 1.5rem; flex: none; }
    .apercu { margin: 0; padding: var(--espace-3); background: var(--couleur-fond); border-left: 3px solid var(--couleur-accent); }
  `,
  template: `
    <form class="adm-carte adm-formulaire" (ngSubmit)="enregistrer()" aria-labelledby="titre-sur-commande">
      <h2 id="titre-sur-commande">Vente sur commande</h2>
      <p class="adm-info">Réglages sensibles : le code de votre application d'authentification sera demandé à l'enregistrement.</p>
      <p>Un produit sans stock, coché « Vendu sur commande » sur sa fiche (avec un délai), peut être commandé : rien n'est
        payé avant que l'équipe ait vérifié le prix et la disponibilité chez le fournisseur.</p>
      @if (!p().surCommande.acompteEncaissable) {
        <p class="adm-alerte" role="status">Aucun moyen d'encaisser l'acompte : ni paiement en ligne, ni numéro Wave ou Orange
          Money (section « Interventions »). Les produits
          cochés proposeront un devis au lieu du panier.</p>
      }
      <label class="case"><input type="checkbox" name="active" [(ngModel)]="f.active" /> Activer la vente sur commande</label>
      <label class="adm-etiquette">Acompte demandé (% du total, arrondi au franc supérieur)
        <input class="adm-saisie" name="acomptePourcent" type="number" inputmode="numeric" min="1" max="100" required [(ngModel)]="f.acomptePourcent" />
      </label>
      <label class="adm-etiquette">Quantité au plus par ligne sur commande
        <input class="adm-saisie" name="quantiteMax" type="number" inputmode="numeric" min="1" max="99" required [(ngModel)]="f.quantiteMax" />
      </label>
      <label class="adm-etiquette">Vérification chez le fournisseur, au plus (heures)
        <input class="adm-saisie" name="delaiVerificationHeures" type="number" inputmode="numeric" min="1" max="168" required [(ngModel)]="f.delaiVerificationHeures" />
        <small>Passé ce délai, l'équipe reçoit une alerte. Le client n'est pas relancé.</small>
      </label>
      <label class="adm-etiquette">Délai laissé au client pour verser l'acompte (heures)
        <input class="adm-saisie" name="delaiAcompteHeures" type="number" inputmode="numeric" min="1" max="240" required [(ngModel)]="f.delaiAcompteHeures" />
      </label>
      <label class="adm-etiquette">Annulation automatique après la date limite (heures)
        <input class="adm-saisie" name="delaiAnnulationHeures" type="number" inputmode="numeric" min="1" max="168" required [(ngModel)]="f.delaiAnnulationHeures" />
        <small>Jamais si « Paiement à vérifier » est coché ou si le client a indiqué avoir payé.</small>
      </label>
      <div class="apercu" aria-live="polite">
        <strong>Ce que verra le client :</strong>
        @if (f.active && p().surCommande.acompteEncaissable) {
          <p>« Sur commande, livré en X jours après l'acompte. » Après la vérification, il reçoit la demande d'acompte
            ({{ f.acomptePourcent }} %) ou de paiement complet, à verser sous {{ f.delaiAcompteHeures }} h.</p>
        } @else if (f.active) {
          <p>« Sur commande » avec « Demander un devis » : pas de panier tant que l'acompte ne peut pas être encaissé.</p>
        } @else {
          <p>Rien ne change : un produit sans stock reste en rupture.</p>
        }
      </div>
      <div class="adm-actions"><button biBouton type="submit" variante="principal" [chargement]="occupe()">Enregistrer (code demandé)</button></div>
    </form>
  `,
})
export class SectionSurCommande implements OnInit {
  readonly p = input.required<ParametresSiteAdmin>();
  readonly occupe = input(false);
  readonly sauver = output<DemandeSauvegarde>();

  protected f = { active: false, acomptePourcent: 50, quantiteMax: 2, delaiVerificationHeures: 24, delaiAcompteHeures: 48, delaiAnnulationHeures: 24 };

  ngOnInit(): void {
    const { acompteEncaissable: _, ...reglages } = this.p().surCommande;
    this.f = reglages;
  }

  protected enregistrer(): void {
    this.sauver.emit({ section: 'sur-commande', corps: { ...this.f, acompteEncaissable: false } });
  }
}
