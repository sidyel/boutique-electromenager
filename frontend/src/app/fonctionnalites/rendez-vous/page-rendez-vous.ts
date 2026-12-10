import { ChangeDetectionStrategy, Component, DestroyRef, afterNextRender, computed, inject, input, signal } from '@angular/core';
import { Meta } from '@angular/platform-browser';

import { SeoService } from '../../noyau/seo/seo.service';
import { BlocRendezVous } from '../../partage/composants/bloc-rendez-vous/bloc-rendez-vous';

/**
 * « Choisir mon créneau » depuis un e-mail (`/rendez-vous/:jeton`) : ne montre que le rendez-vous, aucune donnée de la
 * commande. noindex, `no-referrer`, contenu chargé dans le navigateur seulement.
 */
@Component({
  selector: 'bi-page-rendez-vous',
  imports: [BlocRendezVous],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="conteneur page">
      <h1>Mon rendez-vous d’installation</h1>
      @if (absent()) {
        <p>Ce lien ne permet plus de prendre rendez-vous. Contactez-nous avec votre numéro de commande.</p>
      } @else if (navigateur()) {
        <bi-bloc-rendez-vous [base]="base()" (absent)="absent.set(true)" />
      }
    </div>
  `,
  styles: `
    .page { display: grid; gap: var(--espace-4); max-width: 40rem; padding-block: var(--espace-5); }
    h1 { margin: 0; font-size: var(--taille-xl); }
  `,
})
export class PageRendezVous {
  readonly jeton = input.required<string>();

  protected readonly base = computed(() => `/api/rendez-vous/${encodeURIComponent(this.jeton())}`);
  protected readonly navigateur = signal(false);
  protected readonly absent = signal(false);

  constructor() {
    inject(SeoService).definirPage({ titre: 'Mon rendez-vous d’installation', indexable: false });
    const meta = inject(Meta);
    meta.updateTag({ name: 'referrer', content: 'no-referrer' });
    inject(DestroyRef).onDestroy(() => meta.removeTag("name='referrer'"));
    afterNextRender(() => this.navigateur.set(true));
  }
}
