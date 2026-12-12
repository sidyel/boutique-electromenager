import { DatePipe } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { firstValueFrom } from 'rxjs';

import { Visite } from '../admin/devis/modeles-admin-devis';
import { lireErreur } from '../noyau/auth/erreurs-api';
import { Bouton } from '../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../partage/pipes/prix-fcfa.pipe';

const URL = '/api/technicien/visites';

/** Visites techniques à faire pour un devis : coordonnées, itinéraire et compte rendu (connexion nécessaire). */
@Component({
  selector: 'bi-visites-technicien',
  imports: [DatePipe, FormsModule, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: './technicien.scss',
  template: `
    @if (visites().length) {
      <h2>Visites pour devis</h2>
      @if (erreur(); as e) { <p class="tec-bandeau tec-bandeau--erreur" role="alert">{{ e }}</p> }
      @for (v of visites(); track v.id) {
        <div class="tec-bandeau">
          <p><strong>{{ v.nom }}</strong> · {{ v.date | date: 'EEEE dd/MM' }}, {{ v.creneau === 'MATIN' ? 'matin' : 'après-midi' }}</p>
          <p class="tec-secondaire">{{ v.reference }} · {{ v.adresse }} ({{ v.zone }})</p>
          <p class="tec-secondaire">
            {{ v.prix === 0 ? 'Visite gratuite' : 'Visite ' + (v.prix | prixFcfa) + (v.regleLe ? ', déjà réglée' : ', à régler au bureau') }}
          </p>
          <div class="tec-actions">
            <a biBouton variante="contour" [href]="'tel:' + v.telephone">Appeler</a>
          </div>
          <label>Compte rendu (mesures, état du local)
            <textarea rows="3" [name]="'cr-' + v.id" [(ngModel)]="comptesRendus[v.id]"></textarea>
          </label>
          <button biBouton type="button" (click)="terminer(v)">Visite faite</button>
        </div>
      }
    }
  `,
  styles: `
    h2 { font-size: var(--taille-lg); }
    label { display: grid; gap: var(--espace-1); }
    textarea { width: 100%; font: inherit; font-size: var(--taille-base); padding: var(--espace-2); }
  `,
})
export class VisitesTechnicien implements OnInit {
  private readonly http = inject(HttpClient);

  protected readonly visites = signal<Visite[]>([]);
  protected readonly erreur = signal<string | null>(null);
  protected comptesRendus: Record<number, string> = {};

  ngOnInit(): void {
    void this.charger();
  }

  protected async terminer(v: Visite): Promise<void> {
    const texte = (this.comptesRendus[v.id] ?? '').trim();
    if (!texte) {
      this.erreur.set('Écrivez le compte rendu avant de terminer la visite.');
      return;
    }
    this.erreur.set(null);
    try {
      await firstValueFrom(this.http.post(`${URL}/${v.id}/compte-rendu`, { texte }));
      await this.charger();
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  private async charger(): Promise<void> {
    try {
      this.visites.set((await firstValueFrom(this.http.get<Visite[]>(URL))) ?? []);
    } catch {
      // Hors réseau : la tournée des poses reste utilisable, les visites reviendront avec la connexion
    }
  }
}
