import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { lienWhatsApp } from '../../noyau/donnees/parametres-site.service';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';

/** État d'une commande sur commande (`SurCommandeService.Etat`). */
export interface EtatSurCommande {
  numero: string;
  statut: string;
  etape: 'A_VERIFIER' | 'ACOMPTE_DEMANDE' | 'ACOMPTE_RECU';
  paiementComplet: boolean;
  total: number;
  premierVersement: number;
  verse: number;
  verifieeLe: string | null;
  acompteDemandeLe: string | null;
  acompteLimiteLe: string | null;
  expireLe: string | null;
  paiementAVerifierLe: string | null;
  paiementAVerifierPar: string | null;
  paiementDeclareReference: string | null;
  annulationDemandeeLe: string | null;
  delaiJours: number;
  attendAppareil: boolean;
  datePromise: string | null;
  dateLivraison: string | null;
  peutDemanderAnnulation: boolean;
  numeroWave: string | null;
  numeroOrangeMoney: string | null;
  paiementEnLigne: boolean;
  lignes: { ligneId: number; sku: string; nom: string; quantite: number; delaiJours: number; enAttente: boolean }[];
  /** Texte de la demande d'acompte, pour le bouton WhatsApp (null hors de cette étape). */
  messageAcompte: string | null;
}

const ETAPES: Record<EtatSurCommande['etape'], string> = {
  A_VERIFIER: 'À vérifier chez le fournisseur',
  ACOMPTE_DEMANDE: 'Acompte demandé',
  ACOMPTE_RECU: 'Acompte reçu',
};

/**
 * Vente sur commande, sur la fiche d'une commande : vérification puis demande d'acompte, message WhatsApp prêt à
 * envoyer, « Paiement à vérifier », arrivée des appareils, annulation, réouverture après un paiement tardif. Ne
 * s'affiche pas pour une commande ordinaire (404).
 */
