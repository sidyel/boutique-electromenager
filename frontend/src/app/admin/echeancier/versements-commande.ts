import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit, inject, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { EtatEcheancier, LigneEcheance } from '../../noyau/echeancier/modeles-echeancier';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';

const MOYENS: [string, string][] = [
  ['WAVE', 'Wave'],
  ['ORANGE_MONEY', 'Orange Money'],
  ['ESPECES', 'Espèces'],
  ['VIREMENT', 'Virement'],
];

/** Commande payée en plusieurs fois : versements reçus et à recevoir, saisie d'un versement, prolongation, annulation. */
@Component({
  selector: 'bi-versements-commande',
  imports: [FormsModule, DatePipe, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrls: ['../admin.scss'],
  template: `
    <section class="adm-carte adm-formulaire" aria-labelledby="titre-versements">
      <h2 id="titre-versements">Versements</h2>
      @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
      @if (etat(); as x) {
        <p>Total {{ x.total | prixFcfa }} · versé {{ x.verse | prixFcfa }} · <strong>reste {{ x.resteDu | prixFcfa }}</strong></p>
        @if (x.retardATraiter) { <p class="adm-alerte">Retard à traiter : appeler le client, puis prolonger ou annuler.</p> }
        @for (v of x.versements; track v.id) {
          <p class="meta">{{ v.libelle }} · {{ v.montant | prixFcfa }} ·
            @if (v.statut === 'PAYEE') { reçu le {{ v.datePaiement | date: 'dd/MM/yyyy' }} ({{ v.moyen }}{{ v.reference ? ', ' + v.reference : '' }}) · {{ v.recu }} }
            @else if (v.statut === 'REGLEE_SUR_PLACE') { réglé sur place }
            @else if (v.statut === 'ANNULEE') { annulé }
            @else { {{ v.enRetard ? 'EN RETARD · ' : '' }}échéance {{ v.date ? (v.date | date: 'dd/MM/yyyy') : 'à la livraison' }} }
          </p>
        }
        @if (prochain(x); as p) {
          <form class="adm-formulaire" (ngSubmit)="enregistrer(p)">
            <h3 style="margin: 0">Enregistrer le versement « {{ p.libelle }} » ({{ p.montant | prixFcfa }})</h3>
            <div class="grille">
              <label class="adm-etiquette">Moyen
                <select class="adm-saisie" name="moyen" [(ngModel)]="moyen">
                  @for (m of moyens; track m[0]) { <option [value]="m[0]">{{ m[1] }}</option> }
                </select>
              </label>
              <label class="adm-etiquette">Référence de transaction{{ moyen === 'ESPECES' ? ' (facultative)' : '' }}
                <input class="adm-saisie" name="reference" maxlength="100" autocomplete="off" [(ngModel)]="reference" />
              </label>
            </div>
            <div class="adm-actions"><button biBouton type="submit" [disabled]="occupe()">Enregistrer le versement</button></div>
          </form>
        }
        @if (x.retardATraiter && p2(x); as r) {
          <form class="adm-formulaire" (ngSubmit)="prolonger(r)">
            <h3 style="margin: 0">Prolonger l’échéance « {{ r.libelle }} »</h3>
            <div class="grille">
              <label class="adm-etiquette">Nouvelle date
                <input class="adm-saisie" type="date" name="date" required [(ngModel)]="nouvelleDate" />
              </label>
              <label class="adm-etiquette">Motif
                <input class="adm-saisie" name="motifProlongation" maxlength="300" required [(ngModel)]="motif" />
              </label>
            </div>
            <div class="adm-actions"><button biBouton type="submit" variante="contour" [disabled]="occupe()">Prolonger</button></div>
          </form>
        }
        @if (x.verse > 0 && x.resteDu > 0) {
          <form class="adm-formulaire" (ngSubmit)="annuler()">
            <h3 style="margin: 0">Annuler et rembourser</h3>
            <p class="meta">Le client récupère {{ x.verse | prixFcfa }}{{ x.fraisDossier ? ' moins ' + (x.fraisDossier | prixFcfa) + ' de frais de dossier' : '' }} :
              le remboursement apparaît dans « Remboursements à faire ».</p>
            <label class="adm-etiquette">Motif
              <input class="adm-saisie" name="motifAnnulation" maxlength="300" required [(ngModel)]="motifAnnulation" />
            </label>
            <div class="adm-actions"><button biBouton type="submit" variante="danger" [disabled]="occupe()">Annuler la commande</button></div>
          </form>
        }
      }
    </section>
  `,
})
export class VersementsCommande implements OnInit {
  readonly numero = input.required<string>();
  /** Un versement peut confirmer la commande, une annulation la clôt : la fiche se recharge. */
  readonly modifie = output<void>();
  private readonly api = inject(ApiAdminService);

  protected readonly etat = signal<EtatEcheancier | null>(null);
  protected readonly erreur = signal<string | null>(null);
  protected readonly occupe = signal(false);
  protected readonly moyens = MOYENS;
  protected moyen = 'WAVE';
  protected reference = '';
  protected nouvelleDate = '';
  protected motif = '';
  protected motifAnnulation = '';

  ngOnInit(): void {
    this.api.get<EtatEcheancier>(this.url()).then(
      (e) => this.etat.set(e),
      (e) => this.erreur.set(lireErreur(e).message),
    );
  }

  protected prochain(x: EtatEcheancier): LigneEcheance | null {
    return x.versements.find((v) => v.id === x.prochainId) ?? null;
  }

  /** L'échéance en retard à prolonger : la première impayée dont la date est passée. */
  protected p2(x: EtatEcheancier): LigneEcheance | null {
    return x.versements.find((v) => v.statut === 'A_PAYER' && v.enRetard) ?? null;
  }

  private url(): string {
    return `/api/admin/commandes/${encodeURIComponent(this.numero())}/echeancier`;
  }

  protected enregistrer(p: LigneEcheance): Promise<void> {
    return this.executer(async () =>
      this.etat.set(await this.api.post<EtatEcheancier>(`${this.url()}/versements`, {
        echeanceId: p.id,
        moyen: this.moyen,
        reference: this.reference.trim() || null,
      })),
    ).then(() => {
      this.reference = '';
    });
  }

  protected prolonger(r: LigneEcheance): Promise<void> {
    return this.executer(async () => {
      await this.api.post(`${this.url()}/prolongation`, { echeanceId: r.id, nouvelleDate: this.nouvelleDate, motif: this.motif.trim() });
      this.etat.set(await this.api.get<EtatEcheancier>(this.url()));
    });
  }

  protected annuler(): Promise<void> {
    return this.executer(async () => {
      await this.api.post(`${this.url()}/annulation`, { motif: this.motifAnnulation.trim() });
      this.etat.set(await this.api.get<EtatEcheancier>(this.url()));
    });
  }

  private async executer(action: () => Promise<void>): Promise<void> {
    this.erreur.set(null);
    this.occupe.set(true);
    try {
      await action();
      this.modifie.emit();
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.occupe.set(false);
    }
  }
}
