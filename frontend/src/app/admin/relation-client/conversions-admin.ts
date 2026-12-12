import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { SeoService } from '../../noyau/seo/seo.service';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { ApiAdminService } from '../noyau/api-admin.service';
import { LIBELLES_STATUT_CONVERSION, PageConversions } from './modeles-relation-client';

const URL = '/api/admin/conversions';

/**
 * Journal des conversions envoyées côté serveur (API Conversions Meta) : <strong>lecture seule</strong>, les envois échoués
 * sont repris automatiquement avec un délai croissant. Et fichier d'import manuel dans Google Ads des ventes à la livraison
 * (code de vérification demandé, export journalisé).
 */
@Component({
  selector: 'bi-conversions-admin',
  imports: [FormsModule, DatePipe, Bouton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    input, select { max-width: 100%; }
    .resume { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--espace-2); margin: 0; }
    @media (min-width: 48rem) { .resume { grid-template-columns: repeat(4, minmax(0, 1fr)); } }
    .resume div { padding: var(--espace-2) var(--espace-3); background: var(--couleur-surface); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); }
    .resume dt { color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); }
    .resume dd { margin: 0; font-family: var(--police-mono); font-size: 1.5rem; font-weight: 700; }
    .filtres { display: flex; flex-wrap: wrap; gap: var(--espace-2); align-items: end; }
    .filtres label { flex: 1 1 11rem; min-width: 0; }
    .liste { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: var(--espace-2); }
    .entree { display: flex; flex-direction: column; gap: var(--espace-1); }
    .entree__tete { display: flex; flex-wrap: wrap; gap: var(--espace-2); justify-content: space-between; font-weight: 600; }
    .meta { color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); overflow-wrap: anywhere; }
    .etat--ECHOUEE, .etat--ABANDONNEE { color: var(--couleur-promo); }
    .etat--ENVOYEE { color: var(--couleur-succes); }
    .reponse { margin: 0; padding: var(--espace-2); font-family: var(--police-mono); font-size: var(--taille-sm); background: var(--couleur-fond); border-radius: var(--rayon-sm); overflow-wrap: anywhere; white-space: pre-wrap; }
    .pagination { display: flex; align-items: center; justify-content: space-between; gap: var(--espace-2); margin-block-start: var(--espace-3); }
  `,
  template: `
    <main class="conteneur adm-page">
      <h1 class="adm-titre">Conversions publicitaires</h1>
      <p class="adm-info">Lecture seule. Les envois échoués sont repris automatiquement.</p>
      @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }

      @if (donnees(); as p) {
        <dl class="resume" aria-label="Résumé">
          <div><dt>En attente</dt><dd>{{ p.resume.enAttente }}</dd></div>
          <div><dt>Envoyées</dt><dd>{{ p.resume.envoyees }}</dd></div>
          <div><dt>Échouées</dt><dd>{{ p.resume.echouees }}</dd></div>
          <div><dt>Abandonnées</dt><dd>{{ p.resume.abandonnees }}</dd></div>
        </dl>
      }

      <section class="adm-carte adm-formulaire" aria-labelledby="titre-export">
        <h2 id="titre-export">Import dans Google Ads</h2>
        <p class="adm-info">Ventes payées à la livraison et livrées, et commandes sur devis confirmées (acompte reçu), sur la période, venues d'une annonce Google, avec accord publicitaire. Dans Google Ads : Objectifs, Conversions, Importations.</p>
        <form class="filtres" (ngSubmit)="exporter()">
          <label class="adm-etiquette">Livrées du <input class="adm-saisie" type="date" name="du" required [(ngModel)]="du" /></label>
          <label class="adm-etiquette">au <input class="adm-saisie" type="date" name="au" required [(ngModel)]="au" /></label>
          <button biBouton type="submit" variante="principal" [chargement]="exportEnCours()">Télécharger le fichier</button>
        </form>
      </section>

      <form class="filtres" (ngSubmit)="filtrer()">
        <label class="adm-etiquette">Statut
          <select class="adm-saisie" name="statut" [(ngModel)]="statut" (ngModelChange)="filtrer()">
            <option value="">Tous</option>
            @for (s of statuts; track s.code) { <option [value]="s.code">{{ s.libelle }}</option> }
          </select>
        </label>
        <label class="adm-etiquette">Plateforme
          <select class="adm-saisie" name="plateforme" [(ngModel)]="plateforme" (ngModelChange)="filtrer()">
            <option value="">Toutes</option>
            <option value="META">Meta</option>
            <option value="GOOGLE_ADS">Google Ads</option>
          </select>
        </label>
      </form>

      <ul class="liste" aria-label="Conversions">
        @for (c of donnees()?.elements ?? []; track c.id) {
          <li class="adm-carte entree">
            <div class="entree__tete"><span>{{ c.evenement }} · {{ c.plateforme === 'META' ? 'Meta' : 'Google Ads' }}</span><span class="etat--{{ c.statut }}">{{ libelles[c.statut] }}</span></div>
            <span class="meta">{{ c.evenement === 'Lead' ? 'Demande de devis' : 'Commande' }} {{ c.commandeNumero }} · {{ c.dateCreation | date: 'd MMM y, HH:mm' : undefined : 'fr' }} · {{ c.nombreTentatives }} tentative(s)</span>
            <span class="meta">Identifiant de l'événement : {{ c.idEvenement }}</span>
            @if (c.prochaineTentative) { <span class="meta">Prochaine tentative : {{ c.prochaineTentative | date: 'd MMM y, HH:mm' : undefined : 'fr' }}</span> }
            @if (c.reponse) { <pre class="reponse">{{ c.reponse }}</pre> }
          </li>
        } @empty {
          <li class="meta">{{ chargement() ? 'Chargement…' : 'Aucune conversion dans cette vue.' }}</li>
        }
      </ul>
      @if (donnees(); as p) {
        <div class="pagination">
          <button biBouton type="button" variante="fantome" [disabled]="p.page <= 1" (click)="charger(p.page - 1)">Précédent</button>
          <span>Page {{ p.page }} / {{ p.totalPages || 1 }} ({{ p.totalElements }})</span>
          <button biBouton type="button" variante="fantome" [disabled]="p.page >= p.totalPages" (click)="charger(p.page + 1)">Suivant</button>
        </div>
      }
    </main>
  `,
})
export class ConversionsAdmin implements OnInit {
  private readonly api = inject(ApiAdminService);

  protected readonly libelles = LIBELLES_STATUT_CONVERSION;
  protected readonly statuts = (Object.keys(LIBELLES_STATUT_CONVERSION) as (keyof typeof LIBELLES_STATUT_CONVERSION)[]).map((code) => ({
    code,
    libelle: LIBELLES_STATUT_CONVERSION[code],
  }));
  protected readonly donnees = signal<PageConversions | null>(null);
  protected readonly erreur = signal<string | null>(null);
  protected readonly chargement = signal(false);
  protected readonly exportEnCours = signal(false);
  protected du = '';
  protected au = '';
  protected statut = '';
  protected plateforme = '';

  constructor() {
    inject(SeoService).definirPage({ titre: 'Conversions publicitaires', indexable: false });
  }

  ngOnInit(): void {
    void this.charger(1);
  }

  protected async exporter(): Promise<void> {
    if (!this.du || !this.au || this.exportEnCours()) return;
    this.exportEnCours.set(true);
    this.erreur.set(null);
    try {
      await this.api.telecharger(`${URL}/export-google-ads.csv`, { du: this.du, au: this.au }, 'conversions-google-ads.csv');
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.exportEnCours.set(false);
    }
  }

  protected filtrer(): void {
    void this.charger(1);
  }

  protected async charger(page: number): Promise<void> {
    this.chargement.set(true);
    this.erreur.set(null);
    try {
      const params: Record<string, string> = { page: String(page), taille: '25' };
      if (this.statut) params['statut'] = this.statut;
      if (this.plateforme) params['plateforme'] = this.plateforme;
      this.donnees.set(await this.api.get<PageConversions>(URL, params));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.chargement.set(false);
    }
  }
}
