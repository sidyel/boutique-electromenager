import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { SessionService } from '../../noyau/auth/session.service';
import { SeoService } from '../../noyau/seo/seo.service';
import { ReglementsCommande } from '../devis/reglements-commande';
import { LivraisonPrevue } from './livraison-prevue';
import { VersementsCommande } from '../echeancier/versements-commande';
import { SurCommandeCommande } from './sur-commande-commande';
import { RdvCommande } from '../rendez-vous/rdv-commande';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';
import { DetailCommande, FactureFiche, LIBELLES_STATUTS, MOTIFS_ANNULATION, MotifAnnulation, StatutCommande } from './modeles-commande';
import { RetourClient } from './retour-client';

const ANNULABLES: StatutCommande[] = ['EN_ATTENTE_PAIEMENT', 'EN_ATTENTE_CONFIRMATION', 'CONFIRMEE'];
const LIVRABLES: StatutCommande[] = ['CONFIRMEE', 'PAYEE', 'EN_PREPARATION', 'EXPEDIEE'];

type Formulaire = 'annulation' | 'livraison' | 'retour' | 'ecart' | null;

/**
 * Fiche d'une commande et ses actions : confirmer, préparer, expédier, livrer et encaisser, annuler, renvoyer le lien,
 * et, pour l'administration, retour client et régularisation d'un écart d'encaissement. Pensée pour 360 px : une seule
 * colonne, actions pleine largeur et zones tactiles de 44 px.
 */
