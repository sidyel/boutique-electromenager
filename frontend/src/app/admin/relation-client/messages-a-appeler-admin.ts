import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { SeoService } from '../../noyau/seo/seo.service';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { ApiAdminService } from '../noyau/api-admin.service';

const URL = '/api/admin/messages-a-appeler';

interface MessageAAppeler {
  id: number;
  creeLe: string;
  sujet: string;
  destinataire: string;
  raison: 'QUOTA' | 'ECHEC';
  traiteLe: string | null;
}

/**
 * Messages importants qui n'ont pas pu partir par e-mail (quota du fournisseur atteint, panne) : confirmation de commande,
 * reçu, versement, devis, rendez-vous. L'équipe appelle le client, puis marque le message comme traité.
 */
@Component({
  selector: 'bi-messages-a-appeler-admin',
  imports: [FormsModule, DatePipe, Bouton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .liste { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: var(--espace-3); }
    .message { display: flex; flex-wrap: wrap; gap: var(--espace-2); align-items: center; justify-content: space-between; }
    .message__texte { flex: 1 1 16rem; min-width: 0; overflow-wrap: anywhere; }
    .meta { color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); }
  `,
  template: `
    <main class="conteneur adm-page">
      <h1 class="adm-titre">Messages à appeler</h1>
      <p class="meta">Ces clients n'ont pas reçu l'e-mail qui leur était destiné : appelez-les (le numéro de commande est dans l'objet).</p>
      <div aria-live="polite">
        @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
      </div>
      <label class="adm-etiquette">Afficher
        <select class="adm-saisie" name="traites" [(ngModel)]="traites" (ngModelChange)="charger()">
          <option [ngValue]="false">À appeler</option>
          <option [ngValue]="true">Déjà traités</option>
        </select>
      </label>
      <ul class="liste" aria-label="Messages à appeler">
        @for (m of messages(); track m.id) {
          <li class="adm-carte message">
            <div class="message__texte">
              <strong>{{ m.sujet }}</strong>
              <p class="meta">{{ m.destinataire }} · {{ m.creeLe | date: 'd MMM y, HH:mm' : undefined : 'fr' }} ·
                {{ m.raison === 'QUOTA' ? 'quota d’e-mails atteint' : 'échec d’envoi' }}</p>
            </div>
            @if (!m.traiteLe) {
              <button biBouton type="button" variante="principal" [chargement]="envoi() === m.id" (click)="traiter(m)">Client appelé</button>
            }
          </li>
        } @empty {
          <li class="meta">{{ chargement() ? 'Chargement…' : 'Rien à appeler.' }}</li>
        }
      </ul>
    </main>
  `,
})
export class MessagesAAppelerAdmin implements OnInit {
  private readonly api = inject(ApiAdminService);

  protected readonly messages = signal<MessageAAppeler[]>([]);
  protected readonly erreur = signal<string | null>(null);
  protected readonly chargement = signal(false);
  protected readonly envoi = signal<number | null>(null);
  protected traites = false;

  constructor() {
    inject(SeoService).definirPage({ titre: 'Messages à appeler', indexable: false });
  }

  ngOnInit(): void {
    void this.charger();
  }

  protected async charger(): Promise<void> {
    this.chargement.set(true);
    this.erreur.set(null);
    try {
      this.messages.set(await this.api.get<MessageAAppeler[]>(URL, { traites: String(this.traites) }));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.chargement.set(false);
    }
  }

  protected async traiter(m: MessageAAppeler): Promise<void> {
    this.envoi.set(m.id);
    try {
      await this.api.post<void>(`${URL}/${m.id}/traite`);
      await this.charger();
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.envoi.set(null);
    }
  }
}
