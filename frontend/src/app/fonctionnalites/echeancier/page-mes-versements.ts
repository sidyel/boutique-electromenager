import { ChangeDetectionStrategy, Component, DestroyRef, DOCUMENT, afterNextRender, inject, input, signal } from '@angular/core';
import { Meta } from '@angular/platform-browser';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { EcheancierService } from '../../noyau/echeancier/echeancier.service';
import { EtatEcheancier } from '../../noyau/echeancier/modeles-echeancier';
import { SeoService } from '../../noyau/seo/seo.service';
import { BlocEcheancier } from '../../partage/composants/bloc-echeancier/bloc-echeancier';
import { Squelette } from '../../partage/composants/squelette/squelette';

/**
 * « Mes versements » depuis un e-mail de rappel (`/mes-versements/:jeton`) : ne montre que l'échéancier et permet de
 * payer le prochain versement. noindex, `no-referrer`, contenu chargé dans le navigateur seulement.
 */
@Component({
  selector: 'bi-page-mes-versements',
  imports: [BlocEcheancier, Squelette],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="conteneur page">
      <h1>Mes versements</h1>
      @if (absent()) {
        <p>Ce lien n’est plus valable. Contactez-nous avec votre numéro de commande.</p>
      } @else if (etat(); as e) {
        @if (erreur(); as m) { <p class="erreur" role="alert">{{ m }}</p> }
        <bi-bloc-echeancier [etat]="e" [urlRecu]="urlRecu" [reference]="e.numero" [occupe]="occupe()" (payer)="payer()" />
      } @else {
        <bi-squelette forme="bloc" hauteur="14rem" />
      }
    </div>
  `,
  styles: `
    .page { display: grid; gap: var(--espace-4); max-width: 40rem; padding-block: var(--espace-5); min-height: 70dvh; align-content: start; }
    h1 { margin: 0; font-size: var(--taille-xl); }
    .erreur { margin: 0; color: var(--couleur-danger); }
  `,
})
export class PageMesVersements {
  readonly jeton = input.required<string>();

  private readonly service = inject(EcheancierService);
  private readonly document = inject(DOCUMENT);
  protected readonly etat = signal<EtatEcheancier | null>(null);
  protected readonly absent = signal(false);
  protected readonly occupe = signal(false);
  protected readonly erreur = signal<string | null>(null);
  protected readonly urlRecu = (recu: string): string => this.service.urlRecuLien(this.jeton(), recu);

  constructor() {
    inject(SeoService).definirPage({ titre: 'Mes versements', indexable: false });
    const meta = inject(Meta);
    meta.updateTag({ name: 'referrer', content: 'no-referrer' });
    inject(DestroyRef).onDestroy(() => meta.removeTag("name='referrer'"));
    afterNextRender(() => void this.charger());
  }

  private async charger(): Promise<void> {
    try {
      this.etat.set(await this.service.parLien(this.jeton()));
    } catch {
      this.absent.set(true);
    }
  }

  protected async payer(): Promise<void> {
    if (this.occupe()) return;
    this.occupe.set(true);
    this.erreur.set(null);
    try {
      this.document.location.assign(await this.service.payerParLien(this.jeton()));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
      this.occupe.set(false);
    }
  }
}