@Component({
  selector: 'bi-commande-detail',
  imports: [FormsModule, DatePipe, RouterLink, Bouton, PrixFcfaPipe, RetourClient, RdvCommande, ReglementsCommande, VersementsCommande, LivraisonPrevue, SurCommandeCommande],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .fiche { display: flex; flex-direction: column; gap: var(--espace-4); }
    .fiche h1, .fiche h2 { margin: 0; }
    .fiche h2 { font-size: var(--taille-lg); }
    .fiche p { margin: 0; overflow-wrap: anywhere; }
    .fiche__actions { display: grid; grid-template-columns: 1fr; gap: var(--espace-2); }
    .fiche__lien { display: inline-flex; align-items: center; min-height: 2.75rem; }
    .fiche__pieces { margin: 0; padding: 0; list-style: none; }
    .fiche__pieces li { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: var(--espace-2); padding-block: var(--espace-2); border-bottom: 1px solid var(--couleur-bordure); }
    .fiche__pieces small { color: var(--couleur-texte-secondaire); }
    .fiche__histo { margin: 0; padding: 0; list-style: none; }
    .fiche__histo li { padding-block: var(--espace-2); border-bottom: 1px solid var(--couleur-bordure); overflow-wrap: anywhere; }
    @media (min-width: 48rem) {
      .fiche__actions { grid-template-columns: repeat(auto-fit, minmax(12rem, max-content)); }
    }
  `,
  template: `
    <section class="conteneur adm-page fiche">
      <a class="fiche__lien" routerLink="/admin/commandes">← Commandes</a>
      @if (message()) { <p class="adm-info" role="status">{{ message() }}</p> }
      @if (erreur()) { <p class="adm-erreur" role="alert">{{ erreur() }}</p> }

      @if (d(); as c) {
        <h1 class="adm-titre"><span class="adm-mono">{{ c.numero }}</span> · {{ libelle(c.statut) }}</h1>
        <div class="adm-carte">
          <p>{{ c.nomClient || 'Client sans nom' }} · <a [href]="c.contact.lienAppel" class="adm-mono">{{ c.contact.telephone }}</a>
            · <a [href]="c.contact.lienWhatsapp" target="_blank" rel="noopener noreferrer">WhatsApp</a></p>
          @if (c.emailClient) { <p>{{ c.emailClient }}</p> }
          @if (c.adresse) { <p>Livraison : {{ c.adresse }}</p> }
          <p>Passée le {{ c.dateCreation | date: 'dd/MM/yyyy HH:mm' }} ·
            {{ c.modePaiement === 'A_LA_LIVRAISON' ? 'paiement à la livraison' : c.modePaiement === 'SUR_DEVIS' ? 'sur devis (acompte puis solde)' : c.modePaiement === 'ACOMPTE_SOLDE' ? 'acompte puis solde à la livraison' : c.modePaiement === 'ECHELONNE' ? 'paiement en plusieurs fois' : 'paiement en ligne' }}</p>
          @if (c.motifAnnulation) {
            <p class="adm-alerte">Annulée : {{ c.motifAnnulation }}{{ c.precisionAnnulation ? ' — ' + c.precisionAnnulation : '' }}</p>
          }
        </div>

        @if (c.ecart.montant > 0) {
          <p class="adm-alerte" role="status">
            <strong>Écart d'encaissement : {{ c.ecart.montant | prixFcfa }} à régulariser.</strong>
            @if (administration()) { &ngsp;<a routerLink="/admin/ecarts">Voir les écarts</a> }
          </p>
        }
        @if (c.ecart.perteMontant) {
          <p class="adm-info" role="status">
            Écart de {{ c.ecart.perteMontant | prixFcfa }} clôturé en perte ({{ c.ecart.perteMotif }}).
          </p>
        }
        @for (r of c.remises; track r.id) {
          @if (r.statut === 'A_REMETTRE') {
            <p class="adm-alerte" role="status">
              <strong>{{ r.montant | prixFcfa }} à remettre au client en main propre</strong> (avoir {{ r.avoir }}).
              @if (administration()) { &ngsp;<a routerLink="/admin/remises">Marquer remis</a> }
            </p>
          }
        }
        @for (p of aRembourser(); track p.id) {
          <p class="adm-alerte" role="status">
            <strong>{{ (p.montantARembourser ?? p.montant) | prixFcfa }} à rembourser au client</strong>
            ({{ p.fournisseur }}). Le service financier le marque remboursé dans « Remboursements ».
          </p>
        }

        <h2>Articles</h2>
        <div class="adm-tableau-conteneur">
          <table class="adm-tableau adm-tableau--fiches">
            <thead><tr><th>Article</th><th>Quantité</th><th>Prix</th><th>Total</th></tr></thead>
            <tbody>
              @for (l of c.lignes; track $index) {
                @if (l.pack && l.pack !== c.lignes[$index - 1]?.pack) {
                  <tr><td colspan="4"><strong>{{ l.pack }}</strong></td></tr>
                }
                <tr>
                  <td data-libelle="Article">{{ l.nom }}<br /><small>@if (l.variante) { {{ l.variante }} · }<span class="adm-mono">{{ l.sku }}</span></small></td>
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

        <h2>Actions</h2>
        <div class="fiche__actions">
          @if (c.statut === 'EN_ATTENTE_CONFIRMATION' && !c.acompteAttendu) {
            <button biBouton type="button" [disabled]="envoi()" (click)="simple('confirmer', 'Commande confirmée.')">Confirmer</button>
          }
          @if (c.statut === 'CONFIRMEE' || c.statut === 'PAYEE') {
            <button biBouton type="button" variante="secondaire" [disabled]="envoi()" (click)="simple('preparer', 'Mise en préparation.')">Mettre en préparation</button>
          }
          @if (c.statut === 'CONFIRMEE' || c.statut === 'PAYEE' || c.statut === 'EN_PREPARATION') {
            <button biBouton type="button" variante="secondaire" [disabled]="envoi()" (click)="simple('expedier', 'Commande expédiée, le client est prévenu.')">Expédier</button>
          }
          @if (livrable(c.statut)) {
            <button biBouton type="button" [disabled]="envoi()" (click)="basculer('livraison')">Livrer et encaisser</button>
          }
          @if (peutRetourner()) {
            <button biBouton type="button" variante="secondaire" [disabled]="envoi()" (click)="basculer('retour')">Retour client</button>
          }
          @if (peutRegulariser()) {
            <button biBouton type="button" variante="secondaire" [disabled]="envoi()" (click)="basculer('ecart')">Régulariser l'écart par un avoir</button>
          }
          @if (annulable(c.statut)) {
            <button biBouton type="button" variante="danger" [disabled]="envoi()" (click)="basculer('annulation')">Annuler</button>
          }
          <button biBouton type="button" variante="fantome" [disabled]="envoi()" (click)="simple('renvoyer-lien-suivi', 'Nouveau lien de suivi envoyé au client.')">Renvoyer le lien de suivi</button>
        </div>

        @if (c.modeLivraison === 'DOMICILE') { <bi-livraison-prevue [numero]="c.numero" /> }
        <bi-rdv-commande [numero]="c.numero" />

        @if (c.modePaiement === 'ACOMPTE_SOLDE') {
          <bi-sur-commande-commande [numero]="c.numero" [telephone]="c.contact.telephone" (modifie)="apresVersement()" />
        }
        @if (c.modePaiement === 'ACOMPTE_SOLDE' || c.modePaiement === 'ECHELONNE') {
          <bi-versements-commande [numero]="c.numero" (modifie)="apresVersement()" />
        }

        @if (c.modePaiement === 'SUR_DEVIS') {
          <bi-reglements-commande [numero]="c.numero" (modifie)="apresVersement()" />
        }

        @if (formulaire() === 'retour' || formulaire() === 'ecart') {
          <bi-retour-client [detail]="c" [mode]="formulaire() === 'ecart' ? 'ecart' : 'retour'"
                            (termine)="apresRetour($event)" (fermer)="formulaire.set(null)" />
        }

        @if (creditee(); as x) {
          <bi-retour-client [detail]="x.detail" [complementaire]="x.numero"
                            (termine)="apresRetour($event)" (fermer)="complementaire.set(null)" />
        }

        @if (formulaire() === 'annulation') {
          <form class="adm-carte adm-formulaire" (ngSubmit)="annuler()">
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
          <form class="adm-carte adm-formulaire" (ngSubmit)="livrer(c)">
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

        @if (c.facture) {
          <h2>Facture et avoirs</h2>
          <ul class="fiche__pieces">
            <li>
              <span><span class="adm-mono">{{ c.facture.numero }}</span><br /><small>Facture · {{ c.facture.totalTtc | prixFcfa }}</small></span>
              <button biBouton type="button" variante="secondaire" (click)="telecharger('/api/admin/factures/' + c.facture.numero + '/pdf', c.facture.numero + '.pdf')">Télécharger le PDF</button>
            </li>
            @for (a of c.avoirs; track a.numero) {
              <li>
                <span><span class="adm-mono">{{ a.numero }}</span><br /><small>Avoir · {{ a.totalTtc | prixFcfa }} · {{ a.date | date: 'dd/MM/yyyy' }} · {{ a.motif }}</small></span>
                <button biBouton type="button" variante="secondaire" (click)="telecharger('/api/admin/avoirs/' + a.numero + '/pdf', a.numero + '.pdf')">Télécharger le PDF</button>
              </li>
            }
          </ul>
        }

        @for (x of c.complementaires ?? []; track x.facture.numero) {
          <ul class="fiche__pieces">
            <li>
              <span><span class="adm-mono">{{ x.facture.numero }}</span><br /><small>Facture complémentaire (suppléments) · {{ x.facture.totalTtc | prixFcfa }}</small></span>
              <span class="adm-actions">
                <button biBouton type="button" variante="secondaire" (click)="telecharger('/api/admin/factures/' + x.facture.numero + '/pdf', x.facture.numero + '.pdf')">Télécharger le PDF</button>
                @if (administration() && resteACrediter(x.facture)) {
                  <button biBouton type="button" variante="secondaire" (click)="crediter(x.facture.numero)">Faire un avoir</button>
                }
              </span>
            </li>
            @for (a of x.avoirs; track a.numero) {
              <li>
                <span><span class="adm-mono">{{ a.numero }}</span><br /><small>Avoir · {{ a.totalTtc | prixFcfa }} · {{ a.date | date: 'dd/MM/yyyy' }} · {{ a.motif }}</small></span>
                <button biBouton type="button" variante="secondaire" (click)="telecharger('/api/admin/avoirs/' + a.numero + '/pdf', a.numero + '.pdf')">Télécharger le PDF</button>
              </li>
            }
          </ul>
        }

        <h2>Historique</h2>
        <ul class="fiche__histo">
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
  /** `?mode=ecart` ouvre directement la régularisation de l'écart par un avoir (lien depuis la liste des écarts). */
  readonly mode = input<string>();

  private readonly api = inject(ApiAdminService);
  private readonly session = inject(SessionService);
  protected readonly motifs = MOTIFS_ANNULATION;
  protected readonly d = signal<DetailCommande | null>(null);
  protected readonly erreur = signal<string | null>(null);
  protected readonly message = signal<string | null>(null);
  protected readonly envoi = signal(false);
  protected readonly formulaire = signal<Formulaire>(null);

  protected readonly administration = computed(() => ['ADMIN', 'SUPER_ADMIN'].includes(this.session.utilisateur()?.role ?? ''));
  /** Retour client : commande livrée et facturée qui a encore quelque chose à créditer (administration seulement). */
  protected readonly peutRetourner = computed(() => {
    const c = this.d();
    return this.administration() && c?.statut === 'LIVREE' && !!c.facture && c.facture.lignes.some((l) => l.restante > 0);
  });
  protected readonly peutRegulariser = computed(() => {
    const c = this.d();
    return this.administration() && !!c?.facture && c.ecart.montant > 0 && c.facture.lignes.some((l) => l.restante > 0);
  });
  protected readonly aRembourser = computed(() => (this.d()?.paiements ?? []).filter((p) => p.statut === 'A_REMBOURSER'));

  /** Facture complémentaire en cours de crédit. */
  protected readonly complementaire = signal<string | null>(null);
  protected readonly creditee = computed(() => {
    const c = this.d();
    const x = c?.complementaires?.find((f) => f.facture.numero === this.complementaire());
    return c && x ? { numero: x.facture.numero, detail: { ...c, facture: x.facture } } : null;
  });

  protected resteACrediter(facture: FactureFiche): boolean {
    return facture.lignes.some((l) => l.restante > 0);
  }

  protected crediter(numero: string): void {
    this.formulaire.set(null);
    this.complementaire.set(this.complementaire() === numero ? null : numero);
  }

  protected motif: MotifAnnulation | '' = '';
  protected precision = '';
  protected montantRecu = '';
  protected moyen = 'ESPECES';
  protected encaissePar = '';
  protected motifEcart = 'MONNAIE_MANQUANTE';

  constructor() {
    inject(SeoService).definirPage({ titre: 'Commande', indexable: false });
  }

  async ngOnInit(): Promise<void> {
    await this.charger();
    if (this.mode() === 'ecart' && this.peutRegulariser()) this.formulaire.set('ecart');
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

  protected basculer(f: Exclude<Formulaire, null>): void {
    this.formulaire.set(this.formulaire() === f ? null : f);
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

  /** Retour ou avoir de régularisation enregistré : on referme le formulaire et on relit la fiche. */
  /** Un acompte confirme la commande : statut et actions se relisent. */
  protected apresVersement(): Promise<void> {
    return this.charger();
  }

  protected async apresRetour(resume: string): Promise<void> {
    this.formulaire.set(null);
    this.complementaire.set(null);
    this.erreur.set(null);
    this.message.set(resume);
    await this.charger();
    if (typeof window !== 'undefined') window.scrollTo({ top: 0 });
  }

  protected async telecharger(url: string, nom: string): Promise<void> {
    this.erreur.set(null);
    try {
      await this.api.telecharger(url, undefined, nom);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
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
