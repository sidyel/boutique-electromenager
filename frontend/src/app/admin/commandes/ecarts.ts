import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { SeoService } from '../../noyau/seo/seo.service';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';
import { EcartAFaire, EcartCloture, LIBELLES_MOTIFS_ECART, ResultatRegularisation } from './modeles-commande';

/**
 * Commandes livrées et payées à la livraison dont l'encaissement est inférieur au total : montant attendu, reçu, motif.
 * Régularisation par un encaissement complémentaire (formulaire dans la carte) ou par un avoir (depuis la fiche).
 */
@Component({
  selector: 'bi-ecarts',
  imports: [FormsModule, DatePipe, RouterLink, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .ecarts { display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--espace-3); }
    .ecart { display: flex; flex-direction: column; gap: var(--espace-3); }
    .ecart__tete { display: flex; flex-wrap: wrap; justify-content: space-between; gap: var(--espace-2); align-items: baseline; }
    .ecart__nom { overflow-wrap: anywhere; }
    .ecart dl { display: grid; grid-template-columns: auto 1fr; gap: var(--espace-1) var(--espace-3); margin: 0; }
    .ecart dt { color: var(--couleur-texte-secondaire); }
    .ecart dd { margin: 0; text-align: end; font-family: var(--police-mono); overflow-wrap: anywhere; min-width: 0; }
    .ecart__reste { font-weight: 700; color: var(--couleur-danger, var(--couleur-texte)); }
    .ecart__actions { display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--espace-2); }
    .ecart__perte { margin-block: var(--espace-6) var(--espace-3); }
    @media (min-width: 48rem) {
      .ecarts { grid-template-columns: repeat(2, minmax(0, 1fr)); }
      .ecart__actions { grid-template-columns: repeat(3, minmax(0, 1fr)); }
    }
    @media (min-width: 90rem) { .ecarts { grid-template-columns: repeat(3, minmax(0, 1fr)); } }
  `,
  template: `
    <section class="conteneur adm-page">
      <h1 class="adm-titre">Écarts d'encaissement</h1>
      <p>Commandes livrées dont le montant encaissé est inférieur au total. Régularisez par un encaissement complémentaire
        ou par un avoir. Pour un petit écart de monnaie qu'on ne récupérera pas, clôturez-le en perte (sans avoir, avec un motif).</p>
      @if (message()) { <p class="adm-info" role="status">{{ message() }}</p> }
      @if (erreur()) { <p class="adm-erreur" role="alert">{{ erreur() }}</p> }

      <div class="ecarts">
        @for (e of ecarts(); track e.numero) {
          <article class="adm-carte ecart">
            <div class="ecart__tete">
              <a class="adm-mono" [routerLink]="['/admin/commandes', e.numero]">{{ e.numero }}</a>
              <span class="ecart__nom">{{ e.nomClient || 'Client sans nom' }}</span>
            </div>
            <dl>
              <dt>Attendu</dt><dd>{{ e.total | prixFcfa }}</dd>
              <dt>Reçu</dt><dd>{{ e.montantRecu | prixFcfa }}</dd>
              <dt>Écart</dt><dd class="ecart__reste">{{ e.ecart | prixFcfa }}</dd>
              <dt>Motif</dt><dd>{{ libelleMotif(e.motif) }}</dd>
              @if (e.encaissePar) { <dt>Encaissé par</dt><dd>{{ e.encaissePar }}</dd> }
              @if (e.dateEncaissement) { <dt>Le</dt><dd>{{ e.dateEncaissement | date: 'dd/MM/yyyy HH:mm' }}</dd> }
            </dl>

            @if (perte() === e.numero) {
              <form class="adm-formulaire" (ngSubmit)="cloturer(e)">
                <label class="adm-etiquette">Motif de la perte (obligatoire)
                  <input class="adm-saisie" name="motifPerte" maxlength="500" autocomplete="off" required [(ngModel)]="motifPerte" />
                </label>
                <p>{{ e.ecart | prixFcfa }} seront comptés en perte. Votre code d'authentification est demandé.</p>
                <div class="adm-actions">
                  <button biBouton type="submit" variante="danger" [chargement]="envoi()">Clôturer en perte</button>
                  <button biBouton type="button" variante="fantome" (click)="perte.set(null)">Annuler</button>
                </div>
              </form>
            } @else if (ouverte() === e.numero) {
              <form class="adm-formulaire" (ngSubmit)="encaisser(e)">
                <label class="adm-etiquette">Montant encaissé (FCFA)
                  <input class="adm-saisie" name="montant" type="text" inputmode="numeric" autocomplete="off" required [(ngModel)]="montant" />
                </label>
                <label class="adm-etiquette">Moyen d'encaissement
                  <select class="adm-saisie" name="moyen" [(ngModel)]="moyen">
                    <option value="ESPECES">Espèces</option>
                    <option value="WAVE_LIVREUR">Wave remis au livreur</option>
                    <option value="ORANGE_MONEY_LIVREUR">Orange Money remis au livreur</option>
                    <option value="AUTRE">Autre</option>
                  </select>
                </label>
                @if (moyen === 'AUTRE') {
                  <label class="adm-etiquette">Précisez le moyen
                    <input class="adm-saisie" name="precision" autocomplete="off" required [(ngModel)]="precisionMoyen" />
                  </label>
                }
                <label class="adm-etiquette">Encaissé par
                  <input class="adm-saisie" name="par" autocomplete="off" [(ngModel)]="encaissePar" />
                </label>
                <div class="adm-actions">
                  <button biBouton type="submit" [chargement]="envoi()">Enregistrer</button>
                  <button biBouton type="button" variante="fantome" (click)="ouverte.set(null)">Annuler</button>
                </div>
              </form>
            } @else {
              <div class="ecart__actions">
                <button biBouton type="button" (click)="ouvrir(e)">Encaisser le complément</button>
                <a biBouton variante="secondaire" [routerLink]="['/admin/commandes', e.numero]" [queryParams]="{ mode: 'ecart' }">Régulariser par un avoir</a>
                <button biBouton type="button" variante="contour" (click)="ouvrirPerte(e)">Clôturer en perte</button>
              </div>
            }
          </article>
        } @empty {
          @if (!chargement()) { <p class="adm-carte">Aucun écart à régulariser.</p> }
        }
      </div>

      <h2 class="ecart__perte">Écarts clôturés en perte</h2>
      <p>Consultables ici et repris dans l'export CSV de la période (ligne « Écart clôturé en perte »).</p>
      <div class="ecarts">
        @for (c of clotures(); track c.numero) {
          <article class="adm-carte ecart">
            <div class="ecart__tete">
              <a class="adm-mono" [routerLink]="['/admin/commandes', c.numero]">{{ c.numero }}</a>
              <span class="ecart__nom">{{ c.nomClient || 'Client sans nom' }}</span>
            </div>
            <dl>
              <dt>Attendu</dt><dd>{{ c.total | prixFcfa }}</dd>
              <dt>Reçu</dt><dd>{{ c.montantRecu | prixFcfa }}</dd>
              <dt>Perte</dt><dd class="ecart__reste">{{ c.perte | prixFcfa }}</dd>
              <dt>Motif</dt><dd>{{ c.motif }}</dd>
              <dt>Clôturé par</dt><dd>{{ c.cloturePar }}</dd>
              <dt>Le</dt><dd>{{ c.clotureLe | date: 'dd/MM/yyyy HH:mm' }}</dd>
            </dl>
          </article>
        } @empty {
          @if (!chargement()) { <p class="adm-carte">Aucun écart clôturé en perte.</p> }
        }
      </div>
    </section>
  `,
})
export class Ecarts implements OnInit {
  private readonly api = inject(ApiAdminService);
  protected readonly ecarts = signal<EcartAFaire[]>([]);
  protected readonly chargement = signal(true);
  protected readonly envoi = signal(false);
  protected readonly erreur = signal<string | null>(null);
  protected readonly message = signal<string | null>(null);
  protected readonly clotures = signal<EcartCloture[]>([]);
  protected readonly ouverte = signal<string | null>(null);
  protected readonly perte = signal<string | null>(null);

  protected montant = '';
  protected moyen = 'ESPECES';
  protected precisionMoyen = '';
  protected encaissePar = '';
  protected motifPerte = '';

  constructor() {
    inject(SeoService).definirPage({ titre: "Écarts d'encaissement", indexable: false });
  }

  ngOnInit(): void {
    void this.charger();
  }

  protected libelleMotif(code: string | null): string {
    return code ? (LIBELLES_MOTIFS_ECART[code] ?? code) : '—';
  }

  protected ouvrir(e: EcartAFaire): void {
    this.montant = String(e.ecart);
    this.moyen = 'ESPECES';
    this.precisionMoyen = '';
    this.encaissePar = '';
    this.perte.set(null);
    this.ouverte.set(e.numero);
  }

  protected ouvrirPerte(e: EcartAFaire): void {
    this.motifPerte = '';
    this.ouverte.set(null);
    this.perte.set(e.numero);
  }

  private async charger(): Promise<void> {
    try {
      const [actifs, clotures] = await Promise.all([
        this.api.get<EcartAFaire[]>('/api/admin/ecarts-encaissement'),
        this.api.get<EcartCloture[]>('/api/admin/ecarts-encaissement/clotures'),
      ]);
      this.ecarts.set(actifs);
      this.clotures.set(clotures);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.chargement.set(false);
    }
  }

  protected async cloturer(e: EcartAFaire): Promise<void> {
    if (this.envoi()) return;
    const motif = this.motifPerte.trim();
    if (!motif) {
      this.erreur.set('Le motif de la perte est obligatoire.');
      return;
    }
    this.envoi.set(true);
    this.erreur.set(null);
    this.message.set(null);
    try {
      await this.api.post<ResultatRegularisation>(`/api/admin/commandes/${e.numero}/ecart/perte`, { motif });
      this.message.set(`${e.numero} : écart de ${e.ecart} FCFA clôturé en perte.`);
      this.perte.set(null);
      await this.charger();
    } catch (err) {
      this.erreur.set(lireErreur(err).message);
    } finally {
      this.envoi.set(false);
    }
  }

  protected async encaisser(e: EcartAFaire): Promise<void> {
    if (this.envoi()) return;
    const montant = Number(this.montant.replace(/\s/g, ''));
    if (!Number.isInteger(montant) || montant < 1) {
      this.erreur.set('Saisissez un montant entier en FCFA.');
      return;
    }
    this.envoi.set(true);
    this.erreur.set(null);
    this.message.set(null);
    try {
      const r = await this.api.post<ResultatRegularisation>(`/api/admin/commandes/${e.numero}/ecart/encaissement`, {
        montant,
        moyen: this.moyen,
        moyenPrecision: this.moyen === 'AUTRE' ? this.precisionMoyen.trim() : null,
        encaissePar: this.encaissePar.trim() || null,
      });
      this.message.set(
        r.regularise ? `${e.numero} : écart soldé.` : `${e.numero} : il reste ${r.ecartRestant} FCFA à régulariser.`,
      );
      this.ouverte.set(null);
      await this.charger();
    } catch (err) {
      this.erreur.set(lireErreur(err).message);
    } finally {
      this.envoi.set(false);
    }
  }
}