@Component({
  selector: 'bi-sur-commande-commande',
  imports: [FormsModule, DatePipe, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrls: ['../admin.scss'],
  template: `
    @if (etat(); as x) {
      <section class="adm-carte adm-formulaire" aria-labelledby="titre-sur-commande">
        <h2 id="titre-sur-commande">Sur commande · {{ libelleEtape(x) }}</h2>
        @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
        @for (l of x.lignes; track l.ligneId) {
          <p class="meta">{{ l.nom }} × {{ l.quantite }} · <span class="adm-mono">{{ l.sku }}</span> · délai promis
            {{ l.delaiJours }} jours · {{ l.enAttente ? 'attend le fournisseur' : 'arrivé, réservé' }}</p>
        }
        <p>{{ x.paiementComplet ? 'Paiement complet' : 'Acompte' }} : <strong>{{ x.premierVersement | prixFcfa }}</strong>
          sur {{ x.total | prixFcfa }} · versé {{ x.verse | prixFcfa }}</p>
        @if (x.acompteLimiteLe) {
          <p class="meta">Date limite : {{ x.acompteLimiteLe | date: 'EEEE d MMMM, HH:mm' : '+0000' }}
            @if (x.expireLe) { · annulation automatique le {{ x.expireLe | date: 'EEEE d MMMM, HH:mm' : '+0000' }} }
            @else if (x.statut === 'EN_ATTENTE_PAIEMENT') { · annulation automatique suspendue }
          </p>
        }
        @if (x.paiementDeclareReference) {
          <p class="adm-alerte">Le client dit avoir payé : référence <span class="adm-mono">{{ x.paiementDeclareReference }}</span>.
            Vérifiez la réception, puis enregistrez le versement ci-dessous.</p>
        } @else if (x.paiementAVerifierLe) {
          <p class="meta">Paiement à vérifier depuis le {{ x.paiementAVerifierLe | date: 'dd/MM/yyyy HH:mm' : '+0000' }}
            ({{ x.paiementAVerifierPar }}).</p>
        }
        @if (x.datePromise) {
          <p class="meta">Livraison promise le {{ x.datePromise | date: 'EEEE d MMMM' }}
            @if (x.dateLivraison && x.dateLivraison !== x.datePromise) { · prévue le {{ x.dateLivraison | date: 'EEEE d MMMM' }} }
          </p>
        }
        @if (x.annulationDemandeeLe) {
          <p class="adm-alerte">Le client demande l’annulation et le remboursement (le {{ x.annulationDemandeeLe | date: 'dd/MM/yyyy' }}).</p>
        }

        <div class="adm-actions">
          @if (x.statut === 'EN_ATTENTE_PAIEMENT' && x.etape === 'A_VERIFIER') {
            <button biBouton type="button" [disabled]="occupe()" (click)="action('demande-acompte')">
              Prix et disponibilité confirmés : demander {{ x.paiementComplet ? 'le paiement' : 'l’acompte' }}
            </button>
          }
          @if (lienWhatsApp(); as lien) {
            <a biBouton variante="secondaire" [href]="lien" target="_blank" rel="noopener noreferrer">Envoyer la demande sur WhatsApp</a>
          }
          @if (x.statut === 'EN_ATTENTE_PAIEMENT' && x.etape === 'ACOMPTE_DEMANDE' && !x.paiementAVerifierLe) {
            <button biBouton variante="secondaire" type="button" [disabled]="occupe()" (click)="action('paiement-a-verifier')">
              Paiement à vérifier (suspend l’annulation)
            </button>
          }
          @if (x.attendAppareil && x.etape === 'ACOMPTE_RECU' && x.statut !== 'ANNULEE') {
            <button biBouton variante="secondaire" type="button" [disabled]="occupe()" (click)="action('arrivee')">
              Appareil arrivé : réserver le stock
            </button>
          }
          @if (x.statut === 'ANNULEE') {
            <button biBouton variante="secondaire" type="button" [disabled]="occupe()" (click)="action('reouverture')">
              Paiement reçu après l’annulation : rouvrir
            </button>
          }
        </div>

        @if (x.statut === 'EN_ATTENTE_PAIEMENT' && x.verse === 0) {
          <form class="adm-formulaire" (ngSubmit)="annulerIndisponible()">
            <label class="adm-etiquette">Indisponible chez le fournisseur, ou à un autre prix : motif
              <input class="adm-saisie" name="motif-indisponible" maxlength="200" autocomplete="off" [(ngModel)]="motif"
                placeholder="Modèle arrêté par le fabricant" />
            </label>
            <div class="adm-actions"><button biBouton variante="danger" type="submit" [disabled]="occupe()">Annuler la commande</button></div>
          </form>
        }
        @if ((x.statut === 'CONFIRMEE' || x.statut === 'EN_ATTENTE_PAIEMENT') && x.verse > 0) {
          <form class="adm-formulaire" (ngSubmit)="annulerEtRembourser()">
            <label class="adm-etiquette">Annuler et rembourser {{ x.verse | prixFcfa }} (sans frais) : motif
              <input class="adm-saisie" name="motif-remboursement" maxlength="200" autocomplete="off" required [(ngModel)]="motifRemboursement"
                placeholder="Retard du fournisseur, demande du client" />
            </label>
            <div class="adm-actions"><button biBouton variante="danger" type="submit" [disabled]="occupe()">Annuler et rembourser</button></div>
          </form>
        }
      </section>
    }
  `,
})
export class SurCommandeCommande implements OnInit {
  readonly numero = input.required<string>();
  /** Téléphone du client (format international) pour le lien WhatsApp. */
  readonly telephone = input<string | null>(null);
  readonly modifie = output<void>();
  private readonly api = inject(ApiAdminService);

  protected readonly etat = signal<EtatSurCommande | null>(null);
  protected readonly erreur = signal<string | null>(null);
  protected readonly occupe = signal(false);
  protected motif = '';
  protected motifRemboursement = '';

  protected readonly lienWhatsApp = computed(() => {
    const x = this.etat();
    return x?.messageAcompte && x.statut === 'EN_ATTENTE_PAIEMENT' ? lienWhatsApp(this.telephone(), x.messageAcompte) : null;
  });

  ngOnInit(): void {
    this.api.get<EtatSurCommande>(this.url()).then(
      (e) => this.etat.set(e),
      (e) => {
        // Commande ordinaire : rien à afficher
        if (!(e instanceof HttpErrorResponse && e.status === 404)) this.erreur.set(lireErreur(e).message);
      },
    );
  }

  protected libelleEtape(x: EtatSurCommande): string {
    return x.statut === 'ANNULEE' ? 'annulée' : ETAPES[x.etape];
  }

  private url(): string {
    return `/api/admin/commandes/${encodeURIComponent(this.numero())}/sur-commande`;
  }

  protected action(nom: 'demande-acompte' | 'paiement-a-verifier' | 'arrivee' | 'reouverture'): Promise<void> {
    return this.executer(async () => this.etat.set(await this.api.post<EtatSurCommande>(`${this.url()}/${nom}`)));
  }

  protected annulerIndisponible(): Promise<void> {
    return this.executer(async () => {
      await this.api.post(`${this.url()}/annulation`, { texte: this.motif.trim() || null });
      this.etat.set(await this.api.get<EtatSurCommande>(this.url()));
    });
  }

  protected annulerEtRembourser(): Promise<void> {
    return this.executer(async () => {
      await this.api.post(`${this.url()}/annulation-remboursement`, { texte: this.motifRemboursement.trim() });
      this.etat.set(await this.api.get<EtatSurCommande>(this.url()));
    });
  }

  private async executer(action: () => Promise<void>): Promise<void> {
    this.erreur.set(null);
    this.occupe.set(true);
    try {
      await action();
      this.modifie.emit();
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.occupe.set(false);
    }
  }
}
