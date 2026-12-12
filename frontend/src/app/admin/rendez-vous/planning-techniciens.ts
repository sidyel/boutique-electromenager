import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { Creneau, libelleDate } from '../../noyau/rendez-vous/modeles-rendez-vous';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { ApiAdminService } from '../noyau/api-admin.service';
import { AffectationTechnicien } from './affectation-technicien';
import { InterventionPlanning, LIBELLES_INTERVENTION, VuePlanning, ajouterJours } from './modeles-admin-rdv';
import { libelleDuree } from '../../noyau/rendez-vous/modeles-rendez-vous';
import { VisitesPlanning } from '../devis/visites-planning';

type Groupement = 'technicien' | 'zone';

interface Rangee {
  cle: string;
  nom: string;
  technicienId: number | null;
  cases: { date: string; absent: boolean; creneaux: { creneau: Creneau; interventions: InterventionPlanning[] }[] }[];
}

const CRENEAUX: Creneau[] = ['MATIN', 'APRES_MIDI'];
const LIBELLES: Record<Creneau, string> = { MATIN: 'Matin', APRES_MIDI: 'Après-midi' };
const URL = '/api/admin/rendez-vous/planning';

/**
 * Planning des techniciens, au jour ou à la semaine, par technicien ou par zone. Tableau sur ordinateur (avec
 * affectation), liste en lecture seule sur téléphone. En tête : les interventions à réaffecter et les créneaux qui ont
 * plus d'interventions que de techniciens disponibles.
 */
