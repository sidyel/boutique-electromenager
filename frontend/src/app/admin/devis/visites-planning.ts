import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, effect, inject, input, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';

import { ApiAdminService } from '../noyau/api-admin.service';
import { Visite } from './modeles-admin-devis';

/** Visites techniques des jours affichés au planning : elles occupent les mêmes créneaux que les poses. */
@Component({
  selector: 'bi-visites-planning',
  imports: [DatePipe, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrls: ['../admin.scss', './devis.scss'],
  template: `
    @if (visites().length) {
      <section class="adm-carte adm-formulaire" aria-labelledby="titre-visites">
        <h2 id="titre-visites">Visites pour devis</h2>
        <ul class="liste">
          @for (v of visites(); track v.id) {
            <li>
              <a class="ligne" [routerLink]="['/admin/devis/demandes', v.demandeId]">
                <span class="ligne__tete"><span>{{ v.date | date: 'EEE dd/MM' }} {{ v.creneau === 'MATIN' ? 'matin' : 'après-midi' }} · {{ v.nom }}</span><span>{{ v.technicien ?? 'À affecter' }}</span></span>
                <span class="meta">{{ v.reference }} · {{ v.zone }} · {{ v.adresse }}</span>
              </a>
            </li>
          }
        </ul>
      </section>
    }
  `,
})
export class VisitesPlanning {
  readonly du = input.required<string>();
  readonly jours = input.required<number>();
  private readonly api = inject(ApiAdminService);

  protected readonly visites = signal<Visite[]>([]);

  constructor() {
    effect(() => {
      const du = this.du();
      const jours = this.jours();
      untracked(() => void this.charger(du, jours));
    });
  }

  private async charger(du: string, jours: number): Promise<void> {
    const fin = new Date(`${du}T00:00:00Z`);
    fin.setUTCDate(fin.getUTCDate() + jours - 1);
    try {
      this.visites.set((await this.api.get<Visite[]>('/api/admin/visites', { du, au: fin.toISOString().slice(0, 10) })) ?? []);
    } catch {
      this.visites.set([]);
    }
  }
}
