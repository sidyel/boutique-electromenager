import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { SeoService } from '../../noyau/seo/seo.service';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';

interface Caisse {
  technicienId: number;
  technicien: string;
  attendu: number;
  encaissements: { numero: string; nature: 'COMMANDE' | 'SUPPLEMENTS'; montant: number; moyen: string; date: string }[];
}

interface Remise {
  id: number;
  technicien: string;
  montantAttendu: number;
  montantRemis: number;
  ecart: number;
  motif: string | null;
  recuPar: string;
  date: string;
}

interface AVerifier {
  id: number;
  technicien: string;
  numero: string;
  nature: 'COMMANDE' | 'SUPPLEMENTS';
  montant: number;
  moyen: string;
  date: string;
}

interface VueCaisse {
  totalNonRemis: number;
  caisses: Caisse[];
  remises: Remise[];
  aVerifier: AVerifier[];
}

const MOYENS: Record<string, string> = {
  ESPECES: 'Espèces',
  WAVE_LIVREUR: 'Wave',
  ORANGE_MONEY_LIVREUR: 'Orange Money',
  AUTRE: 'Autre',
};

/**
 * Argent encaissé sur place. La remise solde les espèces d'un technicien : montant compté, écart calculé, motif
 * obligatoire. Un paiement mobile se rapproche du compte marchand avec la référence de la transaction. Dans les deux
 * cas, le serveur demande un code TOTP.
 */
