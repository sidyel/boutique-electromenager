import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { SessionService } from '../../noyau/auth/session.service';
import { SeoService } from '../../noyau/seo/seo.service';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';

/** Une ligne sur commande dont l'appareil n'est pas arrivé (`AchatsSurCommandeService.LigneAAcheter`). */
export interface LigneAAcheter {
  ligneId: number;
  numero: string;
  client: string | null;
  telephone: string;
  statut: string;
  etape: 'A_VERIFIER' | 'ACOMPTE_DEMANDE' | 'ACOMPTE_RECU';
  produit: string;
  sku: string;
  quantite: number;
  delaiJours: number;
  prixUnitaire: number;
  acompteRecuLe: string | null;
  datePromise: string | null;
  joursRetard: number;
  /** Administration seulement (null pour les autres rôles). */
  prixAchat: number | null;
  fournisseur: string | null;
}

const ETAPES: Record<LigneAAcheter['etape'], string> = {
  A_VERIFIER: 'à vérifier',
  ACOMPTE_DEMANDE: 'acompte demandé',
  ACOMPTE_RECU: 'acompte reçu : à commander',
};

/**
 * « À acheter chez le fournisseur » : les appareils vendus sur commande qui ne sont pas encore arrivés, les plus en
 * retard d'abord. Le prix d'achat et le fournisseur ne sont visibles et modifiables que par l'administration.
 */
@Component({
  selector: 'bi-a-acheter',
  imports: [FormsModule, DatePipe, RouterLink, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrls: ['../admin.scss'],
  template: `
    <section class="conteneur adm-page">
      <h1>À acheter chez le fournisseur</h1>
      <p class="meta">Appareils vendus sur commande, pas encore arrivés. Une fois reçus, ouvrez la commande et cliquez
        « Appareil arrivé : réserver le stock ».</p>
      @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
      @if (lignes(); as liste) {
        @if (!liste.length) { <p>Rien à acheter pour le moment.</p> }
        @for (l of liste; track l.ligneId) {
          <article class="adm-carte">
            <h2 style="margin: 0; font-size: var(--taille-md)">{{ l.produit }} × {{ l.quantite }}</h2>
            <p class="meta"><span class="adm-mono">{{ l.sku }}</span> · <a [routerLink]="['/admin/commandes', l.numero]">{{ l.numero }}</a>
              · {{ l.client || 'Client sans nom' }} · {{ etape(l) }}</p>
            <p>Délai promis : {{ l.delaiJours }} jours
              @if (l.datePromise) { · livraison promise le {{ l.datePromise | date: 'EEEE d MMMM' }} }
              @if (l.joursRetard > 0) { · <strong class="adm-alerte">{{ l.joursRetard }} jour{{ l.joursRetard > 1 ? 's' : '' }} de retard</strong> }
            </p>
            @if (administration()) {
              <form class="adm-formulaire" (ngSubmit)="enregistrer(l)">
                <div class="grille">
                  <label class="adm-etiquette">Prix d’achat (FCFA, l’unité)
                    <input class="adm-saisie" type="number" inputmode="numeric" min="0" step="1" [name]="'prix-' + l.ligneId"
                      [(ngModel)]="saisies[l.ligneId].prix" />
                  </label>
                  <label class="adm-etiquette">Fournisseur
                    <input class="adm-saisie" maxlength="120" autocomplete="off" [name]="'fournisseur-' + l.ligneId"
                      [(ngModel)]="saisies[l.ligneId].fournisseur" />
                  </label>
                </div>
                <p class="meta">Prix de vente : {{ l.prixUnitaire | prixFcfa }}
                  @if (l.prixAchat !== null) { · marge {{ l.prixUnitaire - l.prixAchat | prixFcfa }} }
                </p>
                <div class="adm-actions"><button biBouton variante="secondaire" type="submit" [disabled]="occupe()">Enregistrer</button></div>
              </form>
            }
          </article>
        }
      }
    </section>
  `,
})
export class AAcheter implements OnInit {
  private readonly api = inject(ApiAdminService);
  private readonly session = inject(SessionService);

  protected readonly lignes = signal<LigneAAcheter[] | null>(null);
  protected readonly erreur = signal<string | null>(null);
  protected readonly occupe = signal(false);
  protected readonly administration = computed(() => {
    const role = this.session.utilisateur()?.role;
    return role === 'ADMIN' || role === 'SUPER_ADMIN';
  });
  protected saisies: Record<number, { prix: number | null; fournisseur: string }> = {};

  constructor() {
    inject(SeoService).definirPage({ titre: 'À acheter chez le fournisseur', indexable: false });
  }

  ngOnInit(): void {
    void this.charger();
  }

  protected etape(l: LigneAAcheter): string {
    return ETAPES[l.etape];
  }

  private async charger(): Promise<void> {
    try {
      const liste = await this.api.get<LigneAAcheter[]>('/api/admin/sur-commande/a-acheter');
      this.saisies = Object.fromEntries(liste.map((l) => [l.ligneId, { prix: l.prixAchat, fournisseur: l.fournisseur ?? '' }]));
      this.lignes.set(liste);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  protected async enregistrer(l: LigneAAcheter): Promise<void> {
    const saisie = this.saisies[l.ligneId];
    this.erreur.set(null);
    this.occupe.set(true);
    try {
      await this.api.put(`/api/admin/sur-commande/lignes/${l.ligneId}/achat`, {
        prixAchat: saisie.prix === null || (saisie.prix as unknown) === '' ? null : Math.round(Number(saisie.prix)),
        fournisseur: saisie.fournisseur.trim() || null,
      });
      await this.charger();
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.occupe.set(false);
    }
  }
}
