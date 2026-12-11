import { DatePipe } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  DOCUMENT,
  afterNextRender,
  inject,
  input,
  signal,
} from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Meta } from '@angular/platform-browser';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { ConsentementService } from '../../noyau/consentement/consentement.service';
import { DevisService } from '../../noyau/devis/devis.service';
import { DevisClient } from '../../noyau/devis/modeles-devis';
import { SeoService } from '../../noyau/seo/seo.service';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { Champ } from '../../partage/composants/champ/champ';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';

/**
 * Le devis ouvert par le lien reçu par e-mail (`/mon-devis/:jeton`) : lecture, PDF, acceptation ou refus. noindex,
 * `no-referrer`, contenu chargé dans le navigateur seulement.
 */
@Component({
  selector: 'bi-page-mon-devis',
  imports: [ReactiveFormsModule, Bouton, Champ, PrixFcfaPipe, DatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './page-mon-devis.html',
  styleUrl: './page-mon-devis.scss',
})
export class PageMonDevis {
  readonly jeton = input.required<string>();

  private readonly service = inject(DevisService);
  private readonly consentement = inject(ConsentementService);
  private readonly document = inject(DOCUMENT);

  protected readonly devis = signal<DevisClient | null>(null);
  /** Lien inconnu ou devis expiré : le message du serveur. */
  protected readonly indisponible = signal<string | null>(null);
  protected readonly erreur = signal<string | null>(null);
  protected readonly envoi = signal(false);
  protected readonly refusOuvert = signal(false);

  private readonly fb = inject(FormBuilder).nonNullable;
  protected readonly acceptation = this.fb.group({
    nom: ['', [Validators.required, Validators.maxLength(120)]],
    accepte: [false, Validators.requiredTrue],
  });
  protected readonly motif = this.fb.control('', Validators.maxLength(500));

  constructor() {
    inject(SeoService).definirPage({ titre: 'Mon devis', indexable: false });
    const meta = inject(Meta);
    meta.updateTag({ name: 'referrer', content: 'no-referrer' });
    inject(DestroyRef).onDestroy(() => meta.removeTag("name='referrer'"));
    afterNextRender(() => void this.charger());
  }

  protected adressePdf(): string {
    return `${this.service.base(this.jeton())}/pdf`;
  }

  async accepter(): Promise<void> {
    this.acceptation.markAllAsTouched();
    if (this.acceptation.invalid) return;
    const { nom, accepte } = this.acceptation.getRawValue();
    const publicite = this.consentement.publicite();
    await this.repondre(() =>
      this.service.accepter(this.jeton(), {
        nom: nom.trim(),
        accepte,
        consentementPublicitaire: publicite,
        fbp: publicite ? this.cookie('_fbp') : null,
        fbc: publicite ? this.cookie('_fbc') : null,
      }),
    );
  }

  async refuser(): Promise<void> {
    await this.repondre(() => this.service.refuser(this.jeton(), this.motif.value.trim()));
  }

  private async charger(): Promise<void> {
    try {
      this.devis.set(await this.service.lire(this.jeton()));
    } catch (e) {
      const lue = lireErreur(e);
      this.indisponible.set(lue.statut === 404 ? 'Ce lien ne correspond à aucun devis.' : lue.message);
    }
  }

  private async repondre(action: () => Promise<DevisClient>): Promise<void> {
    if (this.envoi()) return;
    this.envoi.set(true);
    this.erreur.set(null);
    try {
      this.devis.set(await action());
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.envoi.set(false);
    }
  }

  private cookie(nom: string): string | null {
    const trouve = this.document.cookie.split('; ').find((c) => c.startsWith(`${nom}=`));
    return trouve ? trouve.slice(nom.length + 1) : null;
  }
}
