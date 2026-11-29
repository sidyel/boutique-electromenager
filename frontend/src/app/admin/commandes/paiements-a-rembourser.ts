import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { SeoService } from '../../noyau/seo/seo.service';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';

interface PaiementAdmin {
  id: number;
  numeroCommande: string;
  fournisseur: string;
  referenceExterne: string;
  montant: number;
  statut: string;
  dateCreation: string;
}

/** Paiements reçus en double ou sans vente : à rembourser puis à marquer « remboursé » (code TOTP demandé). */
@Component({
  selector: 'bi-paiements-a-rembourser',
  imports: [DatePipe, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  template: `
    <section class="conteneur adm-page">
      <h1 class="adm-titre">Paiements à rembourser</h1>
      @if (message()) { <p class="adm-info" role="status">{{ message() }}</p> }
      @if (erreur()) { <p class="adm-erreur" role="alert">{{ erreur() }}</p> }
      <div class="adm-tableau-conteneur">
        <table class="adm-tableau adm-tableau--fiches">
          <thead><tr><th>Commande</th><th>Fournisseur</th><th>Référence</th><th>Montant</th><th>Reçu le</th><th>Action</th></tr></thead>
          <tbody>
            @for (p of paiements(); track p.id) {
              <tr>
                <td data-libelle="Commande" class="adm-mono">{{ p.numeroCommande }}</td>
                <td data-libelle="Fournisseur">{{ p.fournisseur }}</td>
                <td data-libelle="Référence" class="adm-mono">{{ p.referenceExterne }}</td>
                <td data-libelle="Montant">{{ p.montant | prixFcfa }}</td>
                <td data-libelle="Reçu le">{{ p.dateCreation | date: 'dd/MM/yyyy HH:mm' }}</td>
                <td>
                  <button biBouton type="button" variante="secondaire" taille="sm" [disabled]="envoi()" (click)="marquer(p)">Marquer remboursé</button>
                </td>
              </tr>
            } @empty {
              <tr><td colspan="6">Aucun paiement à rembourser.</td></tr>
            }
          </tbody>
        </table>
      </div>
    </section>
  `,
})
export class PaiementsARembourser implements OnInit {
  private readonly api = inject(ApiAdminService);
  protected readonly paiements = signal<PaiementAdmin[]>([]);
  protected readonly erreur = signal<string | null>(null);
  protected readonly message = signal<string | null>(null);
  protected readonly envoi = signal(false);

  constructor() {
    inject(SeoService).definirPage({ titre: 'Paiements à rembourser', indexable: false });
  }

  ngOnInit(): void {
    void this.charger();
  }

  private async charger(): Promise<void> {
    try {
      const page = await this.api.get<{ elements: PaiementAdmin[] }>('/api/admin/paiements', { statut: 'A_REMBOURSER', taille: '100' });
      this.paiements.set(page.elements);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  protected async marquer(p: PaiementAdmin): Promise<void> {
    if (this.envoi()) return;
    this.envoi.set(true);
    this.erreur.set(null);
    this.message.set(null);
    try {
      await this.api.post(`/api/admin/paiements/${p.id}/marquer-rembourse`);
      this.message.set(`Paiement de ${p.numeroCommande} marqué remboursé.`);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.envoi.set(false);
      await this.charger();
    }
  }
}
