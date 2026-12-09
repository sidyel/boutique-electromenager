import { ChangeDetectionStrategy, Component, OnChanges, computed, inject, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { ChoixCreneau, libelleDate, libelleRendezVous } from '../../noyau/rendez-vous/modeles-rendez-vous';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { SelecteurCreneau } from '../../partage/composants/selecteur-creneau/selecteur-creneau';
import { ApiAdminService } from '../noyau/api-admin.service';
import { FicheEquipe, LIBELLES_INTERVENTION, joursEquipe } from './modeles-admin-rdv';

/**
 * Rendez-vous d'une commande côté équipe : fixer pendant l'appel de confirmation, déplacer ou annuler. Le client est
 * prévenu par e-mail et l'action est tracée. N'affiche rien pour une commande sans installation.
 */
@Component({
  selector: 'bi-rdv-commande',
  imports: [FormsModule, Bouton, SelecteurCreneau],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .titre { margin: 0; font-size: var(--taille-md); }
    p { margin: 0; }
    .date::first-letter { text-transform: uppercase; }
    .saisie-date { max-width: 16rem; }
  `,
  template: `
    @if (fiche(); as f) {
      <section class="adm-carte adm-formulaire" [attr.aria-label]="'Installation de la commande ' + numero()">
        <h2 class="titre">Installation</h2>
        @if (f.rendezVous.statut === 'PREVU') {
          <p class="date"><strong>{{ prevu(f) }}</strong></p>
        } @else {
          <p>Rendez-vous <strong>à fixer</strong>.</p>
        }
        @if (f.etape; as e) { <p><strong>{{ etapes[e] }}</strong></p> }
        @if (f.rendezVous.statut === 'PREVU') {
          <label class="adm-etiquette saisie-date">Technicien
            <select class="adm-saisie" [name]="'technicien-' + numero()" [disabled]="envoi() || commencee(f)"
              [ngModel]="f.technicienId" (ngModelChange)="affecter($event)">
              <option [ngValue]="null">Pas encore affecté</option>
              @for (t of techniciens(); track t.id) { <option [ngValue]="t.id">{{ t.nom }}</option> }
            </select>
          </label>
        }
        <p>Livraison {{ f.livraisonFixee ? 'fixée au' : 'estimée au' }} {{ jour(f.livraison) }} : pas d’installation avant.</p>
        <label class="adm-etiquette saisie-date">Date de livraison
          <input class="adm-saisie" type="date" [name]="'livraison-' + numero()" [ngModel]="dateLivraison()" (ngModelChange)="dateLivraison.set($event)" />
        </label>
        <div class="adm-actions">
          <button biBouton type="button" variante="contour" [disabled]="envoi() || !dateLivraison() || (f.livraisonFixee && dateLivraison() === f.livraison)"
            (click)="livrer(dateLivraison())">Enregistrer la date de livraison</button>
          @if (f.livraisonFixee) {
            <button biBouton type="button" variante="contour" [disabled]="envoi()" (click)="livrer(null)">Revenir à l’estimation</button>
          }
        </div>
        @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
        @if (ouvert()) {
          <bi-selecteur-creneau [jours]="jours()" [duree]="f.rendezVous.dureeCreneaux" [valeur]="choix()" (choisir)="choisir($event)" />
        }
        @if (aForcer(); as demande) {
          <div class="adm-erreur" role="alert">{{ demande.message }}</div>
          <div class="adm-actions">
            <button biBouton type="button" variante="principal" [disabled]="envoi()" (click)="enregistrer(demande.choix, true)">Forcer ce créneau</button>
            <button biBouton type="button" variante="contour" (click)="aForcer.set(null)">Choisir un autre créneau</button>
          </div>
        }
        <div class="adm-actions">
          @if (ouvert()) {
            @if (!aForcer() && choix(); as c) {
              <button biBouton type="button" variante="principal" [disabled]="envoi()" (click)="enregistrer(c)">
                Enregistrer : {{ libelle(c, f.rendezVous.dureeCreneaux) }}
              </button>
            }
            <button biBouton type="button" variante="contour" (click)="basculer()">Fermer</button>
          } @else if (f.etape !== 'TERMINEE') {
            <button biBouton type="button" variante="contour" (click)="basculer()">
              {{ f.rendezVous.statut === 'PREVU' ? 'Déplacer' : 'Fixer le rendez-vous' }}
            </button>
            @if (f.rendezVous.statut === 'PREVU') {
              <button biBouton type="button" variante="contour" [disabled]="envoi()" (click)="annuler()">Annuler le rendez-vous</button>
            }
          }
        </div>
      </section>
    }
  `,
})
export class RdvCommande implements OnChanges {
  readonly numero = input.required<string>();
  readonly modifie = output<void>();

  private readonly api = inject(ApiAdminService);

  protected readonly fiche = signal<FicheEquipe | null>(null);
  protected readonly jours = computed(() => joursEquipe(this.fiche()?.creneaux ?? []));
  protected readonly dateLivraison = signal('');
  protected readonly aForcer = signal<{ choix: ChoixCreneau; message: string } | null>(null);
  protected readonly jour = libelleDate;
  protected readonly ouvert = signal(false);
  protected readonly choix = signal<ChoixCreneau | null>(null);
  protected readonly envoi = signal(false);
  protected readonly erreur = signal<string | null>(null);
  protected readonly libelle = libelleRendezVous;
  protected readonly etapes = LIBELLES_INTERVENTION;
  protected readonly techniciens = signal<{ id: number; nom: string }[]>([]);

  protected commencee(f: FicheEquipe): boolean {
    return f.etape !== null && f.etape !== 'IMPOSSIBLE';
  }

  protected affecter(technicienId: number | null): Promise<void> {
    return this.agir(() => this.api.put(`${this.url()}/technicien`, { technicienId }));
  }

  ngOnChanges(): void {
    this.fiche.set(null);
    this.ouvert.set(false);
    this.choix.set(null);
    this.aForcer.set(null);
    this.erreur.set(null);
    void this.charger();
  }

  protected choisir(choix: ChoixCreneau): void {
    this.choix.set(choix);
    this.aForcer.set(null);
    this.erreur.set(null);
  }

  protected livrer(date: string | null): Promise<void> {
    return this.agir(() => this.api.put(`${this.url()}/livraison`, { date }));
  }

  protected prevu(f: FicheEquipe): string {
    const r = f.rendezVous;
    return r.date && r.creneau ? libelleRendezVous({ date: r.date, creneau: r.creneau }, r.dureeCreneaux) : '';
  }

  protected basculer(): void {
    this.ouvert.update((o) => !o);
    this.choix.set(null);
    this.aForcer.set(null);
    this.erreur.set(null);
  }

  /** Sans `forcer`, le serveur refuse un créneau complet ou trop proche et dit pourquoi : on demande confirmation. */
  protected enregistrer(choix: ChoixCreneau, forcer = false): Promise<void> {
    return this.agir(() => this.api.put(this.url(), { ...choix, forcer }), choix);
  }

  protected async annuler(): Promise<void> {
    if (!confirm('Annuler ce rendez-vous ? Le client sera prévenu et la commande repassera « à fixer ».')) return;
    await this.agir(() => this.api.supprimer(this.url()));
  }

  private url(): string {
    return `/api/admin/rendez-vous/${encodeURIComponent(this.numero())}`;
  }

  private async charger(): Promise<void> {
    try {
      const fiche = await this.api.get<FicheEquipe | null>(this.url());
      this.fiche.set(fiche?.rendezVous ? fiche : null);
      this.dateLivraison.set(fiche?.livraisonFixee ? fiche.livraison : '');
      if (fiche?.rendezVous?.statut === 'PREVU') {
        this.techniciens.set(await this.api.get<{ id: number; nom: string }[]>('/api/admin/rendez-vous/techniciens'));
      }
    } catch {
      // Rôle sans accès aux rendez-vous : le bloc n'apparaît pas
      this.fiche.set(null);
    }
  }

  private async agir(action: () => Promise<unknown>, demande?: ChoixCreneau): Promise<void> {
    if (this.envoi()) return;
    this.envoi.set(true);
    this.erreur.set(null);
    try {
      await action();
      this.ouvert.set(false);
      this.choix.set(null);
      this.aForcer.set(null);
      await this.charger();
      this.modifie.emit();
    } catch (e) {
      const lue = lireErreur(e);
      if (demande && lue.code === 'DEROGATION_REQUISE') {
        this.aForcer.set({ choix: demande, message: lue.message });
        return;
      }
      this.erreur.set(lue.message);
      this.choix.set(null);
      this.aForcer.set(null);
      await this.charger();
    } finally {
      this.envoi.set(false);
    }
  }
}
