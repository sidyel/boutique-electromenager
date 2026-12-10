import { ChangeDetectionStrategy, Component, computed, inject, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';
import { DetailCommande, ResultatRegularisation, ResultatRetour, corpsRetour } from './modeles-commande';

/**
 * Retour client (avoir + remise en stock + remboursement à prévoir, en une seule fois) ou, en mode `ecart`, régularisation
 * d'un écart d'encaissement par un avoir (sans remise en stock). Choix des lignes et des quantités à rendre ; le code TOTP
 * est demandé par `ApiAdminService` au moment de valider.
 */
@Component({
  selector: 'bi-retour-client',
  imports: [FormsModule, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .ret { display: flex; flex-direction: column; gap: var(--espace-3); }
    .ret h3 { margin: 0; font-size: var(--taille-lg); }
    .ret__ligne { display: grid; grid-template-columns: 1fr auto; gap: var(--espace-2) var(--espace-3); align-items: center; padding-block: var(--espace-3); border-bottom: 1px solid var(--couleur-bordure); }
    .ret__nom { overflow-wrap: anywhere; }
    .ret__nom small { display: block; color: var(--couleur-texte-secondaire); }
    .ret__pas { display: inline-flex; align-items: center; gap: var(--espace-1); }
    .ret__pas button { width: 2.75rem; height: 2.75rem; font-size: 1.25rem; line-height: 1; border: 1px solid var(--couleur-bordure-forte, var(--couleur-bordure)); border-radius: var(--rayon-sm); background: var(--couleur-surface); color: var(--couleur-texte); cursor: pointer; }
    .ret__pas button:disabled { opacity: 0.4; cursor: default; }
    .ret__pas output { min-width: 2rem; text-align: center; font-family: var(--police-mono); font-size: 1.125rem; }
    .ret__case { display: flex; align-items: flex-start; gap: var(--espace-3); min-height: 2.75rem; font-size: 1rem; }
    .ret__case input { width: 1.375rem; height: 1.375rem; flex: none; margin-top: 0.125rem; }
    .ret__case small { display: block; color: var(--couleur-texte-secondaire); }
  `,
  template: `
    <form class="adm-carte ret" (ngSubmit)="valider()">
      <h3>{{ mode() === 'ecart' ? "Régulariser l'écart par un avoir" : complementaire() ? 'Avoir sur la facture ' + complementaire() : 'Retour client' }}</h3>
      @if (mode() === 'ecart') {
        <p style="margin: 0">Écart à régulariser : <strong>{{ detail().ecart.montant | prixFcfa }}</strong>. L'avoir réduit l'écart du
          montant crédité ; rien n'est remis en stock.</p>
      } @else if (complementaire()) {
        <p style="margin: 0">Choisissez les suppléments à créditer. Seul ce qui a été encaissé est à rendre au client.</p>
      } @else {
        <p style="margin: 0">Choisissez ce que le client rend. Un avoir est émis, puis le client est remboursé.</p>
      }

      <div>
        @for (l of lignes(); track l.rang) {
          <div class="ret__ligne">
            <div class="ret__nom">
              {{ l.type === 'LIVRAISON' ? 'Frais de livraison' : l.designation }}
              <small>{{ l.restante }} restant(e) sur {{ l.quantite }} · {{ l.prixUnitaireTtc | prixFcfa }} l'unité</small>
            </div>
            <div class="ret__pas">
              <button type="button" [attr.aria-label]="'Retirer une unité de ' + l.designation" [disabled]="quantite(l.rang) === 0" (click)="changer(l.rang, -1, l.restante)">−</button>
              <output [attr.aria-label]="'Quantité rendue de ' + l.designation">{{ quantite(l.rang) }}</output>
              <button type="button" [attr.aria-label]="'Ajouter une unité de ' + l.designation" [disabled]="quantite(l.rang) >= l.restante" (click)="changer(l.rang, 1, l.restante)">+</button>
            </div>
          </div>
        } @empty {
          <p>Tout a déjà été crédité sur cette facture.</p>
        }
      </div>
      @if (lignes().length) {
        <button biBouton type="button" variante="fantome" style="align-self: flex-start" (click)="toutRendre()">Tout rendre</button>
      }

      @if (mode() === 'retour' && !complementaire()) {
        <label class="ret__case">
          <input type="checkbox" name="stock" [(ngModel)]="remettreEnStock" />
          <span>Remettre les articles en stock
            <small>Décochez si les articles rendus sont abîmés ou ne peuvent plus être vendus.</small></span>
        </label>
      }

      <label class="adm-etiquette">Motif
        <textarea class="adm-saisie" name="motif" rows="2" maxlength="500" required [(ngModel)]="motif"
                  placeholder="Ex. : écran défectueux, ne convient pas…"></textarea>
      </label>

      @if (erreur()) { <p class="adm-erreur" role="alert">{{ erreur() }}</p> }
      <div class="adm-actions">
        <button biBouton type="submit" [chargement]="envoi()" [disabled]="!pret()">
          {{ mode() === 'ecart' ? "Émettre l'avoir" : 'Valider le retour' }}
        </button>
        <button biBouton type="button" variante="fantome" (click)="fermer.emit()">Annuler</button>
      </div>
    </form>
  `,
})
export class RetourClient {
  readonly detail = input.required<DetailCommande>();
  readonly mode = input<'retour' | 'ecart'>('retour');
  /** Facture complémentaire à créditer ; `detail().facture` est alors celle-là. Rien à remettre en stock. */
  readonly complementaire = input<string | null>(null);
  /** Message de réussite à afficher sur la fiche. */
  readonly termine = output<string>();
  readonly fermer = output<void>();

  private readonly api = inject(ApiAdminService);
  protected readonly quantites = signal<Record<number, number>>({});
  protected readonly envoi = signal(false);
  protected readonly erreur = signal<string | null>(null);
  protected remettreEnStock = true;
  protected readonly motif = signal('');

  /** Les lignes qu'il reste à créditer (la livraison ne se rend qu'avec la mention « total » ou à la main). */
  protected readonly lignes = computed(() => (this.detail().facture?.lignes ?? []).filter((l) => l.restante > 0));
  protected readonly pret = computed(
    () => Object.values(this.quantites()).some((q) => q > 0) && this.motif().trim().length > 0 && !this.envoi(),
  );

  protected quantite(rang: number): number {
    return this.quantites()[rang] ?? 0;
  }

  protected changer(rang: number, pas: number, max: number): void {
    const nouvelle = Math.min(max, Math.max(0, this.quantite(rang) + pas));
    this.quantites.update((q) => ({ ...q, [rang]: nouvelle }));
  }

  protected toutRendre(): void {
    const tout: Record<number, number> = {};
    for (const l of this.lignes()) tout[l.rang] = l.restante;
    this.quantites.set(tout);
  }

  protected async valider(): Promise<void> {
    if (!this.pret()) return;
    this.envoi.set(true);
    this.erreur.set(null);
    try {
      const numero = this.detail().numero;
      if (this.mode() === 'ecart') {
        const r = await this.api.post<ResultatRegularisation>(
          `/api/admin/commandes/${numero}/ecart/avoir`,
          corpsRetour(this.motif(), this.quantites(), null),
        );
        this.termine.emit(
          `Avoir ${r.avoir?.numero} émis. ` +
            (r.regularise ? 'Écart soldé.' : `Reste ${r.ecartRestant} FCFA à régulariser.`) +
            (r.surplusARendre > 0 ? ` ${r.surplusARendre} FCFA à rendre au client.` : ''),
        );
      } else {
        const r = await this.api.post<ResultatRetour>(
          `/api/admin/commandes/${numero}/retour-client`,
          {
            ...corpsRetour(this.motif(), this.quantites(), this.complementaire() ? false : this.remettreEnStock),
            ...(this.complementaire() ? { facture: this.complementaire() } : {}),
          },
        );
        this.termine.emit(resumeRetour(r));
      }
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.envoi.set(false);
    }
  }
}

/** Phrase de confirmation : l'avoir, le stock, et ce qu'il reste à faire pour rendre l'argent. */
export function resumeRetour(r: ResultatRetour): string {
  const morceaux = [`Retour enregistré : avoir ${r.avoir.numero} de ${r.avoir.totalTtc} FCFA.`];
  morceaux.push(r.remisEnStock ? 'Articles remis en stock.' : 'Aucun article remis en stock.');
  if (r.remboursement === 'PAIEMENT_A_REMBOURSER') {
    morceaux.push(`${r.argentARendre} FCFA à rembourser au client : le paiement est dans « Remboursements ».`);
  } else if (r.remboursement === 'A_REMETTRE_AU_CLIENT') {
    morceaux.push(`${r.argentARendre} FCFA à remettre au client (paiement encaissé à la livraison).`);
  }
  return morceaux.join(' ');
}
