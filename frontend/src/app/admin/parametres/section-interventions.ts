import { ChangeDetectionStrategy, Component, OnInit, inject, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { ApiAdminService } from '../noyau/api-admin.service';

const URL = '/api/admin/parametres/interventions';

interface Reglages {
  version: number;
  numeroWave: string | null;
  numeroOrangeMoney: string | null;
  conservationPhotosMois: number;
}

/** Numéros marchands montrés aux techniciens et conservation des photos d'intervention. */
@Component({
  selector: 'bi-section-interventions',
  imports: [FormsModule, Bouton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  template: `
    <form class="adm-carte adm-formulaire" (ngSubmit)="enregistrer()" aria-labelledby="titre-interventions">
      <h2 id="titre-interventions">Interventions des techniciens</h2>
      <p class="adm-info">Réglages sensibles : le code de votre application d'authentification sera demandé à l'enregistrement.</p>
      @if (f(); as f) {
        <label class="adm-etiquette">Numéro marchand Wave
          <input class="adm-saisie" name="numeroWave" inputmode="tel" maxlength="29" [(ngModel)]="f.numeroWave" />
          <small>Le numéro de la boutique, jamais celui d'une personne. Vide : pas de Wave sur place.</small>
        </label>
        <label class="adm-etiquette">Numéro marchand Orange Money
          <input class="adm-saisie" name="numeroOrangeMoney" inputmode="tel" maxlength="29" [(ngModel)]="f.numeroOrangeMoney" />
          <small>Vide : pas d'Orange Money sur place.</small>
        </label>
        <label class="adm-etiquette">Conservation des photos d'intervention (mois)
          <input class="adm-saisie" name="conservationPhotosMois" type="number" inputmode="numeric" min="1" max="120" required
            [(ngModel)]="f.conservationPhotosMois" />
          <small>Passé ce délai, elles sont supprimées définitivement, chaque nuit.</small>
        </label>
      }
      @if (info()) { <p class="adm-info" role="status">{{ info() }}</p> }
      @if (erreur()) { <p class="adm-erreur" role="alert">{{ erreur() }}</p> }
      <div class="adm-actions"><button biBouton type="submit" variante="principal" [chargement]="envoi()">Enregistrer (code demandé)</button></div>
    </form>
  `,
})
export class SectionInterventions implements OnInit {
  private readonly api = inject(ApiAdminService);

  /** La version des paramètres a changé : la page les recharge. */
  readonly rechargement = output<void>();

  protected readonly erreur = signal<string | null>(null);
  protected readonly info = signal<string | null>(null);
  protected readonly envoi = signal(false);
  protected readonly f = signal<Reglages | null>(null);

  async ngOnInit(): Promise<void> {
    try {
      this.f.set(await this.api.get<Reglages>(URL));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  protected async enregistrer(): Promise<void> {
    const f = this.f();
    if (!f || this.envoi()) return;
    this.envoi.set(true);
    this.erreur.set(null);
    this.info.set(null);
    try {
      const { version, ...corps } = f;
      this.f.set(await this.api.put<Reglages>(`${URL}?version=${version}`, corps));
      this.info.set('Réglages des interventions enregistrés.');
      this.rechargement.emit();
    } catch (e) {
      const lue = lireErreur(e);
      this.erreur.set(lue.message);
      if (lue.code === 'MODIFICATION_CONCURRENTE') await this.ngOnInit();
    } finally {
      this.envoi.set(false);
    }
  }
}
