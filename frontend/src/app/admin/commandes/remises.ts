import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { SeoService } from '../../noyau/seo/seo.service';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';
import { LIBELLES_MOYENS_REMISE, RemiseClient } from './modeles-commande';

/** Corps de « marquer remis » : le montant remis est toujours le montant dû (pas de remise partielle). */
export function corpsRemise(
  remise: Pick<RemiseClient, 'montant'>,
  saisie: { moyen: string; precision: string; remisPar: string },
): Record<string, unknown> {
  return {
    montant: remise.montant,
    moyen: saisie.moyen,
    moyenPrecision: saisie.moyen === 'AUTRE' ? saisie.precision.trim() : null,
    remisPar: saisie.remisPar.trim(),
  };
}

/**
 * Argent à remettre au client en main propre (commande payée à la livraison, après un retour). « Marquer remis » demande le
 * montant, la personne, le moyen (espèces ou mobile money) et le code d'authentification ; l'action est journalisée.
 */
@Component({
  selector: 'bi-remises',
  imports: [FormsModule, DatePipe, RouterLink, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .remises { display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--espace-3); }
    .remise { display: flex; flex-direction: column; gap: var(--espace-3); }
    .remise__tete { display: flex; flex-wrap: wrap; justify-content: space-between; gap: var(--espace-2); align-items: baseline; }
    .remise__nom { overflow-wrap: anywhere; }
    .remise dl { display: grid; grid-template-columns: auto 1fr; gap: var(--espace-1) var(--espace-3); margin: 0; }
    .remise dt { color: var(--couleur-texte-secondaire); }
    .remise dd { margin: 0; text-align: end; font-family: var(--police-mono); overflow-wrap: anywhere; min-width: 0; }
    .remise__montant { font-weight: 700; }
    .remise__titre { margin-block: var(--espace-6) var(--espace-3); }
    @media (min-width: 48rem) { .remises { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
    @media (min-width: 90rem) { .remises { grid-template-columns: repeat(3, minmax(0, 1fr)); } }
  `,
  template: `
    <section class="conteneur adm-page">
      <h1 class="adm-titre">À remettre au client</h1>
      <p>Remboursements en main propre pour les commandes payées à la livraison. Une fois l'argent remis, cliquez sur
        « Marquer remis » : le montant, la personne et le moyen sont conservés.</p>
      @if (message()) { <p class="adm-info" role="status">{{ message() }}</p> }
      @if (erreur()) { <p class="adm-erreur" role="alert">{{ erreur() }}</p> }

      <div class="remises">
        @for (r of aRemettre(); track r.id) {
          <article class="adm-carte remise">
            <div class="remise__tete">
              <a class="adm-mono" [routerLink]="['/admin/commandes', r.numeroCommande]">{{ r.numeroCommande }}</a>
              <span class="remise__nom">{{ r.nomClient || 'Client sans nom' }}</span>
            </div>
            <dl>
              <dt>À remettre</dt><dd class="remise__montant">{{ r.montant | prixFcfa }}</dd>
              <dt>Avoir</dt><dd>{{ r.avoir }}</dd>
              <dt>Depuis le</dt><dd>{{ r.dateCreation | date: 'dd/MM/yyyy HH:mm' }}</dd>
            </dl>
            @if (ouverte() === r.id) {
              <form class="adm-formulaire" (ngSubmit)="marquer(r)">
                <p>Montant remis : <strong>{{ r.montant | prixFcfa }}</strong> (le montant dû, en une fois).</p>
                <label class="adm-etiquette">Moyen
                  <select class="adm-saisie" name="moyen" [(ngModel)]="moyen">
                    <option value="ESPECES">Espèces</option>
                    <option value="WAVE">Wave</option>
                    <option value="ORANGE_MONEY">Orange Money</option>
                    <option value="AUTRE">Autre</option>
                  </select>
                </label>
                @if (moyen === 'AUTRE') {
                  <label class="adm-etiquette">Précisez le moyen
                    <input class="adm-saisie" name="precision" autocomplete="off" required [(ngModel)]="precisionMoyen" />
                  </label>
                }
                <label class="adm-etiquette">Remis par (nom de la personne)
                  <input class="adm-saisie" name="par" autocomplete="off" required [(ngModel)]="remisPar" />
                </label>
                <div class="adm-actions">
                  <button biBouton type="submit" [chargement]="envoi()">Enregistrer la remise</button>
                  <button biBouton type="button" variante="fantome" (click)="ouverte.set(null)">Annuler</button>
                </div>
              </form>
            } @else {
              <button biBouton type="button" (click)="ouvrir(r)">Marquer remis</button>
            }
          </article>
        } @empty {
          @if (!chargement()) { <p class="adm-carte">Rien à remettre au client.</p> }
        }
      </div>

      <h2 class="remise__titre">Remises déjà faites</h2>
      <div class="remises">
        @for (r of remises(); track r.id) {
          <article class="adm-carte remise">
            <div class="remise__tete">
              <a class="adm-mono" [routerLink]="['/admin/commandes', r.numeroCommande]">{{ r.numeroCommande }}</a>
              <span class="remise__nom">{{ r.nomClient || 'Client sans nom' }}</span>
            </div>
            <dl>
              <dt>Remis</dt><dd class="remise__montant">{{ r.montantRemis | prixFcfa }}</dd>
              <dt>Moyen</dt><dd>{{ libelleMoyen(r) }}</dd>
              <dt>Par</dt><dd>{{ r.remisPar }}</dd>
              <dt>Le</dt><dd>{{ r.dateRemise | date: 'dd/MM/yyyy HH:mm' }}</dd>
            </dl>
          </article>
        } @empty {
          @if (!chargement()) { <p class="adm-carte">Aucune remise enregistrée.</p> }
        }
      </div>
    </section>
  `,
})
export class Remises implements OnInit {
  private readonly api = inject(ApiAdminService);
  protected readonly aRemettre = signal<RemiseClient[]>([]);
  protected readonly remises = signal<RemiseClient[]>([]);
  protected readonly chargement = signal(true);
  protected readonly envoi = signal(false);
  protected readonly erreur = signal<string | null>(null);
  protected readonly message = signal<string | null>(null);
  protected readonly ouverte = signal<number | null>(null);

  protected moyen = 'ESPECES';
  protected precisionMoyen = '';
  protected remisPar = '';

  constructor() {
    inject(SeoService).definirPage({ titre: 'À remettre au client', indexable: false });
  }

  ngOnInit(): void {
    void this.charger();
  }

  protected libelleMoyen(r: RemiseClient): string {
    const base = r.moyen ? (LIBELLES_MOYENS_REMISE[r.moyen] ?? r.moyen) : '—';
    return r.moyenPrecision ? `${base} (${r.moyenPrecision})` : base;
  }

  protected ouvrir(r: RemiseClient): void {
    this.moyen = 'ESPECES';
    this.precisionMoyen = '';
    this.remisPar = '';
    this.ouverte.set(r.id);
  }

  private async charger(): Promise<void> {
    try {
      const [a, faites] = await Promise.all([
        this.api.get<RemiseClient[]>('/api/admin/remises-client?etat=A_REMETTRE'),
        this.api.get<RemiseClient[]>('/api/admin/remises-client?etat=REMIS'),
      ]);
      this.aRemettre.set(a);
      this.remises.set(faites);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.chargement.set(false);
    }
  }

  protected async marquer(r: RemiseClient): Promise<void> {
    if (this.envoi()) return;
    if (!this.remisPar.trim()) {
      this.erreur.set("Indiquez qui a remis l'argent.");
      return;
    }
    if (this.moyen === 'AUTRE' && !this.precisionMoyen.trim()) {
      this.erreur.set('Précisez le moyen.');
      return;
    }
    this.envoi.set(true);
    this.erreur.set(null);
    this.message.set(null);
    try {
      await this.api.post<RemiseClient>(
        `/api/admin/remises-client/${r.id}/marquer-remis`,
        corpsRemise(r, { moyen: this.moyen, precision: this.precisionMoyen, remisPar: this.remisPar }),
      );
      this.message.set(`${r.numeroCommande} : ${r.montant} FCFA remis au client.`);
      this.ouverte.set(null);
      await this.charger();
    } catch (err) {
      this.erreur.set(lireErreur(err).message);
    } finally {
      this.envoi.set(false);
    }
  }
}
