import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { SeoService } from '../../noyau/seo/seo.service';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { ApiAdminService } from '../noyau/api-admin.service';

interface Reglages {
  messageWhatsappConfirmation: string;
  emailsNouvellesCommandes: string[];
}

/** Réglages du service client : message WhatsApp prérempli et destinataires de l'e-mail « nouvelle commande ». */
@Component({
  selector: 'bi-reglages-commandes',
  imports: [FormsModule, Bouton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  template: `
    <section class="conteneur adm-page" style="max-width: 40rem">
      <h1 class="adm-titre">Réglages des commandes</h1>
      <form class="adm-formulaire" (ngSubmit)="enregistrer()">
        <label class="adm-etiquette">Message WhatsApp de confirmation
          <textarea class="adm-saisie" name="message" rows="4" maxlength="500" required [(ngModel)]="message"></textarea>
          <small>Variables : [nom du site], [prenom], [numero]. Le message est prérempli, le conseiller peut le modifier avant l'envoi.</small>
        </label>
        <label class="adm-etiquette">Destinataires de l'e-mail « nouvelle commande » (un par ligne)
          <textarea class="adm-saisie" name="emails" rows="4" autocapitalize="none" [(ngModel)]="emails"></textarea>
          <small>Les commandes à confirmer passent en tête dans l'objet. Aucune donnée du client n'est envoyée dans l'e-mail.</small>
        </label>
        @if (info()) { <p class="adm-info" role="status">{{ info() }}</p> }
        @if (erreur()) { <p class="adm-erreur" role="alert">{{ erreur() }}</p> }
        <button biBouton type="submit" [chargement]="envoi()">Enregistrer</button>
      </form>
    </section>
  `,
})
export class ReglagesCommandes implements OnInit {
  private readonly api = inject(ApiAdminService);
  protected readonly erreur = signal<string | null>(null);
  protected readonly info = signal<string | null>(null);
  protected readonly envoi = signal(false);
  protected message = '';
  protected emails = '';

  constructor() {
    inject(SeoService).definirPage({ titre: 'Réglages des commandes', indexable: false });
  }

  async ngOnInit(): Promise<void> {
    try {
      const r = await this.api.get<Reglages>('/api/admin/parametres/commandes');
      this.message = r.messageWhatsappConfirmation;
      this.emails = r.emailsNouvellesCommandes.join('\n');
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  protected async enregistrer(): Promise<void> {
    if (this.envoi()) return;
    this.envoi.set(true);
    this.erreur.set(null);
    this.info.set(null);
    try {
      const corps = {
        messageWhatsappConfirmation: this.message,
        emailsNouvellesCommandes: this.emails.split(/[\n,;]+/).map((a) => a.trim()).filter(Boolean),
      };
      const r = await this.api.put<Reglages>('/api/admin/parametres/commandes', corps);
      this.emails = r.emailsNouvellesCommandes.join('\n');
      this.info.set('Réglages enregistrés.');
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.envoi.set(false);
    }
  }
}
