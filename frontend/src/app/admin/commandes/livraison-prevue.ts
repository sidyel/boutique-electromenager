import { ChangeDetectionStrategy, Component, OnInit, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { jourLisible } from '../../fonctionnalites/commande/page-suivi/suivi-statuts';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { ApiAdminService } from '../noyau/api-admin.service';

interface FicheLivraison {
  date: string | null;
  fixee: boolean;
  avecRendezVous: boolean;
}

/**
 * Date de livraison prévue d'une commande sans installation : estimée depuis la confirmation (délai de la zone), que
 * l'équipe peut fixer ou déplacer. Le client est prévenu par e-mail. Avec une installation, la date se règle dans le
 * bloc « Installation » : ce bloc-ci n'affiche alors rien.
 */
@Component({
  selector: 'bi-livraison-prevue',
  imports: [FormsModule, Bouton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `.titre { margin: 0; font-size: var(--taille-md); } p { margin: 0; } .saisie-date { max-width: 16rem; }`,
  template: `
    @if (fiche(); as f) {
      @if (!f.avecRendezVous) {
        <section class="adm-carte adm-formulaire" aria-labelledby="titre-livraison-prevue">
          <h2 class="titre" id="titre-livraison-prevue">Livraison prévue</h2>
          @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
          @if (f.date) {
            <p><strong>{{ jour(f.date) }}</strong> · {{ f.fixee ? 'fixée par l’équipe' : 'estimée (délai de la zone depuis la confirmation)' }}</p>
          } @else {
            <p>Pas encore de date : elle est estimée à la confirmation de la commande.</p>
          }
          <label class="adm-etiquette saisie-date">Date de livraison
            <input class="adm-saisie" type="date" name="livraison-prevue" [ngModel]="saisie()" (ngModelChange)="saisie.set($event)" />
          </label>
          <div class="adm-actions">
            <button biBouton type="button" variante="contour" [disabled]="occupe() || !saisie()" (click)="enregistrer(saisie())">Enregistrer la date</button>
            @if (f.fixee) {
              <button biBouton type="button" variante="fantome" [disabled]="occupe()" (click)="enregistrer(null)">Revenir à l’estimation</button>
            }
          </div>
        </section>
      }
    }
  `,
})
export class LivraisonPrevue implements OnInit {
  readonly numero = input.required<string>();
  private readonly api = inject(ApiAdminService);

  protected readonly fiche = signal<FicheLivraison | null>(null);
  protected readonly saisie = signal('');
  protected readonly erreur = signal<string | null>(null);
  protected readonly occupe = signal(false);
  protected readonly jour = jourLisible;

  ngOnInit(): void {
    void this.charger();
  }

  private url(): string {
    return `/api/admin/rendez-vous/${encodeURIComponent(this.numero())}/livraison`;
  }

  private async charger(): Promise<void> {
    try {
      const f = await this.api.get<FicheLivraison>(this.url());
      this.fiche.set(f);
      this.saisie.set(f.fixee && f.date ? f.date : '');
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  protected async enregistrer(date: string | null): Promise<void> {
    this.occupe.set(true);
    this.erreur.set(null);
    try {
      await this.api.put(this.url(), { date });
      await this.charger();
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.occupe.set(false);
    }
  }
}
