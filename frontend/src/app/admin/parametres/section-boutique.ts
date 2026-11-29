import { ChangeDetectionStrategy, Component, OnInit, input, output } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { Bouton } from '../../partage/composants/bouton/bouton';
import { DemandeSauvegarde, HoraireOuverture, JOURS, Jour, ParametresSiteAdmin } from './modeles-parametres';

/** Boutique physique : adresse structurée et horaires d'ouverture structurés (données pour Google et la page contact). */
@Component({
  selector: 'bi-section-boutique',
  imports: [FormsModule, Bouton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .plage { display: flex; flex-direction: column; gap: var(--espace-3); padding: var(--espace-3); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); }
    .jours { display: flex; flex-wrap: wrap; gap: var(--espace-2); border: 0; padding: 0; margin: 0; min-width: 0; }
    .jour { display: inline-flex; align-items: center; justify-content: center; min-width: 2.75rem; min-height: 2.75rem; padding-inline: var(--espace-2); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); cursor: pointer; }
    .jour:has(input:checked) { border-color: var(--couleur-accent); background: var(--couleur-accent-leger); font-weight: 600; }
    .jour input { position: absolute; opacity: 0; pointer-events: none; }
    .heures { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: var(--espace-3); }
    .grille { display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--espace-3); }
    @media (min-width: 40rem) { .grille { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); } }
    .case { display: flex; align-items: center; gap: var(--espace-2); min-height: 2.75rem; }
    .case input { width: 1.5rem; height: 1.5rem; }
  `,
  template: `
    <form class="adm-carte adm-formulaire" (ngSubmit)="enregistrer()" aria-labelledby="titre-boutique">
      <h2 id="titre-boutique">Boutique physique</h2>
      <label class="case"><input type="checkbox" name="active" [(ngModel)]="f.active" /> La boutique reçoit des clients : la publier sur Google (données structurées « Store »)</label>
      <p class="adm-info">Une boutique publiée exige la rue, la ville et la région. Elle devient aussi le point de retrait proposé au client.</p>
      <label class="adm-etiquette">Rue
        <input class="adm-saisie" name="rue" autocomplete="off" maxlength="200" [(ngModel)]="f.rue" />
      </label>
      <div class="grille">
        <label class="adm-etiquette">Ville
          <input class="adm-saisie" name="ville" autocomplete="off" maxlength="100" [(ngModel)]="f.ville" />
        </label>
        <label class="adm-etiquette">Région
          <input class="adm-saisie" name="region" autocomplete="off" maxlength="100" placeholder="Dakar" [(ngModel)]="f.region" />
        </label>
        <label class="adm-etiquette">Code postal (facultatif)
          <input class="adm-saisie" name="codePostal" inputmode="numeric" autocomplete="off" maxlength="10" [(ngModel)]="f.codePostal" />
        </label>
      </div>
      <div class="grille">
        <label class="adm-etiquette">Latitude (facultatif)
          <input class="adm-saisie" name="latitude" inputmode="decimal" autocomplete="off" placeholder="14.693425" [(ngModel)]="f.latitude" />
        </label>
        <label class="adm-etiquette">Longitude (facultatif)
          <input class="adm-saisie" name="longitude" inputmode="decimal" autocomplete="off" placeholder="-17.447938" [(ngModel)]="f.longitude" />
        </label>
      </div>

      <fieldset class="adm-formulaire">
        <legend>Horaires d'ouverture ({{ f.horaires.length }}/14 plages)</legend>
        @for (h of f.horaires; track $index; let i = $index) {
          <div class="plage">
            <fieldset class="jours">
              <legend class="adm-info">Jours</legend>
              @for (j of jours; track j.cle) {
                <label class="jour">
                  <input type="checkbox" [name]="'jour-' + i + '-' + j.cle" [checked]="h.jours.includes(j.cle)" (change)="basculerJour(h, j.cle)" />
                  {{ j.libelle }}
                </label>
              }
            </fieldset>
            <div class="heures">
              <label class="adm-etiquette">Ouverture
                <input class="adm-saisie" type="time" [name]="'ouverture-' + i" [(ngModel)]="h.ouverture" />
              </label>
              <label class="adm-etiquette">Fermeture
                <input class="adm-saisie" type="time" [name]="'fermeture-' + i" [(ngModel)]="h.fermeture" />
              </label>
            </div>
            <div class="adm-actions"><button biBouton type="button" variante="fantome" (click)="retirerPlage(i)">Retirer cette plage</button></div>
          </div>
        } @empty {
          <p class="adm-info">Aucun horaire structuré : Google n'affichera pas les heures d'ouverture.</p>
        }
        <div class="adm-actions"><button biBouton type="button" variante="contour" [disabled]="f.horaires.length >= 14" (click)="ajouterPlage()">Ajouter une plage</button></div>
      </fieldset>

      <div class="adm-actions"><button biBouton type="submit" variante="principal" [chargement]="occupe()">Enregistrer la boutique</button></div>
    </form>
  `,
})
export class SectionBoutique implements OnInit {
  readonly p = input.required<ParametresSiteAdmin>();
  readonly occupe = input(false);
  readonly sauver = output<DemandeSauvegarde>();

  protected readonly jours = JOURS;
  protected f = {
    active: false, rue: '', ville: '', region: '', codePostal: '', latitude: '', longitude: '',
    horaires: [] as HoraireOuverture[],
  };

  ngOnInit(): void {
    const b = this.p().boutiquePhysique;
    this.f = {
      active: b.active, rue: b.rue ?? '', ville: b.ville ?? '', region: b.region ?? '', codePostal: b.codePostal ?? '',
      latitude: b.latitude === null ? '' : String(b.latitude), longitude: b.longitude === null ? '' : String(b.longitude),
      horaires: b.horaires.map((h) => ({ jours: [...h.jours], ouverture: h.ouverture, fermeture: h.fermeture })),
    };
  }

  protected basculerJour(h: HoraireOuverture, jour: Jour): void {
    h.jours = h.jours.includes(jour) ? h.jours.filter((j) => j !== jour) : [...h.jours, jour];
  }

  protected ajouterPlage(): void {
    this.f.horaires = [...this.f.horaires, { jours: ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY'], ouverture: '09:00', fermeture: '19:00' }];
  }

  protected retirerPlage(i: number): void {
    this.f.horaires = this.f.horaires.filter((_, rang) => rang !== i);
  }

  protected enregistrer(): void {
    const nombre = (v: string): number | null => (v.trim() === '' ? null : Number(v.replace(',', '.')));
    this.sauver.emit({
      section: 'boutique-physique',
      corps: {
        active: this.f.active, rue: this.f.rue.trim(), ville: this.f.ville.trim(), region: this.f.region.trim(), codePostal: this.f.codePostal.trim(),
        latitude: nombre(this.f.latitude), longitude: nombre(this.f.longitude), horaires: this.f.horaires,
      },
    });
  }
}
