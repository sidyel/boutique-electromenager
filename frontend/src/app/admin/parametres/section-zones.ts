import { ChangeDetectionStrategy, Component, OnInit, inject, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';
import { ZoneLivraison } from './modeles-parametres';

const URL = '/api/admin/zones-livraison';

interface Formulaire {
  nom: string;
  villes: string;
  tarif: number;
  delaiJours: number;
  actif: boolean;
  installation: boolean;
  delaiInstallation: number;
  capacite: number;
  deplacement: number;
}

/**
 * Zones de livraison et tarifs. Une zone utilisée par des commandes ne se supprime pas : elle se désactive (elle disparaît
 * du tunnel de commande). Changer un tarif ne touche jamais les commandes déjà passées (les frais sont copiés sur la commande).
 */
@Component({
  selector: 'bi-section-zones',
  imports: [FormsModule, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .liste { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: var(--espace-2); }
    .zone { display: flex; flex-direction: column; gap: var(--espace-1); width: 100%; min-height: 2.75rem; padding: var(--espace-3); font: inherit; text-align: start; color: inherit; background: var(--couleur-surface); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); cursor: pointer; }
    .zone[aria-current='true'] { border-color: var(--couleur-accent); background: var(--couleur-accent-leger); }
    .zone--inactive { opacity: .7; }
    .zone__tete { display: flex; flex-direction: column; gap: var(--espace-1); }
    .zone__prix { font-family: var(--police-prix); white-space: nowrap; }
    @media (min-width: 40rem) { .zone__tete { flex-direction: row; justify-content: space-between; gap: var(--espace-3); } }
    fieldset.installation { margin: 0; padding: var(--espace-3); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); min-width: 0; }
    fieldset.installation legend { padding-inline: var(--espace-1); font-weight: 600; }
    .zone__nom { font-weight: 600; overflow-wrap: anywhere; }
    .zone__meta { color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); overflow-wrap: anywhere; }
    .case { display: flex; align-items: center; gap: var(--espace-2); min-height: 2.75rem; }
    .case input { width: 1.5rem; height: 1.5rem; flex: none; }
    .grille { display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--espace-3); }
    @media (min-width: 40rem) { .grille { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); } }
  `,
  template: `
    <section class="adm-carte adm-formulaire" aria-labelledby="titre-zones">
      <h2 id="titre-zones">Zones de livraison et tarifs</h2>
      <p class="adm-info">Une zone déjà utilisée par des commandes ne se supprime pas, elle se désactive. Changer un tarif n'affecte pas les commandes passées.</p>
      @if (erreur()) { <p class="adm-erreur" role="alert">{{ erreur() }}</p> }
      @if (info()) { <p class="adm-info" role="status">{{ info() }}</p> }
      <ul class="liste" aria-label="Zones de livraison">
        @for (z of zones(); track z.id) {
          <li>
            <button type="button" class="zone" [class.zone--inactive]="!z.actif" [attr.aria-current]="selection()?.id === z.id" (click)="ouvrir(z)">
              <span class="zone__tete">
                <span class="zone__nom">{{ z.nom }}@if (!z.actif) { (désactivée) }</span>
                <span class="zone__prix">{{ z.tarif | prixFcfa }} · {{ z.delaiJours }} j</span>
              </span>
              <span class="zone__meta">{{ z.villesQuartiers.join(', ') || 'Aucun quartier listé' }} — {{ z.commandes }} commande(s)</span>
            </button>
          </li>
        } @empty {
          <li class="adm-info">Aucune zone de livraison.</li>
        }
      </ul>
      <div class="adm-actions"><button biBouton type="button" variante="contour" (click)="nouvelle()">Nouvelle zone</button></div>
    </section>

    @if (ouvert()) {
      <form class="adm-carte adm-formulaire" (ngSubmit)="enregistrer()" aria-labelledby="titre-zone">
        <h2 id="titre-zone">{{ selection() ? 'Modifier « ' + selection()!.nom + ' »' : 'Nouvelle zone' }}</h2>
        <label class="adm-etiquette">Nom
          <input class="adm-saisie" name="nom" required maxlength="80" autocomplete="off" [(ngModel)]="f.nom" />
        </label>
        <label class="adm-etiquette">Villes et quartiers couverts (un par ligne)
          <textarea class="adm-saisie" name="villes" rows="4" autocomplete="off" [(ngModel)]="f.villes"></textarea>
        </label>
        <div class="grille">
          <label class="adm-etiquette">Frais de livraison (FCFA)
            <input class="adm-saisie" name="tarif" type="number" inputmode="numeric" min="0" step="500" required [(ngModel)]="f.tarif" />
          </label>
          <label class="adm-etiquette">Délai (jours)
            <input class="adm-saisie" name="delai" type="number" inputmode="numeric" min="0" max="60" required [(ngModel)]="f.delaiJours" />
          </label>
        </div>
        <label class="case"><input type="checkbox" name="actif" [(ngModel)]="f.actif" /> Zone active (proposée aux clients)</label>
        <fieldset class="adm-formulaire installation">
          <legend>Installation par nos techniciens</legend>
          <label class="case"><input type="checkbox" name="installation" [(ngModel)]="f.installation" /> Installation proposée dans cette zone</label>
          @if (f.installation) {
            <div class="grille">
              <label class="adm-etiquette">Délai minimum (jours)
                <input class="adm-saisie" name="delaiInstallation" type="number" inputmode="numeric" min="0" max="60" required [(ngModel)]="f.delaiInstallation" />
              </label>
              <label class="adm-etiquette">Installations par demi-journée
                <input class="adm-saisie" name="capacite" type="number" inputmode="numeric" min="1" max="200" required [(ngModel)]="f.capacite" />
              </label>
              <label class="adm-etiquette">Supplément de déplacement (FCFA, une fois par visite)
                <input class="adm-saisie" name="deplacement" type="number" inputmode="numeric" min="0" step="500" required [(ngModel)]="f.deplacement" />
              </label>
            </div>
          } @else {
            <p class="adm-info">Sans installation, un client de cette zone ne peut pas ajouter l'installation : un message l'invite à nous contacter.</p>
          }
        </fieldset>
        @if (erreurFiche()) { <p class="adm-erreur" role="alert">{{ erreurFiche() }}</p> }
        <div class="adm-actions">
          <button biBouton type="submit" variante="principal" [chargement]="envoi()">Enregistrer la zone</button>
          <button biBouton type="button" variante="fantome" (click)="fermer()">Fermer</button>
          @if (selection(); as s) {
            <button biBouton type="button" variante="danger" [disabled]="s.commandes > 0" (click)="supprimer()">Supprimer</button>
          }
        </div>
        @if (selection(); as s) {
          @if (s.commandes > 0) { <p class="adm-info">Suppression impossible : {{ s.commandes }} commande(s) utilisent cette zone. Décochez « Zone active » pour la retirer du tunnel de commande.</p> }
        }
      </form>
    }
  `,
})
export class SectionZones implements OnInit {
  private readonly api = inject(ApiAdminService);

  /** La liste des zones a changé : la page recharge les paramètres (point « aucune zone active »). */
  readonly rechargement = output<void>();

  protected readonly zones = signal<ZoneLivraison[]>([]);
  protected readonly selection = signal<ZoneLivraison | null>(null);
  protected readonly ouvert = signal(false);
  protected readonly erreur = signal<string | null>(null);
  protected readonly erreurFiche = signal<string | null>(null);
  protected readonly info = signal<string | null>(null);
  protected readonly envoi = signal(false);
  protected f: Formulaire = vide();

  ngOnInit(): void {
    void this.charger();
  }

  private async charger(): Promise<void> {
    try {
      this.zones.set(await this.api.get<ZoneLivraison[]>(URL));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  protected nouvelle(): void {
    this.selection.set(null);
    this.f = vide();
    this.erreurFiche.set(null);
    this.ouvert.set(true);
  }

  protected ouvrir(z: ZoneLivraison): void {
    this.selection.set(z);
    this.f = { nom: z.nom, villes: z.villesQuartiers.join('\n'), tarif: z.tarif, delaiJours: z.delaiJours, actif: z.actif,
      installation: z.installationDisponible, delaiInstallation: z.delaiInstallationJours, capacite: z.capaciteCreneau, deplacement: z.supplementDeplacement };
    this.erreurFiche.set(null);
    this.info.set(null);
    this.ouvert.set(true);
  }

  protected fermer(): void {
    this.ouvert.set(false);
    this.selection.set(null);
  }

  protected async enregistrer(): Promise<void> {
    if (this.envoi()) return;
    this.envoi.set(true);
    this.erreurFiche.set(null);
    const s = this.selection();
    const corps = {
      nom: this.f.nom.trim(), villesQuartiers: this.f.villes.split('\n').map((v) => v.trim()).filter(Boolean),
      tarif: this.f.tarif, delaiJours: this.f.delaiJours, actif: this.f.actif, version: s?.version ?? null,
      installationDisponible: this.f.installation, delaiInstallationJours: this.f.delaiInstallation,
      capaciteCreneau: this.f.capacite, supplementDeplacement: this.f.deplacement,
    };
    try {
      const z = s ? await this.api.put<ZoneLivraison>(`${URL}/${s.id}`, corps) : await this.api.post<ZoneLivraison>(URL, corps);
      this.info.set(s ? 'Zone enregistrée.' : 'Zone créée.');
      await this.charger();
      this.ouvrir(z);
      this.rechargement.emit();
    } catch (e) {
      const lue = lireErreur(e);
      this.erreurFiche.set(lue.message);
      if (lue.code === 'MODIFICATION_CONCURRENTE') await this.charger();
    } finally {
      this.envoi.set(false);
    }
  }

  protected async supprimer(): Promise<void> {
    const s = this.selection();
    if (!s || !confirm(`Supprimer définitivement la zone « ${s.nom} » ?`)) return;
    try {
      await this.api.supprimer(`${URL}/${s.id}`);
      this.fermer();
      this.info.set('Zone supprimée.');
      await this.charger();
      this.rechargement.emit();
    } catch (e) {
      this.erreurFiche.set(lireErreur(e).message);
    }
  }
}

function vide(): Formulaire {
  return { nom: '', villes: '', tarif: 0, delaiJours: 1, actif: true, installation: false, delaiInstallation: 2, capacite: 10, deplacement: 0 };
}
