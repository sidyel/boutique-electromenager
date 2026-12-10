import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { Creneau, libelleCreneau, libelleDate } from '../../noyau/rendez-vous/modeles-rendez-vous';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { ApiAdminService } from '../noyau/api-admin.service';
import { LIBELLES_INTERVENTION, LigneRdv, Occupation, Planning } from './modeles-admin-rdv';
import { RdvCommande } from './rdv-commande';

type Vue = 'planning' | 'a-fixer' | 'a-appeler';

interface GroupeZone {
  zone: string;
  occupation: Occupation | undefined;
  lignes: LigneRdv[];
}

interface GroupeJour {
  date: string;
  creneaux: { creneau: Creneau; zones: GroupeZone[] }[];
}

const URL = '/api/admin/rendez-vous';

/** Planning par jour, créneau et zone (places prises sur la capacité), rendez-vous à fixer et clients à appeler. */
@Component({
  selector: 'bi-planning-rdv',
  imports: [FormsModule, RouterLink, Bouton, RdvCommande],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .onglets { display: flex; flex-wrap: wrap; gap: var(--espace-2); }
    .depuis { max-width: 16rem; margin-block-start: var(--espace-3); }
    .aide { margin: var(--espace-3) 0; color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); }
    .jour { margin: var(--espace-4) 0 0; font-size: var(--taille-lg); }
    .jour::first-letter { text-transform: uppercase; }
    .creneau { margin: var(--espace-3) 0 var(--espace-1); font-size: var(--taille-md); }
    .zone { display: flex; justify-content: space-between; gap: var(--espace-3); margin: var(--espace-2) 0; font-weight: 600; }
    .compte { font-family: var(--police-mono); white-space: nowrap; }
    .compte--plein { color: var(--couleur-danger); }
    .liste { list-style: none; margin: 0; padding: 0; display: grid; gap: var(--espace-2); }
    .rdv { display: grid; gap: var(--espace-1); padding: var(--espace-3); background: var(--couleur-surface); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); overflow-wrap: anywhere; }
    .rdv p { margin: 0; }
    .meta { color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); }
    .meme-jour { font-weight: 600; font-size: var(--taille-sm); }
    .actions { display: flex; flex-wrap: wrap; gap: var(--espace-2); }
    .actions a { display: inline-flex; align-items: center; min-height: 2.75rem; }
  `,
  template: `
    <main class="conteneur adm-page">
      <h1 class="adm-titre">Rendez-vous d’installation</h1>
      @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }

      <div class="onglets" role="group" aria-label="Vue">
        <button biBouton type="button" [variante]="vue() === 'planning' ? 'principal' : 'contour'" [attr.aria-pressed]="vue() === 'planning'" (click)="vue.set('planning')">Planning</button>
        <button biBouton type="button" [variante]="vue() === 'a-fixer' ? 'principal' : 'contour'" [attr.aria-pressed]="vue() === 'a-fixer'" (click)="vue.set('a-fixer')">À fixer ({{ aFixer().length }})</button>
        <button biBouton type="button" [variante]="vue() === 'a-appeler' ? 'principal' : 'contour'" [attr.aria-pressed]="vue() === 'a-appeler'" (click)="vue.set('a-appeler')">À appeler ({{ aAppeler().length }})</button>
      </div>

      @if (vue() === 'planning') {
        <label class="adm-etiquette depuis">À partir du
          <input class="adm-saisie" type="date" name="du" [ngModel]="du()" (ngModelChange)="changerDate($event)" />
        </label>
        @for (jour of jours(); track jour.date) {
          <section [attr.aria-label]="date(jour.date)">
            <h2 class="jour">{{ date(jour.date) }}</h2>
            @for (c of jour.creneaux; track c.creneau) {
              <h3 class="creneau">{{ creneau(c.creneau) }}</h3>
              @for (z of c.zones; track z.zone) {
                <p class="zone">
                  <span>{{ z.zone }}</span>
                  @if (z.occupation; as o) {
                    <span class="compte" [class.compte--plein]="o.prises >= o.capacite">{{ o.prises }} / {{ o.capacite }}</span>
                  }
                </p>
                <ul class="liste">
                  @for (r of z.lignes; track r.numero) {
                    <li class="rdv">
                      <p><a [routerLink]="['/admin/commandes', r.numero]">{{ r.numero }}</a> · {{ r.client }}@if (r.dureeCreneaux > 1) { · journée entière }</p>
                      <p class="meta">{{ r.adresse }}</p>
                      <p class="meme-jour">{{ r.technicien ?? 'Sans technicien' }}@if (r.etape) { · {{ etapes[r.etape] }} }</p>
                      @if (r.livraisonMemeJour) { <p class="meme-jour">Livraison prévue le même jour : une seule visite.</p> }
                      <div class="actions">
                        @if (r.telephone) { <a [href]="'tel:' + r.telephone">Appeler {{ r.telephone }}</a> }
                        <button biBouton type="button" variante="contour" [attr.aria-expanded]="ouverte() === r.numero" (click)="basculer(r.numero)">{{ r.etape === 'TERMINEE' ? 'Détail' : 'Déplacer ou annuler' }}</button>
                      </div>
                      @if (ouverte() === r.numero) { <bi-rdv-commande [numero]="r.numero" (modifie)="charger()" /> }
                    </li>
                  }
                </ul>
              }
            }
          </section>
        } @empty {
          <p class="adm-info">Aucun rendez-vous sur les deux semaines affichées.</p>
        }
      } @else {
        <p class="aide">{{ vue() === 'a-fixer' ? 'Installations vendues sans date.' : 'Rappel non parti (pas d’e-mail ou échec), commandes livrées sans rendez-vous, interventions impossibles et rendez-vous à déplacer.' }}</p>
        <ul class="liste">
          @for (r of liste(); track r.numero) {
            <li class="rdv">
              <p><a [routerLink]="['/admin/commandes', r.numero]">{{ r.numero }}</a> · {{ r.client }} · {{ r.zone }}</p>
              @if (r.aAppeler === 'RAPPEL') { <p class="meme-jour">Rappel à faire : rendez-vous {{ r.date ? date(r.date) : '' }}.</p> }
              @if (r.aAppeler === 'SANS_RENDEZ_VOUS') { <p class="meme-jour">Livrée depuis plus de trois jours sans rendez-vous.</p> }
              @if (r.aAppeler === 'LIVRAISON_APRES') { <p class="meme-jour">Rendez-vous prévu avant la livraison : à déplacer.</p> }
              @if (r.aAppeler === 'IMPOSSIBLE') { <p class="meme-jour">Le technicien n’a pas pu intervenir : à replanifier.</p> }
              <p class="meta">{{ r.adresse }}</p>
              <div class="actions">
                @if (r.telephone) { <a [href]="'tel:' + r.telephone">Appeler {{ r.telephone }}</a> }
                <button biBouton type="button" variante="contour" [attr.aria-expanded]="ouverte() === r.numero" (click)="basculer(r.numero)">
                  {{ r.statut === 'A_FIXER' ? 'Fixer' : 'Déplacer ou annuler' }}
                </button>
                @if (vue() === 'a-appeler') { <button biBouton type="button" variante="contour" (click)="appele(r.numero)">Client appelé</button> }
              </div>
              @if (ouverte() === r.numero) { <bi-rdv-commande [numero]="r.numero" (modifie)="charger()" /> }
            </li>
          } @empty {
            <li class="adm-info">Personne dans cette liste.</li>
          }
        </ul>
      }
    </main>
  `,
})
export class PlanningRdv implements OnInit {
  private readonly api = inject(ApiAdminService);

  protected readonly vue = signal<Vue>('planning');
  protected readonly du = signal(new Date().toISOString().slice(0, 10));
  protected readonly planning = signal<Planning>({ occupations: [], rendezVous: [] });
  protected readonly aFixer = signal<LigneRdv[]>([]);
  protected readonly aAppeler = signal<LigneRdv[]>([]);
  protected readonly ouverte = signal<string | null>(null);
  protected readonly erreur = signal<string | null>(null);

  protected readonly liste = computed(() => (this.vue() === 'a-fixer' ? this.aFixer() : this.aAppeler()));
  protected readonly jours = computed(() => grouper(this.planning()));
  protected readonly date = libelleDate;
  protected readonly etapes = LIBELLES_INTERVENTION;

  protected creneau(c: Creneau): string {
    return libelleCreneau(c, 1);
  }

  ngOnInit(): void {
    void this.charger();
  }

  protected changerDate(date: string): void {
    if (!date) return;
    this.du.set(date);
    void this.charger();
  }

  protected basculer(numero: string): void {
    this.ouverte.update((o) => (o === numero ? null : numero));
  }

  protected async charger(): Promise<void> {
    try {
      const [planning, aFixer, aAppeler] = await Promise.all([
        this.api.get<Planning>(`${URL}?du=${this.du()}`),
        this.api.get<LigneRdv[]>(`${URL}/a-fixer`),
        this.api.get<LigneRdv[]>(`${URL}/a-appeler`),
      ]);
      this.planning.set(planning);
      this.aFixer.set(aFixer);
      this.aAppeler.set(aAppeler);
      this.erreur.set(null);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  protected async appele(numero: string): Promise<void> {
    try {
      await this.api.post(`${URL}/${encodeURIComponent(numero)}/appele`, null);
      await this.charger();
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }
}

/**
 * Jour → créneau → zone. Une intervention d'une journée apparaît le matin (son départ) et compte dans les deux
 * créneaux ; un créneau sans départ reste affiché dès qu'il a des places prises.
 */
export function grouper(p: Planning): GroupeJour[] {
  const dates = [...new Set(p.occupations.map((o) => o.date))].sort();
  return dates
    .map((date) => ({
      date,
      creneaux: (['MATIN', 'APRES_MIDI'] as Creneau[])
        .map((creneau) => ({
          creneau,
          zones: p.occupations
            .filter((o) => o.date === date && o.creneau === creneau)
            .map((occupation) => ({
              zone: occupation.zone,
              occupation,
              lignes: p.rendezVous.filter((r) => r.date === date && r.creneau === creneau && r.zoneId === occupation.zoneId),
            }))
            .filter((z) => z.lignes.length > 0 || z.occupation.prises > 0 || z.occupation.capacite === 0),
        }))
        .filter((c) => c.zones.length > 0),
    }))
    .filter((j) => j.creneaux.length > 0);
}
