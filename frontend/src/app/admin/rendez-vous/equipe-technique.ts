import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { SessionService } from '../../noyau/auth/session.service';
import { libelleDate } from '../../noyau/rendez-vous/modeles-rendez-vous';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { ApiAdminService } from '../noyau/api-admin.service';
import { EquipeTechnique as Equipe, ProfilTechnicien } from './modeles-admin-rdv';

const URL = '/api/admin/techniciens';
const MOTIFS = { CONGE: 'Congé', MALADIE: 'Maladie', AUTRE: 'Autre' } as const;

/**
 * Compétences (prestations que le technicien sait faire), zones couvertes et absences. L'administration saisit ; le
 * service client consulte.
 */
@Component({
  selector: 'bi-equipe-technique',
  imports: [FormsModule, RouterLink, Bouton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    h2, h3 { margin: 0; }
    h2 { font-size: var(--taille-lg); }
    h3, legend { font-size: var(--taille-md); font-weight: 600; }
    p { margin: 0; }
    .techniciens { display: grid; gap: var(--espace-4); }
    fieldset { border: 0; margin: 0; padding: 0; min-width: 0; }
    .cases { display: grid; grid-template-columns: repeat(auto-fill, minmax(15rem, 1fr)); gap: 0 var(--espace-3); }
    .absences { list-style: none; margin: 0; padding: 0; }
    .absences li { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: var(--espace-2); padding-block: var(--espace-2); border-bottom: 1px solid var(--couleur-bordure); }
    .ajout { display: grid; grid-template-columns: repeat(auto-fit, minmax(10rem, 1fr)); gap: var(--espace-2); align-items: end; }
    .meta { color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); }
  `,
  template: `
    <main class="conteneur adm-page">
      <h1 class="adm-titre">Compétences et absences</h1>
      <p><a class="adm-lien" routerLink="/admin/planning">← Planning des techniciens</a></p>
      <p class="meta">Un technicien sans la compétence d’une prestation n’est pas proposé : il faut confirmer pour l’affecter. Les zones ne font que le placer en tête de liste.</p>
      @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
      @if (message(); as m) { <p class="adm-info" role="status">{{ m }}</p> }

      @if (equipe(); as eq) {
        <div class="techniciens">
          @for (t of actifs(); track t.id) {
            <section class="adm-carte adm-formulaire" [attr.aria-label]="t.nom">
              <h2>{{ t.nom }}</h2>
              @if (!t.prestationIds.length) { <p class="adm-alerte">Aucune compétence saisie : ce technicien n’est proposé nulle part.</p> }
              <fieldset [disabled]="!modifiable()">
                <legend>Prestations qu’il sait faire</legend>
                <div class="cases">
                  @for (p of eq.prestations; track p.id) {
                    <label class="adm-case"><input type="checkbox" [name]="'p' + t.id + '-' + p.id" [checked]="t.prestationIds.includes(p.id)" (change)="cocher(t, 'prestationIds', p.id)" /><span>{{ p.nom }}</span></label>
                  }
                </div>
              </fieldset>
              <fieldset [disabled]="!modifiable()">
                <legend>Zones couvertes</legend>
                <div class="cases">
                  @for (z of eq.zones; track z.id) {
                    <label class="adm-case"><input type="checkbox" [name]="'z' + t.id + '-' + z.id" [checked]="t.zoneIds.includes(z.id)" (change)="cocher(t, 'zoneIds', z.id)" /><span>{{ z.nom }}</span></label>
                  }
                </div>
              </fieldset>
              @if (modifiable()) {
                <div class="adm-actions"><button biBouton type="button" [disabled]="envoi()" (click)="enregistrer(t)">Enregistrer</button></div>
              }

              <h3>Absences</h3>
              <ul class="absences">
                @for (a of t.absences; track a.id) {
                  <li>
                    <span>{{ motifs[a.motif] }} : du {{ date(a.du) }} au {{ date(a.au) }}</span>
                    @if (modifiable()) { <button biBouton type="button" variante="contour" [disabled]="envoi()" (click)="supprimer(t, a.id)">Supprimer</button> }
                  </li>
                } @empty {
                  <li class="meta">Aucune absence prévue.</li>
                }
              </ul>
              @if (modifiable()) {
                <form class="ajout" (ngSubmit)="ajouter(t, du, au, motif)" #f="ngForm">
                  <label class="adm-etiquette">Du <input class="adm-saisie" type="date" name="du" required ngModel #du="ngModel" /></label>
                  <label class="adm-etiquette">Au <input class="adm-saisie" type="date" name="au" required ngModel #au="ngModel" /></label>
                  <label class="adm-etiquette">Motif
                    <select class="adm-saisie" name="motif" ngModel="CONGE" #motif="ngModel">
                      <option value="CONGE">Congé</option><option value="MALADIE">Maladie</option><option value="AUTRE">Autre</option>
                    </select>
                  </label>
                  <button biBouton type="submit" variante="contour" [disabled]="envoi() || f.invalid">Ajouter l’absence</button>
                </form>
              }
            </section>
          } @empty {
            <p class="adm-info">Aucun technicien actif : invitez-en un depuis « Équipe ».</p>
          }
          @if (eq.techniciens.length > actifs().length) {
            <p class="meta">{{ eq.techniciens.length - actifs().length }} compte(s) désactivé(s) non affiché(s).</p>
          }
        </div>
      }
    </main>
  `,
})
export class EquipeTechnique implements OnInit {
  private readonly api = inject(ApiAdminService);
  private readonly session = inject(SessionService);

  protected readonly equipe = signal<Equipe | null>(null);
  protected readonly envoi = signal(false);
  protected readonly erreur = signal<string | null>(null);
  protected readonly message = signal<string | null>(null);
  protected readonly modifiable = computed(() => ['ADMIN', 'SUPER_ADMIN'].includes(this.session.utilisateur()?.role ?? ''));
  protected readonly motifs = MOTIFS;
  protected readonly actifs = computed(() => this.equipe()?.techniciens.filter((t) => t.actif) ?? []);
  protected readonly date = libelleDate;

  ngOnInit(): void {
    void this.charger();
  }

  protected cocher(t: ProfilTechnicien, liste: 'prestationIds' | 'zoneIds', id: number): void {
    t[liste] = t[liste].includes(id) ? t[liste].filter((x) => x !== id) : [...t[liste], id];
  }

  protected enregistrer(t: ProfilTechnicien): Promise<void> {
    return this.agir(
      () => this.api.put(`${URL}/${t.id}/profil`, { prestationIds: t.prestationIds, zoneIds: t.zoneIds }),
      `Compétences et zones de ${t.nom} enregistrées.`,
    );
  }

  protected ajouter(t: ProfilTechnicien, du: { value: string }, au: { value: string }, motif: { value: string }): Promise<void> {
    return this.agir(
      () => this.api.post(`${URL}/${t.id}/absences`, { du: du.value, au: au.value, motif: motif.value }),
      `Absence de ${t.nom} ajoutée : voyez le planning pour les interventions à réaffecter.`,
    );
  }

  protected supprimer(t: ProfilTechnicien, absence: number): Promise<void> {
    return this.agir(() => this.api.supprimer(`${URL}/${t.id}/absences/${absence}`), 'Absence supprimée.');
  }

  private async charger(): Promise<void> {
    try {
      this.equipe.set(await this.api.get<Equipe>(URL));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  private async agir(action: () => Promise<unknown>, succes: string): Promise<void> {
    if (this.envoi()) return;
    this.envoi.set(true);
    this.erreur.set(null);
    this.message.set(null);
    try {
      await action();
      this.message.set(succes);
      await this.charger();
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.envoi.set(false);
    }
  }
}
