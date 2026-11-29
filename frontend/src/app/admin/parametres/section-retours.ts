import { ChangeDetectionStrategy, Component, OnInit, input, output } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { Bouton } from '../../partage/composants/bouton/bouton';
import { DemandeSauvegarde, ParametresSiteAdmin } from './modeles-parametres';

/** Politique de retour (affichée au client et publiée pour Google : MerchantReturnPolicy). */
@Component({
  selector: 'bi-section-retours',
  imports: [FormsModule, Bouton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .case { display: flex; align-items: center; gap: var(--espace-2); min-height: 2.75rem; }
    .case input { width: 1.5rem; height: 1.5rem; flex: none; }
    .apercu { margin: 0; padding: var(--espace-3); background: var(--couleur-fond); border-left: 3px solid var(--couleur-accent); }
  `,
  template: `
    <form class="adm-carte adm-formulaire" (ngSubmit)="enregistrer()" aria-labelledby="titre-retours">
      <h2 id="titre-retours">Politique de retour</h2>
      <label class="case"><input type="checkbox" name="acceptes" [(ngModel)]="f.acceptes" /> Les retours sont acceptés</label>
      @if (f.acceptes) {
        <label class="adm-etiquette">Délai de retour (jours)
          <input class="adm-saisie" name="delai" type="number" inputmode="numeric" min="1" max="365" required [(ngModel)]="f.delaiJours" />
        </label>
        <label class="adm-etiquette">Frais de retour
          <select class="adm-saisie" name="frais" [(ngModel)]="f.frais">
            <option value="GRATUIT">Gratuits</option>
            <option value="A_LA_CHARGE_DU_CLIENT">À la charge du client</option>
          </select>
        </label>
        <label class="case"><input type="checkbox" name="enBoutique" [(ngModel)]="f.enBoutique" /> Retour en boutique</label>
        <label class="case"><input type="checkbox" name="parLivreur" [(ngModel)]="f.parLivreur" /> Reprise par un livreur</label>
      }
      <p class="apercu" aria-live="polite"><strong>Ce que lira le client :</strong> {{ phrase() }}</p>
      <div class="adm-actions"><button biBouton type="submit" variante="principal" [chargement]="occupe()">Enregistrer la politique de retour</button></div>
    </form>
  `,
})
export class SectionRetours implements OnInit {
  readonly p = input.required<ParametresSiteAdmin>();
  readonly occupe = input(false);
  readonly sauver = output<DemandeSauvegarde>();

  protected f = { acceptes: true, delaiJours: 7 as number | null, frais: 'GRATUIT' as 'GRATUIT' | 'A_LA_CHARGE_DU_CLIENT', enBoutique: true, parLivreur: false };

  ngOnInit(): void {
    const r = this.p().retours;
    this.f = { acceptes: r.acceptes, delaiJours: r.delaiJours ?? 7, frais: r.frais, enBoutique: r.enBoutique, parLivreur: r.parLivreur };
  }

  protected phrase(): string {
    if (!this.f.acceptes) return 'Les retours ne sont pas acceptés.';
    const modes = [this.f.enBoutique ? 'en boutique' : null, this.f.parLivreur ? 'par un livreur' : null].filter(Boolean).join(' ou ');
    const frais = this.f.frais === 'GRATUIT' ? 'Retour gratuit' : 'Frais de retour à votre charge';
    return `Retour possible sous ${this.f.delaiJours ?? '…'} jour(s)${modes ? ', ' + modes : ''}. ${frais}.`;
  }

  protected enregistrer(): void {
    this.sauver.emit({
      section: 'retours',
      corps: { acceptes: this.f.acceptes, delaiJours: this.f.acceptes ? this.f.delaiJours : null, frais: this.f.frais, enBoutique: this.f.enBoutique, parLivreur: this.f.parLivreur },
    });
  }
}