@Component({
  selector: 'bi-planning-techniciens',
  imports: [FormsModule, RouterLink, Bouton, AffectationTechnicien, VisitesPlanning],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .outils { display: flex; flex-wrap: wrap; align-items: end; gap: var(--espace-2) var(--espace-3); margin-block-end: var(--espace-3); }
    .groupe { display: flex; gap: var(--espace-1); }
    .outils label { margin: 0; }
    .alerte ul { margin: var(--espace-1) 0 0; padding-inline-start: var(--espace-4); }
    .alerte a, .liste a, .liste-mobile > section > a { display: inline-flex; align-items: center; min-height: 2.75rem; }
    .grille { display: none; }
    .liste { display: grid; gap: var(--espace-2); margin: 0; padding: 0; list-style: none; }
    .jour { margin: var(--espace-4) 0 var(--espace-2); font-size: var(--taille-lg); }
    .jour::first-letter, th::first-letter { text-transform: uppercase; }
    .rdv { display: grid; gap: var(--espace-1); padding: var(--espace-2); background: var(--couleur-surface); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); overflow-wrap: anywhere; font-size: var(--taille-sm); }
    .rdv p { margin: 0; }
    .rdv--alerte { border-color: var(--couleur-danger); border-width: 2px; }
    .meta { color: var(--couleur-texte-secondaire); }
    .marque { font-weight: 600; }
    .creneau { margin: var(--espace-2) 0 var(--espace-1); font-size: var(--taille-xs); font-weight: 600; color: var(--couleur-texte-secondaire); text-transform: uppercase; }
    .panneau { margin-block: var(--espace-3); }
    @media (min-width: 62rem) {
      .liste-mobile { display: none; }
      .grille { display: block; overflow-x: auto; }
      table { width: 100%; border-collapse: collapse; table-layout: fixed; }
      .semaine table { min-width: 68rem; }
      th, td { border: 1px solid var(--couleur-bordure); padding: var(--espace-2); vertical-align: top; text-align: start; }
      th { font-size: var(--taille-sm); }
      th.entete { width: 11rem; }
      td.absent { background: var(--couleur-fond); }
      th a { display: inline-flex; align-items: center; min-height: 2.75rem; font-weight: 400; }
    }
  `,
  template: `
    <main class="conteneur adm-page">
      <h1 class="adm-titre">Planning des techniciens</h1>
      @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }

      <div class="outils">
        <div class="groupe" role="group" aria-label="Période">
          <button biBouton type="button" [variante]="jours() === 1 ? 'principal' : 'contour'" [attr.aria-pressed]="jours() === 1" (click)="periode(1)">Jour</button>
          <button biBouton type="button" [variante]="jours() === 7 ? 'principal' : 'contour'" [attr.aria-pressed]="jours() === 7" (click)="periode(7)">Semaine</button>
        </div>
        <div class="groupe">
          <button biBouton type="button" variante="contour" aria-label="Période précédente" (click)="deplacer(-1)">←</button>
          <button biBouton type="button" variante="contour" aria-label="Période suivante" (click)="deplacer(1)">→</button>
        </div>
        <label class="adm-etiquette">À partir du
          <input class="adm-saisie" type="date" name="du" [ngModel]="du()" (ngModelChange)="aller($event)" />
        </label>
        <label class="adm-etiquette">Afficher par
          <select class="adm-saisie" name="groupement" [ngModel]="groupement()" (ngModelChange)="groupement.set($event)">
            <option value="technicien">Technicien</option>
            <option value="zone">Zone</option>
          </select>
        </label>
        <label class="adm-etiquette">Zone
          <select class="adm-saisie" name="zone" [ngModel]="zone()" (ngModelChange)="zone.set($event)">
            <option [ngValue]="null">Toutes</option>
            @for (z of zones(); track z.id) { <option [ngValue]="z.id">{{ z.nom }}</option> }
          </select>
        </label>
        <a class="adm-lien" routerLink="/admin/techniciens">Compétences et absences</a>
      </div>

      @if (vue(); as v) {
        @if (v.aReaffecter.length) {
          <section class="adm-alerte alerte" aria-label="Interventions à réaffecter">
            <strong>{{ v.aReaffecter.length }} intervention(s) à réaffecter</strong>
            <ul>
              @for (i of v.aReaffecter; track i.rendezVousId) {
                <li>{{ date(i.date) }}, {{ libelles[i.creneau].toLowerCase() }} : {{ i.technicien }}
                  {{ i.aReaffecter === 'ABSENT' ? 'est absent' : 'n’a plus de compte actif' }}
                  <button biBouton type="button" variante="contour" (click)="ouvrir(i)">Réaffecter {{ i.numero }}</button></li>
              }
            </ul>
          </section>
        }
        @if (v.surcharges.length) {
          <section class="adm-alerte alerte" aria-label="Créneaux en surcharge">
            <strong>Pas assez de techniciens</strong>
            <ul>
              @for (s of v.surcharges; track s.date + s.creneau) {
                <li>{{ date(s.date) }}, {{ libelles[s.creneau].toLowerCase() }} : {{ s.interventions }} intervention(s) pour {{ s.disponibles }} technicien(s) disponible(s)</li>
              }
            </ul>
          </section>
        }

        @if (ouverte(); as i) {
          <section class="adm-carte adm-formulaire panneau" [attr.aria-label]="'Affectation de la commande ' + i.numero">
            <p><strong><a [routerLink]="['/admin/commandes', i.numero]">{{ i.numero }}</a></strong> · {{ date(i.date) }},
              {{ libelles[i.creneau].toLowerCase() }} · {{ i.zone }}</p>
            <bi-affectation-technicien [numero]="i.numero" [technicienId]="i.technicienId" [verrouille]="commencee(i)"
              (modifie)="charger()" />
            <div class="adm-actions"><button biBouton type="button" variante="contour" (click)="ouverte.set(null)">Fermer</button></div>
          </section>
        }

        <div class="grille" [class.semaine]="jours() === 7">
          <table>
            <thead>
              <tr>
                <th class="entete" scope="col">{{ groupement() === 'zone' ? 'Zone' : 'Technicien' }}</th>
                @for (j of v.jours; track j) { <th scope="col">{{ date(j) }}@if (v.fermes.includes(j)) { · fermé }</th> }
              </tr>
            </thead>
            <tbody>
              @for (r of rangees(); track r.cle) {
                <tr>
                  <th scope="row">{{ r.nom }}
                    @if (r.technicienId !== null && jours() === 1) {
                      <br /><a routerLink="/admin/planning/feuille-de-route" [queryParams]="{ technicien: r.technicienId, date: du() }">Feuille de route</a>
                    }
                  </th>
                  @for (c of r.cases; track c.date) {
                    <td [class.absent]="c.absent">
                      @if (c.absent) { <p class="marque">Absent</p> }
                      @for (s of c.creneaux; track s.creneau) {
                        @if (s.interventions.length) {
                          <p class="creneau">{{ libelles[s.creneau] }}</p>
                          @for (i of s.interventions; track i.rendezVousId) {
                            <article class="rdv" [class.rdv--alerte]="i.aReaffecter">
                              <p><a [routerLink]="['/admin/commandes', i.numero]">{{ i.numero }}</a></p>
                              <p>{{ i.quartier }} · {{ i.client }}</p>
                              @if (jours() === 1) { <p class="meta">{{ i.prestations.join(', ') }}</p> }
                              <p class="marque">{{ groupement() === 'zone' ? (i.technicien ?? 'Sans technicien') : i.zone }}</p>
                              @for (m of mentions(i); track m) { <p class="marque">{{ m }}</p> }
                              @if (!commencee(i)) {
                                <button biBouton type="button" variante="contour" [attr.aria-label]="'Affecter la commande ' + i.numero" (click)="ouvrir(i)">Affecter</button>
                              }
                            </article>
                          }
                        }
                      }
                    </td>
                  }
                </tr>
              } @empty {
                <tr><td [attr.colspan]="v.jours.length + 1">Aucune intervention ni technicien.</td></tr>
              }
            </tbody>
          </table>
        </div>

        <div class="liste-mobile">
          @for (j of v.jours; track j) {
            <section [attr.aria-label]="date(j)">
              <h2 class="jour">{{ date(j) }}@if (v.fermes.includes(j)) { · fermé }</h2>
              @for (r of rangees(); track r.cle) {
                @if (duJour(r, j); as c) {
                  @if (c.absent || compte(c) > 0) {
                    <h3 class="creneau">{{ r.nom }}@if (c.absent) { · absent }</h3>
                    @if (r.technicienId !== null && compte(c) > 0) {
                      <a class="adm-lien" routerLink="/admin/planning/feuille-de-route" [queryParams]="{ technicien: r.technicienId, date: j }">Feuille de route</a>
                    }
                    <ul class="liste">
                      @for (s of c.creneaux; track s.creneau) {
                        @for (i of s.interventions; track i.rendezVousId) {
                          <li class="rdv" [class.rdv--alerte]="i.aReaffecter">
                            <p class="marque">{{ libelles[s.creneau] }} · {{ i.zone }}</p>
                            <p><a [routerLink]="['/admin/commandes', i.numero]">{{ i.numero }}</a> · {{ i.client }} · {{ i.quartier }}</p>
                            <p class="meta">{{ i.prestations.join(', ') }}</p>
                            <p>{{ i.technicien ?? 'Sans technicien' }}</p>
                            @for (m of mentions(i); track m) { <p class="marque">{{ m }}</p> }
                          </li>
                        }
                      }
                    </ul>
                  }
                }
              }
              @if (aucune(j)) { <p class="meta">Aucune intervention.</p> }
            </section>
          }
        </div>
      }
      <bi-visites-planning [du]="du()" [jours]="jours()" />
    </main>
  `,
})
export class PlanningTechniciens implements OnInit {
  private readonly api = inject(ApiAdminService);

  protected readonly du = signal(new Date().toISOString().slice(0, 10));
  protected readonly jours = signal<1 | 7>(7);
  protected readonly groupement = signal<Groupement>('technicien');
  protected readonly zone = signal<number | null>(null);
  protected readonly vue = signal<VuePlanning | null>(null);
  protected readonly ouverte = signal<InterventionPlanning | null>(null);
  protected readonly erreur = signal<string | null>(null);
  protected readonly date = libelleDate;
  protected readonly libelles = LIBELLES;

  /** Zones présentes dans la période : de quoi filtrer. */
  protected readonly zones = computed(() => {
    const noms = new Map((this.vue()?.interventions ?? []).map((i) => [i.zoneId, i.zone]));
    return [...noms].map(([id, nom]) => ({ id, nom })).sort((a, b) => a.nom.localeCompare(b.nom));
  });
  protected readonly rangees = computed<Rangee[]>(() => {
    const v = this.vue();
    return v ? rangees(v, this.groupement(), this.zone()) : [];
  });

  ngOnInit(): void {
    void this.charger();
  }

  protected periode(jours: 1 | 7): void {
    this.jours.set(jours);
    void this.charger();
  }

  protected aller(date: string): void {
    if (!date) return;
    this.du.set(date);
    void this.charger();
  }

  protected deplacer(sens: number): void {
    this.aller(ajouterJours(this.du(), sens * this.jours()));
  }

  protected ouvrir(i: InterventionPlanning): void {
    this.ouverte.set(i);
    if (typeof window !== 'undefined') window.scrollTo?.({ top: 0 });
  }

  protected commencee(i: InterventionPlanning): boolean {
    return i.etape !== null && i.etape !== 'IMPOSSIBLE';
  }

  protected mentions(i: InterventionPlanning): string[] {
    const mentions: string[] = [];
    if (i.dureeCreneaux > 1) mentions.push(libelleDuree(i.dureeCreneaux));
    if (i.etape) mentions.push(LIBELLES_INTERVENTION[i.etape]);
    if (!i.confirmee) mentions.push('Commande à confirmer');
    if (i.aReaffecter) mentions.push('À réaffecter');
    if (i.memeAdresse.length) mentions.push(`Même client et même adresse : ${i.memeAdresse.join(', ')}`);
    return mentions;
  }

  protected duJour(r: Rangee, date: string): Rangee['cases'][number] | undefined {
    return r.cases.find((c) => c.date === date);
  }

  protected compte(c: Rangee['cases'][number]): number {
    return c.creneaux.reduce((n, s) => n + s.interventions.length, 0);
  }

  protected aucune(date: string): boolean {
    return !this.rangees().some((r) => {
      const c = this.duJour(r, date);
      return c && (c.absent || this.compte(c) > 0);
    });
  }

  protected async charger(): Promise<void> {
    try {
      const vue = await this.api.get<VuePlanning>(`${URL}?du=${this.du()}&jours=${this.jours()}`);
      this.vue.set(vue);
      // le panneau ouvert suit l'état relu (nouveau technicien)
      const ouverte = this.ouverte();
      if (ouverte) {
        const relue = [...vue.interventions, ...vue.aReaffecter].find((i) => i.rendezVousId === ouverte.rendezVousId);
        if (relue) this.ouverte.set(relue);
      }
      this.erreur.set(null);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }
}

/**
 * Une rangée par technicien (plus « Sans technicien ») ou par zone. Une intervention d'une journée figure le matin,
 * son départ.
 */
export function rangees(v: VuePlanning, groupement: Groupement, zone: number | null): Rangee[] {
  const interventions = v.interventions.filter((i) => zone === null || i.zoneId === zone);
  const bases: { cle: string; nom: string; technicienId: number | null; absences: string[]; garder: (i: InterventionPlanning) => boolean }[] =
    groupement === 'zone'
      ? [...new Map(interventions.map((i) => [i.zoneId, i.zone]))]
          .sort((a, b) => a[1].localeCompare(b[1]))
          .map(([id, nom]) => ({ cle: `z${id}`, nom, technicienId: null, absences: [], garder: (i) => i.zoneId === id }))
      : [
          ...(interventions.some((i) => i.technicienId === null)
            ? [{ cle: 'sans', nom: 'Sans technicien', technicienId: null, absences: [], garder: (i: InterventionPlanning) => i.technicienId === null }]
            : []),
          ...v.techniciens
            .filter((t) => zone === null || t.zoneIds.includes(zone) || interventions.some((i) => i.technicienId === t.id))
            .map((t) => ({ cle: `t${t.id}`, nom: t.nom, technicienId: t.id, absences: t.absences, garder: (i: InterventionPlanning) => i.technicienId === t.id })),
        ];
  return bases.map((b) => ({
    cle: b.cle,
    nom: b.nom,
    technicienId: b.technicienId,
    cases: v.jours.map((date) => ({
      date,
      absent: b.absences.includes(date),
      creneaux: CRENEAUX.map((creneau) => ({
        creneau,
        interventions: interventions.filter((i) => b.garder(i) && i.date === date && i.creneau === creneau),
      })),
    })),
  }));
}
