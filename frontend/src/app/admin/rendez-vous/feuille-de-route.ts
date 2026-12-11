import { DOCUMENT } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit, inject, input, signal } from '@angular/core';
import { RouterLink } from '@angular/router';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { libelleDate } from '../../noyau/rendez-vous/modeles-rendez-vous';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';
import { FeuilleRoute } from './modeles-admin-rdv';
import { libelleDuree } from '../../noyau/rendez-vous/modeles-rendez-vous';

/**
 * Journée d'un technicien à imprimer ou enregistrer en PDF (fonction « Imprimer » du navigateur, sans dépendance) :
 * ordre des interventions, adresses, téléphones, prestations, montants à encaisser et tarif des suppléments.
 */
@Component({
  selector: 'bi-feuille-de-route',
  imports: [RouterLink, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    h2, h3 { margin: 0; font-size: var(--taille-md); }
    p { margin: 0; overflow-wrap: anywhere; }
    ul { margin: 0; padding-inline-start: var(--espace-4); }
    .titre-jour::first-letter { text-transform: uppercase; }
    .intervention { display: grid; gap: var(--espace-2); padding-block: var(--espace-3); border-top: 2px solid var(--couleur-texte); break-inside: avoid; }
    .telephone { font-family: var(--police-mono); display: inline-flex; align-items: center; min-height: 2.75rem; }
    .notes { height: 4rem; border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); padding: var(--espace-1); }
    table { border-collapse: collapse; width: 100%; max-width: 32rem; }
    td { border-bottom: 1px solid var(--couleur-bordure); padding: var(--espace-1) var(--espace-2); }
    @media print {
      .sans-impression { display: none; }
      .telephone { min-height: 0; }
    }
  `,
  template: `
    <main class="conteneur adm-page">
      <p class="sans-impression"><a class="adm-lien" routerLink="/admin/planning">← Planning des techniciens</a></p>
      @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
      @if (feuille(); as f) {
        <h1 class="adm-titre">Feuille de route : {{ f.technicien }}</h1>
        <p class="titre-jour">{{ jour(f.date) }}</p>
        <p class="sans-impression"><button biBouton type="button" (click)="imprimer()">Imprimer ou enregistrer en PDF</button></p>

        @for (i of f.interventions; track i.numero; let rang = $index) {
          <section class="intervention">
            <h2>{{ rang + 1 }}. {{ i.dureeCreneaux > 1 ? duree(i.dureeCreneaux) : i.creneau === 'MATIN' ? 'Matin' : 'Après-midi' }} · {{ i.numero }}</h2>
            <p><strong>{{ i.client }}</strong>@if (i.telephone) { · <a class="telephone" [href]="'tel:' + i.telephone">{{ i.telephone }}</a> }</p>
            <p>{{ i.adresse }} ({{ i.zone }})</p>
            <h3>Appareils</h3>
            <ul>@for (a of i.appareils; track $index) { <li>{{ a.quantite }} × {{ a.nom }}@if (a.variante) { · {{ a.variante }} }</li> }</ul>
            <h3>Prestations</h3>
            <ul>@for (p of i.prestations; track $index) { <li>{{ p.quantite }} × {{ p.nom }}@if (p.inclus) { — inclus : {{ p.inclus }} }</li> }</ul>
            @if (i.supplements.length) {
              <h3>{{ i.surDevis ? 'Suppléments prévus au devis' : 'Suppléments déjà notés' }}</h3>
              <ul>@for (s of i.supplements; track $index) { <li>{{ s.quantite }} × {{ s.nom }} : {{ s.total | prixFcfa }}</li> }</ul>
            }
            <p><strong>À encaisser : {{ i.aEncaisser | prixFcfa }}</strong>@if (!i.confirmee) { · commande à confirmer avant de partir }</p>
            <div class="notes">Notes :</div>
          </section>
        } @empty {
          <p class="adm-info">Aucune intervention ce jour-là.</p>
        }

        @if (f.tarifSupplements.length) {
          <h2>Tarif des suppléments</h2>
          <table>
            <tbody>
              @for (s of f.tarifSupplements; track s.id) { <tr><td>{{ s.nom }}</td><td>{{ s.prix | prixFcfa }} / {{ s.unite }}</td></tr> }
            </tbody>
          </table>
        }
      }
    </main>
  `,
})
export class FeuilleDeRoute implements OnInit {
  protected readonly duree = libelleDuree;
  /** Paramètres `?technicien=&date=`. */
  readonly technicien = input.required<string>();
  readonly date = input.required<string>();

  private readonly api = inject(ApiAdminService);
  private readonly document = inject(DOCUMENT);
  protected readonly feuille = signal<FeuilleRoute | null>(null);
  protected readonly erreur = signal<string | null>(null);
  protected readonly jour = libelleDate;

  async ngOnInit(): Promise<void> {
    try {
      const url = `/api/admin/rendez-vous/planning/feuille-de-route?technicien=${encodeURIComponent(this.technicien())}&date=${encodeURIComponent(this.date())}`;
      this.feuille.set(await this.api.get<FeuilleRoute>(url));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  protected imprimer(): void {
    this.document.defaultView?.print();
  }
}
