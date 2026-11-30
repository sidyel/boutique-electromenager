import { ChangeDetectionStrategy, Component, OnInit, inject, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { ApiAdminService } from '../noyau/api-admin.service';
import { ReglagesMessages } from './modeles-parametres';

const URL = '/api/admin/parametres/commandes';

/** Message WhatsApp prérempli du service client et destinataires de l'e-mail « nouvelle commande ». */
@Component({
  selector: 'bi-section-messages',
  imports: [FormsModule, Bouton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `.apercu { margin: 0; padding: var(--espace-3); background: var(--couleur-fond); border-left: 3px solid var(--couleur-accent); overflow-wrap: anywhere; }`,
  template: `
    <form class="adm-carte adm-formulaire" (ngSubmit)="enregistrer(false)" aria-labelledby="titre-messages">
      <h2 id="titre-messages">Messages de l'équipe</h2>
      <label class="adm-etiquette">Message WhatsApp de confirmation
        <textarea class="adm-saisie" name="message" rows="4" maxlength="500" required [(ngModel)]="message"></textarea>
        <small>Variables : [nom du site], [prenom], [numero]. Le message est prérempli, le conseiller peut le modifier avant l'envoi. Jamais visible du public.</small>
      </label>
      <p class="apercu" aria-live="polite"><strong>Exemple :</strong> {{ exemple() }}</p>
      <label class="adm-etiquette">Destinataires de l'e-mail « nouvelle commande » (un par ligne)
        <textarea class="adm-saisie" name="emails" rows="4" autocapitalize="none" inputmode="email" [(ngModel)]="emails"></textarea>
        <small>Dix adresses au plus. Aucune donnée du client n'est envoyée dans l'e-mail.</small>
      </label>
      @if (avertissements().length) {
        <div class="adm-carte" role="alert">
          <strong>À vérifier avant d'enregistrer</strong>
          <ul>@for (a of avertissements(); track a) { <li>{{ a }}</li> }</ul>
          <div class="adm-actions">
            <button biBouton type="button" variante="principal" [chargement]="envoi()" (click)="enregistrer(true)">Enregistrer quand même</button>
            <button biBouton type="button" variante="fantome" (click)="avertissements.set([])">Modifier le message</button>
          </div>
        </div>
      }
      @if (info()) { <p class="adm-info" role="status">{{ info() }}</p> }
      @if (erreur()) { <p class="adm-erreur" role="alert">{{ erreur() }}</p> }
      <div class="adm-actions"><button biBouton type="submit" variante="principal" [chargement]="envoi()">Enregistrer les messages</button></div>
    </form>
  `,
})
export class SectionMessages implements OnInit {
  private readonly api = inject(ApiAdminService);

  readonly nomSite = input('Boutique');

  /** Les réglages ont changé : la page recharge les paramètres (version, points de préparation). */
  readonly rechargement = output<void>();

  protected readonly erreur = signal<string | null>(null);
  protected readonly info = signal<string | null>(null);
  protected readonly envoi = signal(false);
  protected readonly avertissements = signal<string[]>([]);
  private version = 0;
  protected message = '';
  protected emails = '';

  async ngOnInit(): Promise<void> {
    try {
      const r = await this.api.get<ReglagesMessages>(URL);
      this.message = r.messageWhatsappConfirmation;
      this.emails = r.emailsNouvellesCommandes.join('\n');
      this.version = r.version;
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  protected exemple(): string {
    return this.message.replace('[nom du site]', this.nomSite()).replace('[prenom]', 'Awa').replace('[numero]', 'BI-240101-0001');
  }

  protected async enregistrer(confirmer: boolean): Promise<void> {
    if (this.envoi()) return;
    this.envoi.set(true);
    this.erreur.set(null);
    this.info.set(null);
    try {
      const r = await this.api.put<ReglagesMessages>(`${URL}?version=${this.version}${confirmer ? '&confirmer=true' : ''}`, {
        messageWhatsappConfirmation: this.message,
        emailsNouvellesCommandes: this.emails.split(/[\n,;]+/).map((a) => a.trim()).filter(Boolean),
      });
      this.emails = r.emailsNouvellesCommandes.join('\n');
      this.version = r.version;
      this.avertissements.set([]);
      this.info.set('Messages enregistrés.');
      this.rechargement.emit();
    } catch (e) {
      const lue = lireErreur(e);
      const avert = (e as { error?: { avertissements?: string[] } }).error?.avertissements;
      if (lue.code === 'AVERTISSEMENT' && avert?.length) {
        this.avertissements.set(avert);
      } else {
        this.erreur.set(lue.message);
        if (lue.code === 'MODIFICATION_CONCURRENTE') await this.ngOnInit();
      }
    } finally {
      this.envoi.set(false);
    }
  }
}
