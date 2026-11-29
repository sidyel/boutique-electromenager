import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { SeoService } from '../../noyau/seo/seo.service';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';
import { PagePieces, PieceComptable } from './modeles-commande';

/** Paramètres de la requête de recherche : les champs vides ne sont pas envoyés. Fonction pure, testée. */
export function parametresRecherche(
  q: string,
  du: string,
  au: string,
  type: string,
  page: number,
): Record<string, string> {
  const p: Record<string, string> = { page: String(page), taille: '20' };
  if (q.trim()) p['q'] = q.trim();
  if (du) p['du'] = du;
  if (au) p['au'] = au;
  if (type && type !== 'TOUS') p['type'] = type;
  return p;
}

/** Adresse du PDF d'une pièce (la facture et l'avoir n'ont pas la même route). */
export function adressePdf(p: Pick<PieceComptable, 'type' | 'numero'>): string {
  return p.type === 'FACTURE' ? `/api/admin/factures/${p.numero}/pdf` : `/api/admin/avoirs/${p.numero}/pdf`;
}

/** Liste des factures et avoirs : recherche, période, PDF, et export CSV de la période pour le comptable (code TOTP demandé). */
@Component({
  selector: 'bi-factures',
  imports: [FormsModule, DatePipe, RouterLink, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .filtres { display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--espace-3); margin-bottom: var(--espace-4); }
    .totaux { display: flex; flex-wrap: wrap; gap: var(--espace-2) var(--espace-4); margin: 0 0 var(--espace-3); }
    .negatif { color: var(--couleur-danger, var(--couleur-texte)); }
    @media (min-width: 48rem) {
      .filtres { grid-template-columns: minmax(0, 2fr) repeat(3, minmax(0, 1fr)); align-items: end; }
      .filtres__actions { grid-column: 1 / -1; }
    }
  `,
  template: `
    <section class="conteneur adm-page">
      <h1 class="adm-titre">Factures et avoirs</h1>
      <form class="filtres" (ngSubmit)="rechercher()">
        <label class="adm-etiquette">Numéro, commande ou client
          <input class="adm-saisie" name="q" type="search" inputmode="search" autocomplete="off" [(ngModel)]="q" />
        </label>
        <label class="adm-etiquette">Du
          <input class="adm-saisie" name="du" type="date" [(ngModel)]="du" />
        </label>
        <label class="adm-etiquette">Au
          <input class="adm-saisie" name="au" type="date" [(ngModel)]="au" />
        </label>
        <label class="adm-etiquette">Type
          <select class="adm-saisie" name="type" [(ngModel)]="type">
            <option value="TOUS">Factures et avoirs</option>
            <option value="FACTURE">Factures</option>
            <option value="AVOIR">Avoirs</option>
          </select>
        </label>
        <div class="adm-actions filtres__actions">
          <button biBouton type="submit" [chargement]="chargement()">Rechercher</button>
          <button biBouton type="button" variante="secondaire" [disabled]="!du || !au || exportEnCours()" [chargement]="exportEnCours()" (click)="exporter()">Exporter en CSV</button>
        </div>
        <p style="margin: 0; grid-column: 1 / -1"><small>L'export CSV couvre la période choisie (366 jours au plus) et ne contient que le nom du client.
          Votre code d'authentification est demandé.</small></p>
      </form>

      @if (erreur()) { <p class="adm-erreur" role="alert">{{ erreur() }}</p> }
      @if (page(); as p) {
        <p class="totaux">
          <span>{{ p.totalElements }} pièce(s)</span>
          <span>Factures : <strong>{{ p.totalFactures | prixFcfa }}</strong></span>
          <span>Avoirs : <strong class="negatif">{{ p.totalAvoirs | prixFcfa }}</strong></span>
          <span>Net : <strong>{{ p.totalFactures + p.totalAvoirs | prixFcfa }}</strong></span>
        </p>
        <div class="adm-tableau-conteneur">
          <table class="adm-tableau adm-tableau--fiches">
            <thead><tr><th>Pièce</th><th>Date</th><th>Commande</th><th>Client</th><th>Total TTC</th><th>PDF</th></tr></thead>
            <tbody>
              @for (x of p.elements; track x.numero) {
                <tr>
                  <td data-libelle="Pièce"><span class="adm-mono">{{ x.numero }}</span><br />
                    <small>{{ x.type === 'FACTURE' ? 'Facture' : 'Avoir sur ' + x.factureOrigine }}</small></td>
                  <td data-libelle="Date">{{ x.dateEmission | date: 'dd/MM/yyyy' }}</td>
                  <td data-libelle="Commande"><a class="adm-mono" [routerLink]="['/admin/commandes', x.numeroCommande]">{{ x.numeroCommande }}</a></td>
                  <td data-libelle="Client">{{ x.client }}</td>
                  <td data-libelle="Total TTC" [class.negatif]="x.totalTtc < 0">{{ x.totalTtc | prixFcfa }}</td>
                  <td><button biBouton type="button" variante="secondaire" (click)="pdf(x)">Télécharger</button></td>
                </tr>
              } @empty {
                <tr><td colspan="6">Aucune pièce ne correspond à cette recherche.</td></tr>
              }
            </tbody>
          </table>
        </div>
        @if (p.totalPages > 1) {
          <div class="adm-actions" style="margin-top: var(--espace-4); align-items: center">
            <button biBouton type="button" variante="secondaire" [disabled]="p.page <= 1" (click)="aller(p.page - 1)">Précédent</button>
            <span>Page {{ p.page }} / {{ p.totalPages }}</span>
            <button biBouton type="button" variante="secondaire" [disabled]="p.page >= p.totalPages" (click)="aller(p.page + 1)">Suivant</button>
          </div>
        }
      }
    </section>
  `,
})
export class Factures implements OnInit {
  private readonly api = inject(ApiAdminService);
  protected readonly page = signal<PagePieces | null>(null);
  protected readonly erreur = signal<string | null>(null);
  protected readonly chargement = signal(false);
  protected readonly exportEnCours = signal(false);

  protected q = '';
  protected du = '';
  protected au = '';
  protected type = 'TOUS';

  constructor() {
    inject(SeoService).definirPage({ titre: 'Factures et avoirs', indexable: false });
  }

  ngOnInit(): void {
    void this.charger(1);
  }

  protected rechercher(): void {
    void this.charger(1);
  }

  protected aller(n: number): void {
    void this.charger(n);
  }

  private async charger(numero: number): Promise<void> {
    this.chargement.set(true);
    try {
      this.page.set(await this.api.get<PagePieces>('/api/admin/factures', parametresRecherche(this.q, this.du, this.au, this.type, numero)));
      this.erreur.set(null);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.chargement.set(false);
    }
  }

  protected async pdf(p: PieceComptable): Promise<void> {
    this.erreur.set(null);
    try {
      await this.api.telecharger(adressePdf(p), undefined, `${p.numero}.pdf`);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  protected async exporter(): Promise<void> {
    if (!this.du || !this.au || this.exportEnCours()) return;
    this.exportEnCours.set(true);
    this.erreur.set(null);
    try {
      await this.api.telecharger('/api/admin/factures/export.csv', { du: this.du, au: this.au }, 'pieces-comptables.csv');
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.exportEnCours.set(false);
    }
  }
}
