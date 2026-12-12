import { isPlatformBrowser } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, OnInit, PLATFORM_ID, PendingTasks, TransferState, computed, inject, input, output, signal } from '@angular/core';

import { transmettre } from '../../../noyau/api/transfert-rendu-serveur';
import { ParametresSiteService, lienWhatsApp } from '../../../noyau/donnees/parametres-site.service';
import {
  ChoixCreneau,
  FicheRendezVous,
  RendezVous,
  libelleRendezVous,
} from '../../../noyau/rendez-vous/modeles-rendez-vous';
import { RendezVousService } from '../../../noyau/rendez-vous/rendez-vous.service';
import { Bouton } from '../bouton/bouton';
import { SelecteurCreneau } from '../selecteur-creneau/selecteur-creneau';

/**
 * Rendez-vous d'installation d'une commande : voir, choisir, déplacer, annuler. Quand le client ne peut plus agir en
 * ligne (moins de 24 h, deux reports), le téléphone et WhatsApp s'affichent. N'affiche rien sans installation.
 * Chargé dans le navigateur seulement (données personnelles).
 */
@Component({
  selector: 'bi-bloc-rendez-vous',
  imports: [Bouton, SelecteurCreneau],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (fiche(); as f) {
      <section class="rdv" aria-labelledby="titre-rendez-vous">
        <h2 class="rdv__titre" id="titre-rendez-vous">Installation</h2>
        @if (f.rendezVous.statut === 'PREVU') {
          <p class="rdv__date">{{ prevu(f.rendezVous) }}</p>
          <p class="rdv__aide">Prévoyez une prise électrique près de l’appareil et un accès dégagé au mur.</p>
        } @else if (f.rendezVous.blocage !== 'ACOMPTE_ATTENDU') {
          <p>Choisissez la date de passage de nos techniciens.</p>
        }

        @if (erreur()) { <p class="rdv__erreur" role="alert">{{ erreur() }}</p> }

        @if (f.rendezVous.peutChoisir) {
          @if (ouvert() || f.rendezVous.statut !== 'PREVU') {
            <bi-selecteur-creneau [jours]="f.creneaux" [duree]="f.rendezVous.dureeCreneaux" [valeur]="choix()"
              (choisir)="choix.set($event)" />
            @if (choix(); as c) {
              <button biBouton variante="principal" taille="lg" type="button" [chargement]="envoi()" [disabled]="envoi()"
                (click)="confirmer(c)">Confirmer : {{ libelle(c, f.rendezVous.dureeCreneaux) }}</button>
            }
          }
          @if (f.rendezVous.statut === 'PREVU') {
            <div class="rdv__actions">
              <button biBouton variante="contour" type="button" (click)="basculer()">
                {{ ouvert() ? 'Garder cette date' : 'Changer de date' }}
              </button>
              @if (f.rendezVous.peutAnnuler) {
                @if (aAnnuler()) {
                  <button biBouton variante="contour" type="button" [disabled]="envoi()" (click)="annuler()">Oui, annuler le rendez-vous</button>
                } @else {
                  <button biBouton variante="contour" type="button" (click)="aAnnuler.set(true)">Annuler le rendez-vous</button>
                }
              }
            </div>
            <p class="rdv__aide">Vous pouvez encore le modifier {{ f.rendezVous.reportsRestants }} fois en ligne, jusqu’à 24 h avant.</p>
          }
        } @else if (f.rendezVous.blocage === 'ACOMPTE_ATTENDU') {
          <p class="rdv__blocage">{{ f.rendezVous.message }}</p>
        } @else if (f.rendezVous.message) {
          <p class="rdv__blocage">{{ f.rendezVous.message }}</p>
          <div class="rdv__actions">
            @if (site.lienTelephone(); as tel) {
              <a biBouton variante="principal" [href]="tel">Appeler le {{ site.telephoneAffiche() }}</a>
            }
            @if (whatsapp(); as lien) {
              <a biBouton variante="contour" [href]="lien" target="_blank" rel="noopener noreferrer">Écrire sur WhatsApp</a>
            }
          </div>
        }
      </section>
    }
  `,
  styles: `
    :host { display: block; }
    .rdv {
      display: grid;
      gap: var(--espace-3);
      padding: var(--espace-4);
      background: var(--couleur-surface);
      border: var(--epaisseur-bordure) solid var(--couleur-bordure);
      border-radius: var(--rayon-2);
    }
    .rdv p { margin: 0; }
    .rdv__titre { margin: 0; font-size: var(--taille-lg); }
    .rdv__date { font-weight: 700; }
    .rdv__date::first-letter { text-transform: uppercase; }
    .rdv__aide { color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); }
    .rdv__erreur { color: var(--couleur-danger); }
    .rdv__blocage { font-weight: 600; }
    .rdv__actions { display: flex; flex-wrap: wrap; gap: var(--espace-2); }
  `,
})
export class BlocRendezVous implements OnInit {
  /** Adresse de l'API pour cet accès (suivi, compte ou lien d'e-mail). */
  readonly base = input.required<string>();
  /** Le premier chargement n'a rien donné (commande sans installation, ou lien invalide). */
  readonly absent = output<void>();

  protected readonly site = inject(ParametresSiteService);
  private readonly service = inject(RendezVousService);
  private readonly tachesEnCours = inject(PendingTasks);
  private readonly etatTransfere = inject(TransferState);
  private readonly enNavigateur = isPlatformBrowser(inject(PLATFORM_ID));

  protected readonly fiche = signal<FicheRendezVous | null>(null);
  protected readonly choix = signal<ChoixCreneau | null>(null);
  protected readonly ouvert = signal(false);
  protected readonly aAnnuler = signal(false);
  protected readonly envoi = signal(false);
  protected readonly erreur = signal<string | null>(null);
  protected readonly whatsapp = computed(() =>
    lienWhatsApp(this.site.parametres()?.whatsapp, 'Bonjour, à propos de mon rendez-vous d’installation.'),
  );
  protected readonly libelle = libelleRendezVous;

  ngOnInit(): void {
    // Le rendu serveur attend la réponse : le bloc est dans le premier HTML, sans décalage de la page à son arrivée
    const fin = this.tachesEnCours.add();
    transmettre(this.etatTransfere, this.enNavigateur, `rdv:${this.base()}`, () => this.service.lire$(this.base())).subscribe({
      next: (fiche) => {
        this.fiche.set(fiche);
        if (!fiche) this.absent.emit();
      },
      error: () => {
        this.absent.emit();
        fin();
      },
      complete: fin,
    });
  }

  protected prevu(r: RendezVous): string {
    return r.date && r.creneau ? libelleRendezVous({ date: r.date, creneau: r.creneau }, r.dureeCreneaux) : '';
  }

  protected basculer(): void {
    this.ouvert.update((o) => !o);
    this.choix.set(null);
  }

  protected confirmer(choix: ChoixCreneau): Promise<void> {
    return this.agir(() => this.service.choisir(this.base(), choix));
  }

  protected annuler(): Promise<void> {
    return this.agir(() => this.service.annuler(this.base()));
  }

  private async charger(): Promise<void> {
    try {
      const fiche = await this.service.lire(this.base());
      this.fiche.set(fiche);
      if (!fiche) this.absent.emit();
    } catch {
      this.absent.emit();
    }
  }

  private async agir(action: () => Promise<FicheRendezVous | null>): Promise<void> {
    if (this.envoi()) return;
    this.envoi.set(true);
    this.erreur.set(null);
    try {
      this.fiche.set(await action());
      this.ouvert.set(false);
      this.choix.set(null);
      this.aAnnuler.set(false);
    } catch (e) {
      const detail = e instanceof HttpErrorResponse ? (e.error as { detail?: string } | null)?.detail : null;
      this.erreur.set(detail || 'La demande n’a pas abouti. Vérifiez votre connexion et réessayez.');
      this.choix.set(null);
      // Le créneau vient peut-être d'être pris : on relit les disponibilités
      await this.charger();
    } finally {
      this.envoi.set(false);
    }
  }
}
