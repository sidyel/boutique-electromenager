import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { SeoService } from '../../noyau/seo/seo.service';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';
import { LIBELLES_STATUTS, PageCommandes, StatutCommande } from './modeles-commande';

/** Liste des commandes par statut (écran de bureau et de téléphone : chaque ligne devient une fiche sous 48 rem). */
@Component({
  selector: 'bi-commandes',
  imports: [FormsModule, DatePipe, RouterLink, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  template: `
    <section class="conteneur adm-page">
      <h1 class="adm-titre">Commandes</h1>
      <div class="adm-actions" style="margin-bottom: var(--espace-4)">
        <label class="adm-etiquette">Statut
          <select class="adm-saisie" name="statut" [ngModel]="statut()" (ngModelChange)="changerStatut($event)">
            @for (s of statuts; track s) { <option [value]="s">{{ libelle(s) }}</option> }
          </select>
        </label>
        <a biBouton variante="secondaire" routerLink="/admin/commandes/a-confirmer" style="align-self: flex-end">Écran de confirmation</a>
      </div>
      @if (erreur()) { <p class="adm-erreur" role="alert">{{ erreur() }}</p> }
      <div class="adm-tableau-conteneur">
        <table class="adm-tableau adm-tableau--fiches">
          <thead><tr><th>Commande</th><th>Client</th><th>Date</th><th>Paiement</th><th>Total</th></tr></thead>
          <tbody>
            @for (c of page()?.elements ?? []; track c.numero) {
              <tr>
                <td data-libelle="Commande"><a [routerLink]="['/admin/commandes', c.numero]" class="adm-mono">{{ c.numero }}</a></td>
                <td data-libelle="Client">{{ c.nomClient || '—' }}<br /><span class="adm-mono">{{ c.telephone }}</span></td>
                <td data-libelle="Date">{{ c.dateCreation | date: 'dd/MM/yyyy HH:mm' }}</td>
                <td data-libelle="Paiement">{{ c.modePaiement === 'A_LA_LIVRAISON' ? 'À la livraison' : c.modePaiement === 'SUR_DEVIS' ? 'Sur devis' : c.modePaiement === 'ACOMPTE_SOLDE' ? 'Acompte + solde' : c.modePaiement === 'ECHELONNE' ? 'En plusieurs fois' : 'En ligne' }}</td>
                <td data-libelle="Total">{{ c.total | prixFcfa }}</td>
              </tr>
            } @empty {
              <tr><td colspan="5">Aucune commande avec ce statut.</td></tr>
            }
          </tbody>
        </table>
      </div>
      @if ((page()?.totalPages ?? 0) > 1) {
        <div class="adm-actions" style="margin-top: var(--espace-4)">
          <button biBouton type="button" variante="secondaire" [disabled]="numero() <= 1" (click)="aller(numero() - 1)">Précédent</button>
          <span style="align-self: center">Page {{ numero() }} / {{ page()?.totalPages }}</span>
          <button biBouton type="button" variante="secondaire" [disabled]="numero() >= (page()?.totalPages ?? 1)" (click)="aller(numero() + 1)">Suivant</button>
        </div>
      }
    </section>
  `,
})
export class Commandes implements OnInit {
  private readonly api = inject(ApiAdminService);
  protected readonly statuts = Object.keys(LIBELLES_STATUTS) as StatutCommande[];
  protected readonly statut = signal<StatutCommande>('EN_ATTENTE_CONFIRMATION');
  protected readonly numero = signal(1);
  protected readonly page = signal<PageCommandes | null>(null);
  protected readonly erreur = signal<string | null>(null);

  constructor() {
    inject(SeoService).definirPage({ titre: 'Commandes', indexable: false });
  }

  ngOnInit(): void {
    void this.charger();
  }

  protected libelle(s: StatutCommande): string {
    return LIBELLES_STATUTS[s];
  }

  protected changerStatut(s: StatutCommande): void {
    this.statut.set(s);
    this.numero.set(1);
    void this.charger();
  }

  protected aller(n: number): void {
    this.numero.set(n);
    void this.charger();
  }

  private async charger(): Promise<void> {
    try {
      this.page.set(
        await this.api.get<PageCommandes>('/api/admin/commandes', { statut: this.statut(), page: String(this.numero()), taille: '20' }),
      );
      this.erreur.set(null);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }
}
