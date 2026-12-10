import { ChangeDetectionStrategy, Component, OnChanges, computed, inject, input, output, signal } from '@angular/core';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { ApiAdminService } from '../noyau/api-admin.service';
import { Candidat } from './modeles-admin-rdv';

/**
 * Choix du technicien d'un rendez-vous : les libres et compétents d'abord (zone couverte, puis le moins chargé). Les
 * autres restent visibles avec la raison ; seul un manque de compétence peut être forcé, après confirmation.
 */
@Component({
  selector: 'bi-affectation-technicien',
  imports: [Bouton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .titre { margin: 0; font-size: var(--taille-md); }
    .liste { list-style: none; margin: 0; padding: 0; }
    .candidat { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: var(--espace-2); padding-block: var(--espace-2); border-bottom: 1px solid var(--couleur-bordure); }
    .candidat p { margin: 0; overflow-wrap: anywhere; }
    .raison { color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); }
  `,
  template: `
    <h3 class="titre">Technicien</h3>
    @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
    @if (aForcer(); as demande) {
      <div class="adm-erreur" role="alert">{{ demande.message }}</div>
      <div class="adm-actions">
        <button biBouton type="button" [disabled]="envoi()" (click)="affecter(demande.id, true)">Affecter quand même</button>
        <button biBouton type="button" variante="contour" (click)="aForcer.set(null)">Choisir un autre technicien</button>
      </div>
    }
    @if (verrouille()) { <p class="raison">L’intervention a commencé : le technicien ne change plus.</p> }
    <ul class="liste">
      @for (c of affiches(); track c.id) {
        <li class="candidat">
          <div>
            <p><strong>{{ c.nom }}</strong>@if (c.id === technicienId()) { · affecté }</p>
            <p class="raison">{{ raison(c) }}</p>
          </div>
          @if (verrouille()) {
          } @else if (c.id === technicienId()) {
            <button biBouton type="button" variante="contour" [disabled]="envoi()" (click)="affecter(null)">Retirer</button>
          } @else if (!c.absent && !c.occupePar) {
            <button biBouton type="button" [variante]="c.propose ? 'principal' : 'contour'" [disabled]="envoi()"
              [attr.aria-label]="'Affecter ' + c.nom" (click)="affecter(c.id)">Affecter</button>
          }
        </li>
      } @empty {
        @if (!verrouille()) { <li class="raison">{{ charge() ? 'Aucun technicien actif : invitez-en un dans « Équipe ».' : 'Chargement…' }}</li> }
      }
    </ul>
    @if (!verrouille() && candidats().length && !proposes()) { <p class="raison">Personne n’est à la fois libre et compétent sur ce créneau.</p> }
  `,
})
export class AffectationTechnicien implements OnChanges {
  readonly numero = input.required<string>();
  readonly technicienId = input<number | null>(null);
  /** Intervention commencée : le technicien ne change plus. */
  readonly verrouille = input(false);
  /** Change quand le rendez-vous change de créneau : les suggestions sont relues. */
  readonly creneau = input('');
  readonly modifie = output<void>();

  private readonly api = inject(ApiAdminService);
  protected readonly candidats = signal<Candidat[]>([]);
  protected readonly charge = signal(false);
  protected readonly envoi = signal(false);
  protected readonly erreur = signal<string | null>(null);
  protected readonly aForcer = signal<{ id: number; message: string } | null>(null);
  /** Intervention commencée : seul celui qui s'en occupe reste affiché. */
  protected readonly affiches = computed(() =>
    this.verrouille() ? this.candidats().filter((c) => c.id === this.technicienId()) : this.candidats(),
  );
  protected readonly proposes = computed(() => this.candidats().filter((c) => c.propose).length);

  ngOnChanges(): void {
    this.aForcer.set(null);
    void this.charger();
  }

  protected raison(c: Candidat): string {
    const details = [c.couvreZone ? 'couvre la zone' : 'hors de ses zones', `${c.interventionsDuJour} intervention(s) ce jour`];
    if (c.absent) details.unshift('Absent ce jour-là');
    if (c.occupePar) details.unshift(`Déjà pris sur ce créneau (${c.occupePar})`);
    if (c.competencesManquantes.length) details.unshift(`Sans la compétence : ${c.competencesManquantes.join(', ')}`);
    return details.join(' · ');
  }

  protected async affecter(technicienId: number | null, forcer = false): Promise<void> {
    if (this.envoi()) return;
    this.envoi.set(true);
    this.erreur.set(null);
    try {
      await this.api.put(`${this.url()}/technicien`, { technicienId, forcer });
      this.aForcer.set(null);
      this.modifie.emit();
      await this.charger();
    } catch (e) {
      const lue = lireErreur(e);
      if (technicienId !== null && lue.code === 'COMPETENCE_MANQUANTE') {
        this.aForcer.set({ id: technicienId, message: lue.message });
      } else {
        this.aForcer.set(null);
        this.erreur.set(lue.message);
        await this.charger();
      }
    } finally {
      this.envoi.set(false);
    }
  }

  private url(): string {
    return `/api/admin/rendez-vous/${encodeURIComponent(this.numero())}`;
  }

  private async charger(): Promise<void> {
    try {
      this.candidats.set(await this.api.get<Candidat[]>(`${this.url()}/suggestions`));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.charge.set(true);
    }
  }
}
