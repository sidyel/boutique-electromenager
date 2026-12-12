import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';

import { EtatEcheancier, libelleEcheance } from '../../../noyau/echeancier/modeles-echeancier';
import { PrixFcfaPipe } from '../../pipes/prix-fcfa.pipe';
import { Bouton } from '../bouton/bouton';

const MOYENS: Record<string, string> = {
  ESPECES: 'espèces',
  VIREMENT: 'virement',
  WAVE: 'Wave',
  ORANGE_MONEY: 'Orange Money',
  PAYDUNYA: 'paiement en ligne',
};

/**
 * Échéancier d'une commande payée en plusieurs fois : chaque versement avec sa date, son état et son reçu, ce qu'il
 * reste à payer, et de quoi payer le prochain (en ligne, ou sur le numéro marchand quand l'équipe encaisse à la main).
 */
@Component({
  selector: 'bi-bloc-echeancier',
  imports: [Bouton, DatePipe, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: './bloc-echeancier.scss',
  template: `
    <section class="echeancier" aria-labelledby="titre-echeancier">
      <h2 id="titre-echeancier" class="echeancier__titre">Vos versements</h2>
      <p class="echeancier__resume">
        Payé <strong>{{ etat().verse | prixFcfa }}</strong> sur {{ etat().total | prixFcfa }}
        @if (etat().resteDu > 0) { · reste <strong>{{ etat().resteDu | prixFcfa }}</strong> }
      </p>
      @if (etat().retardATraiter) {
        <p class="echeancier__alerte" role="status">Un versement est en retard : notre équipe va vous appeler. Vous pouvez
          aussi nous contacter pour convenir d’une nouvelle date.</p>
      }
      <ol class="echeancier__liste">
        @for (v of etat().versements; track v.id) {
          <li class="versement" [class.versement--payee]="v.statut === 'PAYEE' || v.statut === 'REGLEE_SUR_PLACE'"
            [class.versement--retard]="v.enRetard">
            <span class="versement__libelle">{{ v.libelle }}</span>
            <span class="versement__montant">{{ v.montant | prixFcfa }}</span>
            <span class="versement__etat">
              @switch (v.statut) {
                @case ('PAYEE') {
                  Reçu le {{ v.datePaiement | date: 'dd/MM/yyyy' }}{{ v.moyen ? ' · ' + moyen(v.moyen) : '' }}
                }
                @case ('REGLEE_SUR_PLACE') { Réglé sur place }
                @default {
                  {{ v.enRetard ? 'En retard · ' : '' }}{{ echeance(v.date) }}
                }
              }
            </span>
            @if (v.recu) {
              @if (urlRecu(); as lien) {
                <a class="versement__recu" [href]="lien(v.recu)" download>Reçu {{ v.recu }}</a>
              } @else {
                <button type="button" class="versement__recu" (click)="recu.emit(v.recu)">Reçu {{ v.recu }}</button>
              }
            }
          </li>
        }
      </ol>
      @if (etat().resteDu > 0 && etat().prochainId !== null) {
        @if (manuel()) {
          <div class="echeancier__manuel">
            <p><strong>Comment payer :</strong> envoyez le montant du prochain versement par
              @if (etat().numeroWave) { Wave au <strong class="mono">{{ etat().numeroWave }}</strong> }
              @if (etat().numeroWave && etat().numeroOrangeMoney) { ou }
              @if (etat().numeroOrangeMoney) { Orange Money au <strong class="mono">{{ etat().numeroOrangeMoney }}</strong> }
              en indiquant la référence <strong class="mono">{{ reference() }}</strong>.</p>
            <p>Nous enregistrons votre versement dès que nous le recevons (en général dans la journée) : vous recevez
              alors votre reçu.</p>
          </div>
        } @else {
          <button biBouton type="button" variante="principal" [chargement]="occupe()" [disabled]="occupe()"
            (click)="payer.emit()">
            Payer le prochain versement · {{ prochain()?.montant | prixFcfa }}
          </button>
        }
      }
      @if (etat().fraisDossier > 0) {
        <p class="echeancier__note">En cas d’annulation, {{ etat().fraisDossier | prixFcfa }} de frais de dossier sont
          retenus sur les sommes à vous rendre.</p>
      }
    </section>
  `,
})
export class BlocEcheancier {
  readonly etat = input.required<EtatEcheancier>();
  /** Adresse du reçu PDF d'un numéro de reçu (selon le lien utilisé : suivi, e-mail ou compte). */
  readonly urlRecu = input<((recu: string) => string) | null>(null);
  /** Sans lien direct (espace client : le jeton d'accès part dans l'en-tête), le reçu est demandé à la page. */
  readonly recu = output<string>();
  /** Référence à indiquer sur le virement mobile (le numéro de commande). */
  readonly reference = input.required<string>();
  readonly occupe = input(false);
  readonly payer = output<void>();

  protected readonly manuel = computed(() => !!this.etat().numeroWave || !!this.etat().numeroOrangeMoney);
  protected readonly prochain = computed(() => this.etat().versements.find((v) => v.id === this.etat().prochainId) ?? null);

  protected moyen(code: string): string {
    return MOYENS[code] ?? code;
  }

  protected echeance(jour: string | null): string {
    return libelleEcheance(jour);
  }
}
