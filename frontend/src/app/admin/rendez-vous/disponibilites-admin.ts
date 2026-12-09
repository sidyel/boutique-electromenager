import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { Creneau, libelleCreneau, libelleDate } from '../../noyau/rendez-vous/modeles-rendez-vous';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { ApiAdminService } from '../noyau/api-admin.service';

interface Exception {
  id: number;
  zoneId: number;
  zone: string;
  date: string;
  creneau: Creneau | null;
  capacite: number;
  motif: string | null;
}

interface Reglages {
  exceptions: Exception[];
  joursFermes: { date: string; libelle: string }[];
  joursHebdomadaires: number[];
}

interface Zone {
  id: number;
  nom: string;
  capaciteCreneau: number;
  installationDisponible: boolean;
}

const URL = '/api/admin/disponibilites';
const JOURS = ['Lundi', 'Mardi', 'Mercredi', 'Jeudi', 'Vendredi', 'Samedi', 'Dimanche'];

/** Capacité des créneaux : exceptions par date, jours fermés de la semaine et jours fermés de l'année. */
@Component({
  selector: 'bi-disponibilites-admin',
  imports: [FormsModule, RouterLink, Bouton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .liste { list-style: none; margin: 0; padding: 0; display: grid; gap: var(--espace-2); }
    .ligne { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: var(--espace-2); padding-block: var(--espace-2); border-bottom: 1px solid var(--couleur-bordure); }
    .ligne span:first-child { flex: 1 1 14rem; }
    .grille { display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--espace-3); }
    @media (min-width: 40rem) { .grille { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); } }
    .semaine { display: grid; grid-template-columns: repeat(auto-fit, minmax(8rem, 1fr)); margin: 0; padding: 0; border: 0; }
    .case { display: flex; align-items: center; gap: var(--espace-2); min-height: 2.75rem; }
    .case input { width: 1.5rem; height: 1.5rem; flex: none; }
    h2 { margin: 0; font-size: var(--taille-lg); }
    .aide { margin: 0; color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); }
  `,
  template: `
    <main class="conteneur adm-page">
      <h1 class="adm-titre">Capacités et jours fermés</h1>
      <div aria-live="polite">
        @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
        @if (info(); as i) { <p class="adm-info" role="status">{{ i }}</p> }
      </div>

      <section class="adm-carte adm-formulaire">
        <h2>Capacité habituelle</h2>
        <ul class="liste">
          @for (z of zones(); track z.id) {
            <li class="ligne"><span>{{ z.nom }}</span>
              <span>{{ z.installationDisponible ? z.capaciteCreneau + (z.capaciteCreneau > 1 ? ' interventions par créneau' : ' intervention par créneau') : 'pas d’installation' }}</span></li>
          }
        </ul>
        <p class="aide">La capacité habituelle se règle avec la zone, dans <a routerLink="/admin/parametres">les paramètres</a>.</p>
      </section>

      <form class="adm-carte adm-formulaire" (ngSubmit)="ajouterException()" aria-labelledby="titre-exceptions">
        <h2 id="titre-exceptions">Exceptions par date</h2>
        <p class="aide">Absences, renfort, gros chantier : la valeur remplace la capacité habituelle (0 ferme le créneau). Les rendez-vous déjà pris sont gardés.</p>
        <div class="grille">
          <label class="adm-etiquette">Zone
            <select class="adm-saisie" name="zone" required [(ngModel)]="f.zoneId">
              @for (z of zones(); track z.id) { <option [ngValue]="z.id">{{ z.nom }}</option> }
            </select>
          </label>
          <label class="adm-etiquette">Date <input class="adm-saisie" type="date" name="date" required [(ngModel)]="f.date" /></label>
          <label class="adm-etiquette">Créneau
            <select class="adm-saisie" name="creneau" [(ngModel)]="f.creneau">
              <option [ngValue]="null">Journée entière</option>
              <option value="MATIN">Matin</option>
              <option value="APRES_MIDI">Après-midi</option>
            </select>
          </label>
          <label class="adm-etiquette">Interventions possibles
            <input class="adm-saisie" type="number" inputmode="numeric" name="capacite" min="0" max="1000" required [(ngModel)]="f.capacite" />
          </label>
        </div>
        <label class="adm-etiquette">Motif (facultatif) <input class="adm-saisie" name="motif" maxlength="200" autocomplete="off" [(ngModel)]="f.motif" /></label>
        <div class="adm-actions"><button biBouton type="submit" variante="principal">Enregistrer l’exception</button></div>
        <ul class="liste" aria-label="Exceptions à venir">
          @for (e of reglages()?.exceptions ?? []; track e.id) {
            <li class="ligne">
              <span>{{ date(e.date) }} · {{ creneau(e.creneau) }} · {{ e.zone }} : <strong>{{ e.capacite }}</strong>@if (e.motif) { ({{ e.motif }}) }</span>
              <button biBouton type="button" variante="contour" (click)="supprimerException(e.id)">Retirer</button>
            </li>
          }
        </ul>
      </form>

      <section class="adm-carte adm-formulaire" aria-labelledby="titre-semaine">
        <h2 id="titre-semaine">Jours fermés chaque semaine</h2>
        <fieldset class="semaine">
          <legend class="visuellement-masque">Jours sans intervention</legend>
          @for (nom of nomsJours; track nom; let i = $index) {
            <label class="case"><input type="checkbox" [checked]="hebdomadaires().has(i + 1)" (change)="basculerJour(i + 1)" /> {{ nom }}</label>
          }
        </fieldset>
        <div class="adm-actions"><button biBouton type="button" variante="principal" (click)="enregistrerSemaine()">Enregistrer la semaine</button></div>
      </section>

      <form class="adm-carte adm-formulaire" (ngSubmit)="fermerJour()" aria-labelledby="titre-fermes">
        <h2 id="titre-fermes">Jours fermés de l’année</h2>
        <p class="aide">Tabaski, Korité, Magal… : les dates changent chaque année, ajoutez-les ici.</p>
        <div class="grille">
          <label class="adm-etiquette">Date <input class="adm-saisie" type="date" name="dateFermee" required [(ngModel)]="ferme.date" /></label>
          <label class="adm-etiquette">Libellé <input class="adm-saisie" name="libelle" required maxlength="100" autocomplete="off" [(ngModel)]="ferme.libelle" /></label>
        </div>
        <div class="adm-actions"><button biBouton type="submit" variante="principal">Fermer ce jour</button></div>
        <ul class="liste" aria-label="Jours fermés à venir">
          @for (j of reglages()?.joursFermes ?? []; track j.date) {
            <li class="ligne"><span>{{ date(j.date) }} · {{ j.libelle }}</span>
              <button biBouton type="button" variante="contour" (click)="rouvrir(j.date)">Rouvrir</button></li>
          }
        </ul>
      </form>
    </main>
  `,
})
export class DisponibilitesAdmin implements OnInit {
  private readonly api = inject(ApiAdminService);

  protected readonly zones = signal<Zone[]>([]);
  protected readonly reglages = signal<Reglages | null>(null);
  protected readonly hebdomadaires = signal<ReadonlySet<number>>(new Set());
  protected readonly erreur = signal<string | null>(null);
  protected readonly info = signal<string | null>(null);
  protected readonly nomsJours = JOURS;
  protected f: { zoneId: number | null; date: string; creneau: Creneau | null; capacite: number; motif: string } = {
    zoneId: null,
    date: '',
    creneau: null,
    capacite: 0,
    motif: '',
  };
  protected ferme = { date: '', libelle: '' };
  protected readonly date = libelleDate;

  protected creneau(c: Creneau | null): string {
    return c ? libelleCreneau(c, 1) : 'Journée entière';
  }

  ngOnInit(): void {
    void this.charger();
  }

  private async charger(): Promise<void> {
    try {
      this.zones.set(await this.api.get<Zone[]>('/api/admin/zones-livraison'));
      const reglages = await this.api.get<Reglages>(URL);
      this.reglages.set(reglages);
      this.hebdomadaires.set(new Set(reglages.joursHebdomadaires));
      this.f.zoneId ??= this.zones()[0]?.id ?? null;
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  protected basculerJour(jour: number): void {
    const jours = new Set(this.hebdomadaires());
    if (!jours.delete(jour)) jours.add(jour);
    this.hebdomadaires.set(jours);
  }

  protected ajouterException(): Promise<void> {
    if (this.f.zoneId === null || !this.f.date) return this.refuser('Choisissez une zone et une date.');
    return this.agir(() => this.api.put(`${URL}/exceptions`, { ...this.f, motif: this.f.motif.trim() || null }), 'Exception enregistrée.');
  }

  protected supprimerException(id: number): Promise<void> {
    return this.agir(() => this.api.supprimer(`${URL}/exceptions/${id}`), 'Exception retirée.');
  }

  protected enregistrerSemaine(): Promise<void> {
    return this.agir(() => this.api.put(`${URL}/jours-hebdomadaires`, { jours: [...this.hebdomadaires()] }), 'Semaine enregistrée.');
  }

  protected fermerJour(): Promise<void> {
    if (!this.ferme.date || !this.ferme.libelle.trim()) return this.refuser('Indiquez la date et le libellé.');
    return this.agir(() => this.api.put(`${URL}/jours-fermes/${this.ferme.date}`, { libelle: this.ferme.libelle.trim() }), 'Jour fermé.');
  }

  protected rouvrir(date: string): Promise<void> {
    return this.agir(() => this.api.supprimer(`${URL}/jours-fermes/${date}`), 'Jour rouvert.');
  }

  private async refuser(message: string): Promise<void> {
    this.info.set(null);
    this.erreur.set(message);
  }

  private async agir(action: () => Promise<unknown>, succes: string): Promise<void> {
    this.erreur.set(null);
    this.info.set(null);
    try {
      await action();
      this.info.set(succes);
      await this.charger();
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }
}
