import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { LIBELLES_STATUT_DEVIS } from '../../noyau/devis/modeles-devis';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';
import {
  LIBELLES_STATUT_DEMANDE,
  Reglages,
  ResumeDemande,
  ResumeDevis,
  Statistiques,
  libelleProjet,
} from './modeles-admin-devis';

/** Demandes et devis par statut, statistiques et réglages. */
@Component({
  selector: 'bi-devis-admin',
  imports: [FormsModule, DatePipe, RouterLink, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrls: ['../admin.scss', './devis.scss'],
  template: `
    <main class="conteneur adm-page page">
      <h1 class="adm-titre">Devis</h1>
      @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
      @if (info(); as i) { <p class="adm-info" role="status">{{ i }}</p> }

      @if (statistiques(); as s) {
        <p class="adm-carte">
          {{ s.envoyes }} devis envoyés · {{ s.acceptes }} acceptés ·
          taux d’acceptation {{ s.tauxAcceptation === null ? 'à venir' : s.tauxAcceptation + ' %' }} ·
          montant moyen {{ s.montantMoyen | prixFcfa }} ·
          réponse {{ s.delaiReponseHeures === null ? 'à venir' : 'en ' + s.delaiReponseHeures + ' h' }}
        </p>
      }

      <section class="adm-carte adm-formulaire" aria-labelledby="titre-demandes">
        <h2 id="titre-demandes">Demandes</h2>
        <label class="adm-etiquette">Statut
          <select class="adm-saisie" name="statutDemande" [ngModel]="statutDemande()" (ngModelChange)="filtrerDemandes($event)">
            <option value="">Toutes</option>
            @for (s of statutsDemande; track s[0]) { <option [value]="s[0]">{{ s[1] }}</option> }
          </select>
        </label>
        <ul class="liste">
          @for (d of demandes(); track d.id) {
            <li>
              <a class="ligne" [routerLink]="['/admin/devis/demandes', d.id]">
                <span class="ligne__tete"><span>{{ d.nom }} · {{ projet(d.typeProjet) }}</span><span>{{ libellesDemande[d.statut] }}</span></span>
                <span class="meta">{{ d.reference }} · {{ d.date | date: 'dd/MM HH:mm' }} · {{ d.zone }} · {{ d.telephone }} · {{ d.photos }} photo(s)</span>
              </a>
            </li>
          } @empty {
            <li class="meta">Aucune demande.</li>
          }
        </ul>
      </section>

      <section class="adm-carte adm-formulaire" aria-labelledby="titre-liste-devis">
        <h2 id="titre-liste-devis">Devis</h2>
        <label class="adm-etiquette">Statut
          <select class="adm-saisie" name="statutDevis" [ngModel]="statutDevis()" (ngModelChange)="filtrerDevis($event)">
            <option value="">Tous</option>
            @for (s of statuts; track s[0]) { <option [value]="s[0]">{{ s[1] }}</option> }
          </select>
        </label>
        <ul class="liste">
          @for (d of devis(); track d.id) {
            <li>
              <a class="ligne" [routerLink]="['/admin/devis', d.id]">
                <span class="ligne__tete"><span>{{ d.numero }} · {{ d.nom }}</span><span>{{ d.total | prixFcfa }}</span></span>
                <span class="meta">{{ libellesStatut[d.statut] }}{{ d.remplace ? ' (remplacé)' : '' }} · {{ d.objet }}{{ d.valableJusqua ? ' · valable jusqu’au ' + (d.valableJusqua | date: 'dd/MM/yyyy') : '' }}</span>
              </a>
            </li>
          } @empty {
            <li class="meta">Aucun devis.</li>
          }
        </ul>
        <div class="adm-actions"><a biBouton variante="contour" routerLink="/admin/devis/nouveau">Nouveau devis sans demande</a></div>
      </section>

      @if (reglages(); as r) {
        <form class="adm-carte adm-formulaire" (ngSubmit)="enregistrer()" aria-labelledby="titre-reglages">
          <h2 id="titre-reglages">Réglages</h2>
          <div class="grille">
            <label class="adm-etiquette">Validité d’un devis (jours)
              <input class="adm-saisie" name="validite" type="number" inputmode="numeric" min="1" max="365" [(ngModel)]="r.validiteJours" />
            </label>
            <label class="adm-etiquette">Acompte demandé (%)
              <input class="adm-saisie" name="acompte" type="number" inputmode="numeric" min="0" max="100" [(ngModel)]="r.acomptePourcent" />
            </label>
            <label class="adm-etiquette">Prix de la visite technique (0 : gratuite)
              <input class="adm-saisie" name="visite" type="number" inputmode="numeric" min="0" step="500" [(ngModel)]="r.visitePrix" />
            </label>
            <label class="case"><input type="checkbox" name="deductible" [(ngModel)]="r.visiteDeductible" /> Visite déduite du devis accepté</label>
          </div>
          <label class="adm-etiquette">Conditions imprimées sur les devis
            <textarea class="adm-saisie" name="conditions" rows="4" maxlength="2000" [(ngModel)]="r.conditions"></textarea>
          </label>
          <div class="adm-actions"><button biBouton type="submit">Enregistrer les réglages</button></div>
        </form>
      }
    </main>
  `,
})
export class DevisAdmin implements OnInit {
  private readonly api = inject(ApiAdminService);

  protected readonly demandes = signal<ResumeDemande[]>([]);
  protected readonly devis = signal<ResumeDevis[]>([]);
  protected readonly statistiques = signal<Statistiques | null>(null);
  protected readonly reglages = signal<Reglages | null>(null);
  protected readonly statutDemande = signal('');
  protected readonly statutDevis = signal('');
  protected readonly erreur = signal<string | null>(null);
  protected readonly info = signal<string | null>(null);

  protected readonly libellesDemande = LIBELLES_STATUT_DEMANDE;
  protected readonly libellesStatut = LIBELLES_STATUT_DEVIS;
  protected readonly statutsDemande = Object.entries(LIBELLES_STATUT_DEMANDE);
  protected readonly statuts = Object.entries(LIBELLES_STATUT_DEVIS);
  protected readonly projet = libelleProjet;

  ngOnInit(): void {
    void this.charger();
  }

  protected filtrerDemandes(statut: string): void {
    this.statutDemande.set(statut);
    void this.charger();
  }

  protected filtrerDevis(statut: string): void {
    this.statutDevis.set(statut);
    void this.charger();
  }

  protected async enregistrer(): Promise<void> {
    this.erreur.set(null);
    this.info.set(null);
    try {
      this.reglages.set(await this.api.put<Reglages>('/api/admin/reglages-devis', this.reglages()));
      this.info.set('Réglages enregistrés.');
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  private async charger(): Promise<void> {
    const filtre = (statut: string): Record<string, string> => (statut ? { statut } : {});
    try {
      const [demandes, devis, statistiques, reglages] = await Promise.all([
        this.api.get<ResumeDemande[]>('/api/admin/demandes-devis', filtre(this.statutDemande())),
        this.api.get<ResumeDevis[]>('/api/admin/devis', filtre(this.statutDevis())),
        this.api.get<Statistiques>('/api/admin/devis/statistiques'),
        this.api.get<Reglages>('/api/admin/reglages-devis'),
      ]);
      this.demandes.set(demandes);
      this.devis.set(devis);
      this.statistiques.set(statistiques);
      this.reglages.set(reglages);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }
}
