import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject, input, output, signal } from '@angular/core';

import { CommandeService, ErreurCommande, SuiviSurCommande } from '../../../noyau/commande/commande.service';
import { Bouton } from '../../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../../partage/pipes/prix-fcfa.pipe';

/**
 * Page de suivi d'une commande sur commande : vérification en cours, acompte à verser (moyens, date limite,
 * « J'ai payé »), date promise, et demande d'annulation après un report de la livraison.
 */
@Component({
  selector: 'bi-bloc-sur-commande',
  imports: [Bouton, DatePipe, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @let s = etat();
    @if (statut() === 'EN_ATTENTE_PAIEMENT' && s.etape === 'A_VERIFIER') {
      <section class="message message--info" role="status">
        <p><strong>Rien à payer pour le moment.</strong></p>
        <p>Nous vérifions le prix et la disponibilité de votre article chez notre fournisseur. Vous recevez ensuite, par
          message{{ email() ? ' et par e-mail' : '' }}, la demande de {{ s.premierVersement | prixFcfa }}
          ({{ s.paiementComplet ? 'paiement complet' : 'acompte' }}). Livraison environ {{ s.delaiJours }} jours après
          votre versement.</p>
      </section>
    } @else if (statut() === 'EN_ATTENTE_PAIEMENT' && s.etape === 'ACOMPTE_DEMANDE') {
      <section class="message message--alerte">
        <p><strong>{{ s.paiementComplet ? 'Paiement' : 'Acompte' }} à verser : {{ s.premierVersement | prixFcfa }}</strong>
          @if (s.acompteLimiteLe) { avant le <time [attr.datetime]="s.acompteLimiteLe">{{ s.acompteLimiteLe | date: 'EEEE d MMMM, HH:mm' : '+0000' }}</time> }.</p>
        @if (s.numeroWave || s.numeroOrangeMoney) {
          <p>Par
            @if (s.numeroWave) { Wave au <a [href]="'tel:' + s.numeroWave">{{ s.numeroWave }}</a> }
            @if (s.numeroWave && s.numeroOrangeMoney) { ou }
            @if (s.numeroOrangeMoney) { Orange Money au <a [href]="'tel:' + s.numeroOrangeMoney">{{ s.numeroOrangeMoney }}</a> }
            , avec le numéro {{ numero() }} en référence.</p>
        }
        @if (s.paiementEnLigne && s.lienVersements) {
          <a biBouton variante="principal" taille="lg" [href]="s.lienVersements">Payer en ligne</a>
        }
        @if (s.paiementDeclare || declare()) {
          <p role="status">Merci : nous vérifions votre paiement. Votre commande ne sera pas annulée en attendant.</p>
        } @else if (s.numeroWave || s.numeroOrangeMoney) {
          <form class="declaration" (submit)="$event.preventDefault(); declarer()">
            <label class="champ-natif__libelle" for="reference-paiement">Déjà payé ? Référence de la transaction</label>
            <input id="reference-paiement" class="champ-natif__saisie" type="text" name="reference" maxlength="80"
              autocomplete="off" spellcheck="false" [value]="reference()" (input)="reference.set($any($event.target).value)" />
            <button biBouton variante="secondaire" type="submit" [chargement]="occupe()" [disabled]="occupe()">J’ai payé</button>
          </form>
        }
        @if (erreur(); as e) { <p class="message__erreur" role="alert">{{ e }}</p> }
      </section>
    } @else if (s.etape === 'ACOMPTE_RECU' && statut() !== 'ANNULEE' && statut() !== 'REMBOURSEE') {
      <section class="message message--info">
        @if (s.attendAppareil) {
          <p><strong>Votre appareil est commandé chez notre fournisseur.</strong>
            @if (s.datePromise) { Livraison promise le {{ s.datePromise | date: 'EEEE d MMMM' }}. }
            Nous vous prévenons dès son arrivée.</p>
        } @else {
          <p><strong>Votre appareil est arrivé.</strong></p>
        }
        @if (s.annulationDemandee || demandee()) {
          <p role="status">Votre demande d’annulation est transmise : notre équipe vous contacte pour le remboursement.</p>
        } @else if (s.peutDemanderAnnulation) {
          <p>Le fournisseur a pris du retard. Si la nouvelle date ne vous convient pas, vous pouvez annuler : tout ce que
            vous avez versé vous est remboursé.</p>
          <button biBouton variante="secondaire" type="button" [chargement]="occupe()" [disabled]="occupe()"
            (click)="demanderAnnulation()">Demander l’annulation et le remboursement</button>
        }
        @if (erreur(); as e) { <p class="message__erreur" role="alert">{{ e }}</p> }
      </section>
    }
  `,
  styles: `
    .declaration {
      display: grid;
      gap: var(--espace-2);
      margin-block-start: var(--espace-3);
    }
  `,
})
export class BlocSurCommande {
  private readonly commandes = inject(CommandeService);

  readonly etat = input.required<SuiviSurCommande>();
  readonly statut = input.required<string>();
  readonly numero = input.required<string>();
  readonly jeton = input.required<string>();
  readonly email = input(false);
  /** Une action a réussi : la page relit la commande. */
  readonly modifie = output<void>();

  protected readonly reference = signal('');
  protected readonly occupe = signal(false);
  protected readonly erreur = signal<string | null>(null);
  protected readonly declare = signal(false);
  protected readonly demandee = signal(false);

  protected async declarer(): Promise<void> {
    const ref = this.reference().trim();
    if (!ref) {
      this.erreur.set('Indiquez la référence de votre paiement (elle figure dans le message de Wave ou d’Orange Money).');
      return;
    }
    await this.executer(async () => {
      await this.commandes.declarerPaiement(this.jeton(), ref);
      this.declare.set(true);
    });
  }

  protected demanderAnnulation(): Promise<void> {
    return this.executer(async () => {
      await this.commandes.demanderAnnulation(this.jeton());
      this.demandee.set(true);
    });
  }

  private async executer(action: () => Promise<void>): Promise<void> {
    this.erreur.set(null);
    this.occupe.set(true);
    try {
      await action();
      this.modifie.emit();
    } catch (e) {
      this.erreur.set((e as ErreurCommande).message ?? 'Une erreur est survenue. Réessayez.');
    } finally {
      this.occupe.set(false);
    }
  }
}
