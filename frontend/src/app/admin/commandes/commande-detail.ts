import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { SeoService } from '../../noyau/seo/seo.service';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';
import { DetailCommande, LIBELLES_STATUTS, MOTIFS_ANNULATION, MotifAnnulation, StatutCommande } from './modeles-commande';

const ANNULABLES: StatutCommande[] = ['EN_ATTENTE_PAIEMENT', 'EN_ATTENTE_CONFIRMATION', 'CONFIRMEE'];
const LIVRABLES: StatutCommande[] = ['CONFIRMEE', 'PAYEE', 'EN_PREPARATION', 'EXPEDIEE'];

/** Fiche d'une commande et ses actions : confirmer, préparer, expédier, livrer et encaisser, annuler, renvoyer le lien. */
@Component({
  selector: 'bi-commande-detail',
  imports: [FormsModule, DatePipe, RouterLink, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  template: `
    <section class="conteneur adm-page">
      <p><a routerLink="/admin/commandes">← Commandes</a></p>
      @if (message()) { <p class="adm-info" role="status">{{ message() }}</p> }
      @if (erreur()) { <p class="adm-erreur" role="alert">{{ erreur() }}</p> }

      @if (d(); as c) {
        <h1 class="adm-titre"><span class="adm-mono">{{ c.numero }}</span> · {{ libelle(c.statut) }}</h1>
        <div class="adm-carte">
          <p style="margin: 0">{{ c.nomClient || 'Client sans nom' }} · <a [href]="c.contact.lienAppel" class="adm-mono">{{ c.contact.telephone }}</a>
            · <a [href]="c.contact.lienWhatsapp" target="_blank" rel="noopener noreferrer">WhatsApp</a></p>
          @if (c.emailClient) { <p style="margin: 0">{{ c.emailClient }}</p> }
          @if (c.adresse) { <p style="margin: 0">Livraison : {{ c.adresse }}</p> }
          <p style="margin-bottom: 0">Passée le {{ c.dateCreation | date: 'dd/MM/yyyy HH:mm' }} ·
            {{ c.modePaiement === 'A_LA_LIVRAISON' ? 'paiement à la livraison' : 'paiement en ligne' }}</p>
          @if (c.motifAnnulation) {
            <p class="adm-alerte" style="margin-top: var(--espace-3)">Annulée : {{ c.motifAnnulation }}{{ c.precisionAnnulation ? ' — ' + c.precisionAnnulation : '' }}</p>
          }
        </div>

        <h2 style="font-size: var(--taille-lg)">Articles</h2>
        <div class="adm-tableau-conteneur">
          <table class="adm-tableau adm-tableau--fiches">
            <thead><tr><th>Article</th><th>Quantité</th><th>Prix</th><th>Total</th></tr></thead>
            <tbody>
              @for (l of c.lignes; track l.sku) {
                <tr>
                  <td data-libelle="Article">{{ l.nom }}<br /><small>{{ l.variante }} · <span class="adm-mono">{{ l.sku }}</span></small></td>
                  <td data-libelle="Quantité">{{ l.quantite }}</td>
                  <td data-libelle="Prix">{{ l.prixUnitaire | prixFcfa }}</td>
                  <td data-libelle="Total">{{ l.total | prixFcfa }}</td>
                </tr>
              }
            </tbody>
          </table>
        </div>
        <p>Sous-total {{ c.sousTotal | prixFcfa }} · livraison {{ c.fraisLivraison | prixFcfa }}
          @if (c.remise) { · remise −{{ c.remise | prixFcfa }} } · <strong>total {{ c.total | prixFcfa }}</strong></p>

        <h2 style="font-size: var(--taille-lg)">Actions</h2>
        <div class="adm-actions">
          @if (c.statut === 'EN_ATTENTE_CONFIRMATION') {
            <button biBouton type="button" [disabled]="envoi()" (click)="simple('confirmer', 'Commande confirmée.')">Confirmer</button>
          }
          @if (c.statut === 'CONFIRMEE' || c.statut === 'PAYEE') {
            <button biBouton type="button" variante="secondaire" [disabled]="envoi()" (click)="simple('preparer', 'Mise en préparation.')">Mettre en préparation</button>
          }
          @if (c.statut === 'CONFIRMEE' || c.statut === 'PAYEE' || c.statut === 'EN_PREPARATION') {
            <button biBouton type="button" variante="secondaire" [disabled]="envoi()" (click)="simple('expedier', 'Commande expédiée, le client est prévenu.')">Expédier</button>
          }
          @if (livrable(c.statut)) {
            <button biBouton type="button" [disabled]="envoi()" (click)="formulaire.set(formulaire() === 'livraison' ? null : 'livraison')">Livrer et encaisser</button>
          }
          @if (annulable(c.statut)) {
            <button biBouton type="button" variante="danger" [disabled]="envoi()" (click)="formulaire.set(formulaire() === 'annulation' ? null : 'annulation')">Annuler</button>
          }
          <button biBouton type="button" variante="fantome" [disabled]="envoi()" (click)="simple('renvoyer-lien-suivi', 'Nouveau lien de suivi envoyé au client.')">Renvoyer le lien de suivi</button>
        </div>

        @if (formulaire() === 'annulation') {
          <form class="adm-carte adm-formulaire" style="margin-top: var(--espace-4)" (ngSubmit)="annuler()">
            <h3 style="margin: 0">Motif</h3>
            @for (m of motifs; track m.code) {
              <label class="adm-case"><input type="radio" name="motif" [value]="m.code" [(ngModel)]="motif" /><span>{{ m.libelle }}</span></label>
            }
            @if (motif === 'AUTRE') {
              <label class="adm-etiquette">Précision
                <textarea class="adm-saisie" name="precision" rows="2" maxlength="500" required [(ngModel)]="precision"></textarea>
              </label>
            }
            <button biBouton type="submit" variante="danger" [disabled]="!motif" [chargement]="envoi()">Annuler la commande</button>
          </form>
        }

        @if (formulaire() === 'livraison') {
          <form class="adm-carte adm-formulaire" style="margin-top: var(--espace-4)" (ngSubmit)="livrer(c)">
            <h3 style="margin: 0">Livraison</h3>
            @if (c.modePaiement === 'A_LA_LIVRAISON') {
              <label class="adm-etiquette">Montant encaissé (FCFA)
                <input class="adm-saisie" name="montant" type="text" inputmode="numeric" required [(ngModel)]="montantRecu" />
              </label>
              <label class="adm-etiquette">Moyen d'encaissement
                <select class="adm-saisie" name="moyen" [(ngModel)]="moyen">
                  <option value="ESPECES">Espèces</option>
                  <option value="WAVE_LIVREUR">Wave remis au livreur</option>
                  <option value="ORANGE_MONEY_LIVREUR">Orange Money remis au livreur</option>
                  <option value="AUTRE">Autre</option>
                </select>
              </label>
              <label class="adm-etiquette">Encaissé par (livreur)
                <input class="adm-saisie" name="par" autocomplete="off" [(ngModel)]="encaissePar" />
              </label>
              @if (ecart(c) > 0) {
                <label class="adm-etiquette">Motif de l'écart ({{ ecart(c) | prixFcfa }})
                  <select class="adm-saisie" name="ecart" [(ngModel)]="motifEcart">
                    <option value="MONNAIE_MANQUANTE">Monnaie manquante</option>
                    <option value="ARTICLE_CONTESTE">Article contesté</option>
                    <option value="REMISE_ACCORDEE">Remise accordée</option>
                    <option value="AUTRE">Autre</option>
                  </select>
                </label>
              }
            } @else {
              <p>Commande réglée en ligne : la livraison suffit.</p>
            }
            <button biBouton type="submit" [chargement]="envoi()">Enregistrer la livraison</button>
          </form>
        }

        <h2 style="font-size: var(--taille-lg)">Historique</h2>
        <ul style="padding-inline-start: var(--espace-4)">
          @for (h of c.historique; track h.date) {
            <li>{{ h.date | date: 'dd/MM HH:mm' }} · {{ libelle(h.nouveauStatut) }} · {{ h.auteur }}{{ h.commentaire ? ' — ' + h.commentaire : '' }}</li>
          }
        </ul>
      }
    </section>
  `,
})
export class CommandeDetail implements OnInit {
  /** Numéro de la route `/admin/commandes/:numero` (liaison des paramètres de route). */
  readonly numero = input.required<string>();

  private readonly api = inject(ApiAdminService);
  protected readonly motifs = MOTIFS_ANNULATION;
  protected readonly d = signal<DetailCommande | null>(null);
  protected readonly erreur = signal<string | null>(null);
  protected readonly message = signal<string | null>(null);
  protected readonly envoi = signal(false);
  protected readonly formulaire = signal<'annulation' | 'livraison' | null>(null);

  protected motif: MotifAnnulation | '' = '';
  protected precision = '';
  protected montantRecu = '';
  protected moyen = 'ESPECES';
  protected encaissePar = '';
  protected motifEcart = 'MONNAIE_MANQUANTE';

  constructor() {
    inject(SeoService).definirPage({ titre: 'Commande', indexable: false });
  }

  ngOnInit(): void {
    void this.charger();
  }

  protected libelle(s: StatutCommande): string {
    return LIBELLES_STATUTS[s];
  }

  protected annulable(s: StatutCommande): boolean {
    return ANNULABLES.includes(s);
  }

  protected livrable(s: StatutCommande): boolean {
    return LIVRABLES.includes(s);
  }

  protected ecart(c: DetailCommande): number {
    const recu = Number(this.montantRecu.replace(/\s/g, ''));
    return Number.isFinite(recu) && this.montantRecu !== '' && recu < c.total ? c.total - recu : 0;
  }

  private async charger(): Promise<void> {
    try {
      this.d.set(await this.api.get<DetailCommande>(`/api/admin/commandes/${this.numero()}`));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  protected async simple(action: string, succes: string): Promise<void> {
    await this.executer(() => this.api.post(`/api/admin/commandes/${this.numero()}/${action}`), succes);
  }

  protected async annuler(): Promise<void> {
    if (!this.motif) return;
    const corps = { motif: this.motif, precision: this.precision.trim() || null };
    await this.executer(() => this.api.post(`/api/admin/commandes/${this.numero()}/annuler`, corps), 'Commande annulée.');
    this.formulaire.set(null);
  }

  protected async livrer(c: DetailCommande): Promise<void> {
    const alaLivraison = c.modePaiement === 'A_LA_LIVRAISON';
    const montant = Number(this.montantRecu.replace(/\s/g, ''));
    const corps = alaLivraison
      ? {
          montantRecu: montant,
          moyen: this.moyen,
          encaissePar: this.encaissePar.trim() || null,
          motifEcart: this.ecart(c) > 0 ? this.motifEcart : null,
        }
      : null;
    await this.executer(() => this.api.post(`/api/admin/commandes/${this.numero()}/livrer`, corps ?? undefined), 'Livraison enregistrée.');
    this.formulaire.set(null);
  }

  private async executer(action: () => Promise<unknown>, succes: string): Promise<void> {
    if (this.envoi()) return;
    this.envoi.set(true);
    this.erreur.set(null);
    this.message.set(null);
    try {
      await action();
      this.message.set(succes);
      await this.charger();
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.envoi.set(false);
    }
  }
}
