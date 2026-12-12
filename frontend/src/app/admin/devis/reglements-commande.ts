import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit, inject, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';

export interface EtatReglements {
  total: number;
  regle: number;
  resteDu: number;
  reglements: { id: number; nature: string; montant: number; moyen: string; reference: string | null; auteur: string; date: string }[];
  stockAReserver: { ligneId: number; designation: string; quantite: number; stock: number }[];
}

const MOYENS: Record<string, string> = {
  ESPECES: 'Espèces',
  VIREMENT: 'Virement',
  WAVE: 'Wave',
  ORANGE_MONEY: 'Orange Money',
};

/** Commande issue d'un devis : acompte et solde saisis à la main, produits restant à réserver. */
@Component({
  selector: 'bi-reglements-commande',
  imports: [FormsModule, DatePipe, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrls: ['../admin.scss', './devis.scss'],
  template: `
    <section class="adm-carte adm-formulaire" aria-labelledby="titre-reglements">
      <h2 id="titre-reglements">Versements du devis</h2>
      @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
      @if (etat(); as x) {
        <p>Total {{ x.total | prixFcfa }} · versé {{ x.regle | prixFcfa }} · <strong>reste {{ x.resteDu | prixFcfa }}</strong></p>
        @for (r of x.reglements; track r.id) {
          <p class="meta">{{ r.date | date: 'dd/MM/yyyy' }} · {{ r.nature === 'ACOMPTE' ? 'Acompte' : r.nature === 'SOLDE' ? 'Solde' : 'Visite déduite' }} ·
            {{ r.montant | prixFcfa }} · {{ moyens[r.moyen] }}{{ r.reference ? ' (' + r.reference + ')' : '' }} · {{ r.auteur }}</p>
        }
        @if (x.stockAReserver.length) {
          <div class="adm-alerte">
            @for (p of x.stockAReserver; track p.ligneId) {
              <p class="meta">À réserver : {{ p.quantite }} × {{ p.designation }} (stock actuel {{ p.stock }})</p>
            }
            <button biBouton type="button" variante="contour" (click)="reserver()">Réserver le stock</button>
          </div>
        }
        @if (x.resteDu > 0) {
          <form class="adm-formulaire" (ngSubmit)="enregistrer()">
            <div class="grille">
              <label class="adm-etiquette">Nature
                <select class="adm-saisie" name="nature" [(ngModel)]="nature">
                  <option value="ACOMPTE">Acompte</option>
                  <option value="SOLDE">Solde</option>
                </select>
              </label>
              <label class="adm-etiquette">Montant (FCFA)
                <input class="adm-saisie" name="montant" type="number" inputmode="numeric" min="1" [max]="x.resteDu" required [(ngModel)]="montant" />
              </label>
              <label class="adm-etiquette">Moyen
                <select class="adm-saisie" name="moyen" [(ngModel)]="moyen">
                  @for (m of listeMoyens; track m[0]) { <option [value]="m[0]">{{ m[1] }}</option> }
                </select>
              </label>
              <label class="adm-etiquette">Référence{{ moyen === 'ESPECES' ? ' (facultative)' : '' }}
                <input class="adm-saisie" name="reference" maxlength="100" autocomplete="off" [(ngModel)]="reference" />
              </label>
            </div>
            <div class="adm-actions"><button biBouton type="submit">Enregistrer le versement</button></div>
          </form>
        }
      }
    </section>
  `,
})
export class ReglementsCommande implements OnInit {
  readonly numero = input.required<string>();
  /** Un versement peut confirmer la commande : la fiche se recharge. */
  readonly modifie = output<void>();
  private readonly api = inject(ApiAdminService);

  protected readonly etat = signal<EtatReglements | null>(null);
  protected readonly erreur = signal<string | null>(null);
  protected readonly moyens = MOYENS;
  protected readonly listeMoyens = Object.entries(MOYENS);

  protected nature = 'ACOMPTE';
  protected montant: number | null = null;
  protected moyen = 'WAVE';
  protected reference = '';

  ngOnInit(): void {
    this.api.get<EtatReglements>(this.url()).then(
      (e) => this.etat.set(e),
      (e) => this.erreur.set(lireErreur(e).message),
    );
  }

  protected enregistrer(): Promise<void> {
    return this.executer(async () => {
      const etat = await this.api.post<EtatReglements>(this.url(), {
        nature: this.nature,
        montant: this.montant,
        moyen: this.moyen,
        reference: this.reference.trim() || null,
      });
      this.montant = null;
      this.reference = '';
      return etat;
    });
  }

  protected reserver(): Promise<void> {
    return this.executer(() => this.api.post<EtatReglements>(`/api/admin/commandes/${this.numero()}/reservation-stock`));
  }

  private url(): string {
    return `/api/admin/commandes/${this.numero()}/reglements`;
  }

  private async executer(action: () => Promise<EtatReglements>): Promise<void> {
    this.erreur.set(null);
    try {
      this.etat.set(await action());
      this.modifie.emit();
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }
}
