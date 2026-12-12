import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';

import { lireErreur } from '../../../noyau/auth/erreurs-api';
import { LIBELLES_OBJET, LIBELLES_STATUT, LigneSav } from '../../../noyau/sav/modeles-sav';
import { SavService } from '../../../noyau/sav/sav.service';
import { SeoService } from '../../../noyau/seo/seo.service';
import { Bouton } from '../../../partage/composants/bouton/bouton';

/** « Après-vente » : mes demandes, et l'accès à une nouvelle demande. */
@Component({
  selector: 'bi-liste-sav',
  imports: [RouterLink, Bouton, DatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../espace.scss',
  template: `
    <h1 class="espace__titre">Après-vente</h1>
    <p class="auth__intro">
      Un problème avec un appareil acheté chez nous ? Indiquez-le ici : vous voyez tout de suite si c’est couvert par la garantie
      ou payant, avant d’envoyer.
    </p>
    <a biBouton routerLink="/compte/sav/nouvelle">Nouvelle demande</a>

    @if (erreur()) {
      <p class="auth__erreur" role="alert">{{ erreur() }}</p>
    }
    <ul class="espace__liste">
      @for (d of demandes(); track d.id) {
        <li>
          <a [routerLink]="['/compte/sav', d.id]">
            <strong>{{ d.appareil || objets[d.objet] }}</strong> · commande {{ d.commande }}<br />
            {{ statuts[d.statut] }}@if (d.payante) { · intervention payante } · {{ d.dateCreation | date: 'd MMM y' : undefined : 'fr' }}
          </a>
        </li>
      } @empty {
        @if (chargee()) {
          <li class="espace__aide">Aucune demande pour le moment.</li>
        }
      }
    </ul>
  `,
})
export class ListeSav implements OnInit {
  private readonly service = inject(SavService);

  protected readonly objets = LIBELLES_OBJET;
  protected readonly statuts = LIBELLES_STATUT;
  protected readonly demandes = signal<LigneSav[]>([]);
  protected readonly chargee = signal(false);
  protected readonly erreur = signal<string | null>(null);

  constructor() {
    inject(SeoService).definirPage({ titre: 'Après-vente', indexable: false });
  }

  async ngOnInit(): Promise<void> {
    try {
      this.demandes.set(await this.service.lister());
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.chargee.set(true);
    }
  }
}
