import { ChangeDetectionStrategy, Component, OnChanges, inject, input, output, signal } from '@angular/core';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { ChoixCreneau, FicheRendezVous, libelleRendezVous } from '../../noyau/rendez-vous/modeles-rendez-vous';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { SelecteurCreneau } from '../../partage/composants/selecteur-creneau/selecteur-creneau';
import { ApiAdminService } from '../noyau/api-admin.service';

/**
 * Rendez-vous d'une commande côté équipe : fixer pendant l'appel de confirmation, déplacer ou annuler. Le client est
 * prévenu par e-mail et l'action est tracée. N'affiche rien pour une commande sans installation.
 */
@Component({
  selector: 'bi-rdv-commande',
  imports: [Bouton, SelecteurCreneau],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .titre { margin: 0; font-size: var(--taille-md); }
    p { margin: 0; }
    .date::first-letter { text-transform: uppercase; }
  `,
  template: `
    @if (fiche(); as f) {
      <section class="adm-carte adm-formulaire" [attr.aria-label]="'Installation de la commande ' + numero()">
        <h2 class="titre">Installation</h2>
        @if (f.rendezVous.statut === 'PREVU') {
          <p class="date"><strong>{{ prevu(f) }}</strong></p>
        } @else {
          <p>Rendez-vous <strong>à fixer</strong>.</p>
        }
        @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
        @if (ouvert()) {
          <bi-selecteur-creneau [jours]="f.creneaux" [duree]="f.rendezVous.dureeCreneaux" [valeur]="choix()" (choisir)="choix.set($event)" />
        }
        <div class="adm-actions">
          @if (ouvert()) {
            @if (choix(); as c) {
              <button biBouton type="button" variante="principal" [disabled]="envoi()" (click)="enregistrer(c)">
                Enregistrer : {{ libelle(c, f.rendezVous.dureeCreneaux) }}
              </button>
            }
            <button biBouton type="button" variante="contour" (click)="basculer()">Fermer</button>
          } @else {
            <button biBouton type="button" variante="contour" (click)="basculer()">
              {{ f.rendezVous.statut === 'PREVU' ? 'Déplacer' : 'Fixer le rendez-vous' }}
            </button>
            @if (f.rendezVous.statut === 'PREVU') {
              <button biBouton type="button" variante="contour" [disabled]="envoi()" (click)="annuler()">Annuler le rendez-vous</button>
            }
          }
        </div>
      </section>
    }
  `,
})
export class RdvCommande implements OnChanges {
  readonly numero = input.required<string>();
  readonly modifie = output<void>();

  private readonly api = inject(ApiAdminService);

  protected readonly fiche = signal<FicheRendezVous | null>(null);
  protected readonly ouvert = signal(false);
  protected readonly choix = signal<ChoixCreneau | null>(null);
  protected readonly envoi = signal(false);
  protected readonly erreur = signal<string | null>(null);
  protected readonly libelle = libelleRendezVous;

  ngOnChanges(): void {
    this.fiche.set(null);
    this.ouvert.set(false);
    this.choix.set(null);
    this.erreur.set(null);
    void this.charger();
  }

  protected prevu(f: FicheRendezVous): string {
    const r = f.rendezVous;
    return r.date && r.creneau ? libelleRendezVous({ date: r.date, creneau: r.creneau }, r.dureeCreneaux) : '';
  }

  protected basculer(): void {
    this.ouvert.update((o) => !o);
    this.choix.set(null);
    this.erreur.set(null);
  }

  protected enregistrer(choix: ChoixCreneau): Promise<void> {
    return this.agir(() => this.api.put(this.url(), choix));
  }

  protected async annuler(): Promise<void> {
    if (!confirm('Annuler ce rendez-vous ? Le client sera prévenu et la commande repassera « à fixer ».')) return;
    await this.agir(() => this.api.supprimer(this.url()));
  }

  private url(): string {
    return `/api/admin/rendez-vous/${encodeURIComponent(this.numero())}`;
  }

  private async charger(): Promise<void> {
    try {
      const fiche = await this.api.get<FicheRendezVous | null>(this.url());
      this.fiche.set(fiche?.rendezVous ? fiche : null);
    } catch {
      // Rôle sans accès aux rendez-vous : le bloc n'apparaît pas
      this.fiche.set(null);
    }
  }

  private async agir(action: () => Promise<unknown>): Promise<void> {
    if (this.envoi()) return;
    this.envoi.set(true);
    this.erreur.set(null);
    try {
      await action();
      this.ouvert.set(false);
      this.choix.set(null);
      await this.charger();
      this.modifie.emit();
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
      this.choix.set(null);
      await this.charger();
    } finally {
      this.envoi.set(false);
    }
  }
}
