import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit, inject, input, signal } from '@angular/core';
import { RouterLink } from '@angular/router';

import { lireErreur } from '../../../noyau/auth/erreurs-api';
import { DetailSav as Detail, LIBELLES_OBJET, LIBELLES_STATUT } from '../../../noyau/sav/modeles-sav';
import { SavService } from '../../../noyau/sav/sav.service';
import { SeoService } from '../../../noyau/seo/seo.service';
import { PrixFcfaPipe } from '../../../partage/pipes/prix-fcfa.pipe';

/** Une demande : statut, garantie, passage prévu, motif d'un refus, messages de l'équipe. */
@Component({
  selector: 'bi-detail-sav',
  imports: [RouterLink, DatePipe, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../espace.scss',
  template: `
    <a class="espace__retour" routerLink="/compte/sav">← Mes demandes</a>
    @if (erreur()) {
      <p class="auth__erreur" role="alert">{{ erreur() }}</p>
    }
    @if (d(); as d) {
      <h1 class="espace__titre">{{ d.appareil || objets[d.objet] }}</h1>
      <p class="espace__aide">Commande {{ d.commande }} · ouverte le {{ d.dateCreation | date: 'd MMMM y' : undefined : 'fr' }}</p>
      <p><strong>{{ statuts[d.statut] }}</strong></p>
      @if (d.passage; as p) {
        <p>Un technicien passera le {{ p.date | date: 'EEEE d MMMM y' : undefined : 'fr' }}, {{ p.creneau === 'MATIN' ? 'le matin' : 'l’après-midi' }}.</p>
      }
      @if (d.garantie) {
        <p>
          @if (d.payante) {
            Intervention payante@if (d.montantEstime) { : déplacement {{ d.montantEstime | prixFcfa }}, réglé au technicien sur place }.
          } @else {
            Couverte par la garantie@if (d.garantieJusquAu) { jusqu’au {{ d.garantieJusquAu | date: 'd MMMM y' : undefined : 'fr' }} } : intervention gratuite.
          }
        </p>
      }
      @if (d.motifRefus) {
        <p class="auth__erreur">Demande refusée. Motif : {{ d.motifRefus }}</p>
      }
      <h2 class="espace__sous-titre">Votre description</h2>
      <p>{{ d.description }}</p>
      @if (d.photos.length) {
        <div class="photos">
          @for (p of d.photos; track p) { <a [href]="p" target="_blank" rel="noopener"><img [src]="p" alt="Photo envoyée avec la demande" width="96" height="96" loading="lazy" /></a> }
        </div>
      }
      @if (d.messages.length) {
        <h2 class="espace__sous-titre">Messages</h2>
        <ul class="espace__liste">
          @for (m of d.messages; track m.date) {
            <li><strong>{{ m.auteur }}</strong> · {{ m.date | date: 'd MMM, HH:mm' : undefined : 'fr' }}<br />{{ m.contenu }}</li>
          }
        </ul>
      }
    }
  `,
  styles: `
    .photos { display: flex; flex-wrap: wrap; gap: var(--espace-2); }
    .photos img { object-fit: cover; }
  `,
})
export class DetailSav implements OnInit {
  private readonly service = inject(SavService);

  readonly id = input.required<string>();
  protected readonly objets = LIBELLES_OBJET;
  protected readonly statuts = LIBELLES_STATUT;
  protected readonly d = signal<Detail | null>(null);
  protected readonly erreur = signal<string | null>(null);

  constructor() {
    inject(SeoService).definirPage({ titre: 'Demande d’après-vente', indexable: false });
  }

  async ngOnInit(): Promise<void> {
    try {
      this.d.set(await this.service.lire(Number(this.id())));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }
}