@Component({
  selector: 'bi-caisse-techniciens',
  imports: [FormsModule, DatePipe, RouterLink, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .grille { display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--espace-3); }
    .tete { display: flex; flex-wrap: wrap; justify-content: space-between; gap: var(--espace-2); align-items: baseline; }
    .tete h2 { margin: 0; font-size: var(--taille-md); }
    .montant { font-family: var(--police-mono); font-weight: 700; white-space: nowrap; }
    .lignes { list-style: none; margin: 0; padding: 0; display: grid; gap: var(--espace-2); font-size: var(--taille-sm); }
    .lignes li { display: flex; flex-wrap: wrap; justify-content: space-between; gap: var(--espace-2); border-bottom: 1px solid var(--couleur-bordure); padding-bottom: var(--espace-1); }
    .ecart { color: var(--couleur-danger); font-weight: 700; }
    .titre-remises { margin-block: var(--espace-6) var(--espace-3); font-size: var(--taille-lg); }
    @media (min-width: 64rem) { .grille { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
  `,
  template: `
    <section class="conteneur adm-page">
      <h1 class="adm-titre">Caisse des techniciens</h1>
      @if (message()) { <p class="adm-info" role="status">{{ message() }}</p> }
      @if (erreur()) { <p class="adm-erreur" role="alert">{{ erreur() }}</p> }
      @if (vue(); as v) {
        <p>Espèces non remises : <span class="montant" data-test="total">{{ v.totalNonRemis | prixFcfa }}</span></p>
        <div class="grille">
          @for (c of v.caisses; track c.technicienId) {
            <article class="adm-carte adm-formulaire">
              <div class="tete"><h2>{{ c.technicien }}</h2><span class="montant">{{ c.attendu | prixFcfa }}</span></div>
              <ul class="lignes">
                @for (e of c.encaissements; track $index) {
                  <li>
                    <span><a [routerLink]="['/admin/commandes', e.numero]">{{ e.numero }}</a>
                      · {{ e.nature === 'SUPPLEMENTS' ? 'suppléments' : 'commande' }} · {{ moyen(e.moyen) }}
                      · {{ e.date | date: 'dd/MM HH:mm' }}</span>
                    <span class="montant">{{ e.montant | prixFcfa }}</span>
                  </li>
                }
              </ul>
              <label class="adm-etiquette">Montant remis
                <input class="adm-saisie" type="number" inputmode="numeric" min="0" [name]="'remis-' + c.technicienId"
                  [ngModel]="saisie(c.technicienId).montant" (ngModelChange)="saisir(c.technicienId, { montant: $event })" />
              </label>
              @if (ecart(c); as manque) {
                <p class="ecart" role="status">{{ manque > 0 ? 'Il manque' : 'En trop' }} : {{ abs(manque) | prixFcfa }}</p>
                <label class="adm-etiquette">Motif de l’écart
                  <input class="adm-saisie" maxlength="500" [name]="'motif-' + c.technicienId"
                    [ngModel]="saisie(c.technicienId).motif" (ngModelChange)="saisir(c.technicienId, { motif: $event })" />
                </label>
              }
              <button biBouton type="button" [disabled]="!valide(c) || envoi()" (click)="remettre(c)">Enregistrer la remise</button>
            </article>
          } @empty {
            <p class="adm-info">Aucune espèce en attente.</p>
          }
        </div>

        @if (v.aVerifier.length) {
          <h2 class="titre-remises">Paiements mobiles à vérifier</h2>
          <p>Retrouvez chaque paiement sur le compte marchand, puis saisissez la référence de la transaction.</p>
          <div class="grille">
            @for (p of v.aVerifier; track p.id) {
              <article class="adm-carte adm-formulaire">
                <div class="tete"><h2>{{ moyen(p.moyen) }}</h2><span class="montant">{{ p.montant | prixFcfa }}</span></div>
                <p><a [routerLink]="['/admin/commandes', p.numero]">{{ p.numero }}</a>
                  · {{ p.nature === 'SUPPLEMENTS' ? 'suppléments' : 'commande' }} · déclaré par {{ p.technicien }}
                  le {{ p.date | date: 'dd/MM HH:mm' }}</p>
                <label class="adm-etiquette">Référence sur le compte marchand
                  <input class="adm-saisie" maxlength="80" autocomplete="off" [name]="'ref-' + p.id"
                    [ngModel]="reference(p.id)" (ngModelChange)="saisirReference(p.id, $event)" />
                </label>
                <button biBouton type="button" [disabled]="!reference(p.id).trim() || envoi()" (click)="rapprocher(p)">
                  Paiement retrouvé</button>
              </article>
            }
          </div>
        }

        @if (v.remises.length) {
          <h2 class="titre-remises">Dernières remises</h2>
          <ul class="lignes">
            @for (r of v.remises; track r.id) {
              <li>
                <span>{{ r.date | date: 'dd/MM/yyyy HH:mm' }} · {{ r.technicien }} · reçu par {{ r.recuPar }}
                  @if (r.ecart !== 0) { <br /><span class="ecart">Écart {{ r.ecart | prixFcfa }} : {{ r.motif }}</span> }</span>
                <span class="montant">{{ r.montantRemis | prixFcfa }}</span>
              </li>
            }
          </ul>
        }
      }
    </section>
  `,
})
export class CaisseTechniciens implements OnInit {
  private readonly api = inject(ApiAdminService);
  private readonly seo = inject(SeoService);

  protected readonly vue = signal<VueCaisse | null>(null);
  protected readonly message = signal<string | null>(null);
  protected readonly erreur = signal<string | null>(null);
  protected readonly envoi = signal(false);
  private readonly saisies = signal<Record<number, { montant: number | null; motif: string }>>({});
  private readonly references = signal<Record<number, string>>({});
  protected readonly abs = Math.abs;

  ngOnInit(): void {
    this.seo.definirPage({ titre: 'Caisse des techniciens', indexable: false });
    void this.charger();
  }

  protected moyen(code: string): string {
    return MOYENS[code] ?? code;
  }

  protected saisie(id: number): { montant: number | null; motif: string } {
    return this.saisies()[id] ?? { montant: null, motif: '' };
  }

  protected saisir(id: number, valeurs: Partial<{ montant: number | null; motif: string }>): void {
    this.saisies.update((s) => ({ ...s, [id]: { ...this.saisie(id), ...valeurs } }));
  }

  /** Positif : il manque de l'argent. Zéro tant que rien n'est saisi. */
  protected ecart(c: Caisse): number {
    const remis = this.saisie(c.technicienId).montant;
    return remis === null ? 0 : c.attendu - remis;
  }

  protected valide(c: Caisse): boolean {
    const { montant, motif } = this.saisie(c.technicienId);
    return montant !== null && montant >= 0 && (this.ecart(c) === 0 || motif.trim() !== '');
  }

  protected async remettre(c: Caisse): Promise<void> {
    this.envoi.set(true);
    this.message.set(null);
    this.erreur.set(null);
    try {
      const { montant, motif } = this.saisie(c.technicienId);
      await this.api.post(`/api/admin/caisse/${c.technicienId}/remises`, {
        montantAttendu: c.attendu,
        montantRemis: montant,
        motif: motif.trim() || null,
      });
      this.saisies.update(({ [c.technicienId]: _, ...reste }) => reste);
      this.message.set(`Remise de ${c.technicien} enregistrée.`);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      await this.charger();
      this.envoi.set(false);
    }
  }

  protected reference(id: number): string {
    return this.references()[id] ?? '';
  }

  protected saisirReference(id: number, valeur: string): void {
    this.references.update((r) => ({ ...r, [id]: valeur }));
  }

  protected async rapprocher(p: AVerifier): Promise<void> {
    this.envoi.set(true);
    this.message.set(null);
    this.erreur.set(null);
    try {
      await this.api.post(`/api/admin/caisse/encaissements/${p.id}/rapprochement`, { reference: this.reference(p.id).trim() });
      this.message.set(`Paiement de la commande ${p.numero} rapproché.`);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      await this.charger();
      this.envoi.set(false);
    }
  }

  private async charger(): Promise<void> {
    try {
      this.vue.set(await this.api.get<VueCaisse>('/api/admin/caisse'));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }
}
