import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { SeoService } from '../../noyau/seo/seo.service';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { ApiAdminService } from '../noyau/api-admin.service';
import { DemandeSauvegarde, ParametresSiteAdmin, SECTIONS } from './modeles-parametres';
import { SectionBoutique } from './section-boutique';
import { SectionCalculateur } from './section-calculateur';
import { SectionCoordonnees } from './section-coordonnees';
import { SectionFacturation } from './section-facturation';
import { SectionFicheProduit } from './section-fiche-produit';
import { SectionIdentite } from './section-identite';
import { SectionInterventions } from './section-interventions';
import { SectionLivraison } from './section-livraison';
import { SectionMessages } from './section-messages';
import { SectionPaiementLivraison } from './section-paiement-livraison';
import { SectionPromesses } from './section-promesses';
import { SectionSurCommande } from './section-sur-commande';
import { SectionRetours } from './section-retours';
import { SectionSuivi } from './section-suivi';
import { SectionZones } from './section-zones';

const URL = '/api/admin/parametres/site';

/**
 * Paramètres du site (6e) : ce qui manque pour la production en tête, puis une section à la fois. La page porte la version
 * lue (verrou optimiste) et le dialogue « Enregistrer quand même » des avertissements non bloquants.
 */
@Component({
  selector: 'bi-parametres-admin',
  imports: [
    Bouton, RouterLink, SectionIdentite, SectionCoordonnees, SectionBoutique, SectionFacturation, SectionRetours, SectionLivraison, SectionZones,
    SectionPaiementLivraison, SectionSurCommande, SectionPromesses, SectionFicheProduit, SectionMessages, SectionSuivi, SectionCalculateur, SectionInterventions,
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .mise-en-page { display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--espace-4); }
    .mise-en-page > * { min-width: 0; }
    input, select, textarea { max-width: 100%; }
    @media (min-width: 48rem) { .mise-en-page { grid-template-columns: 14rem minmax(0, 1fr); align-items: start; } }
    .choix { display: block; }
    .menu { display: none; list-style: none; margin: 0; padding: 0; flex-direction: column; gap: var(--espace-1); }
    @media (min-width: 48rem) { .choix { display: none; } .menu { display: flex; } }
    .menu button { width: 100%; min-height: 2.75rem; padding: var(--espace-2) var(--espace-3); font: inherit; text-align: start; color: inherit; background: var(--couleur-surface); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); cursor: pointer; }
    .menu button[aria-current='true'] { border-color: var(--couleur-accent); background: var(--couleur-accent-leger); font-weight: 600; }
    .section { display: flex; flex-direction: column; gap: var(--espace-4); min-width: 0; }
    .prep { display: flex; flex-direction: column; gap: var(--espace-2); }
    .prep ul { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: var(--espace-2); }
    .prep li { display: flex; flex-direction: column; gap: var(--espace-1); padding: var(--espace-2) var(--espace-3); border-left: 4px solid var(--couleur-bordure); background: var(--couleur-fond); overflow-wrap: anywhere; }
    .prep li[data-gravite='BLOQUANT'] { border-left-color: var(--couleur-danger); }
    .prep li[data-gravite='RECOMMANDE'] { border-left-color: var(--couleur-promo); }
    .prep__etiquette { font-size: var(--taille-sm); font-weight: 700; text-transform: uppercase; letter-spacing: .04em; }
    .prep__ok { color: var(--couleur-succes); font-weight: 600; margin: 0; }
    .avert { border: 2px solid var(--couleur-promo); }
    .avert ul { margin: 0; padding-inline-start: var(--espace-4); }
  `,
  template: `
    <main class="conteneur adm-page">
      <h1 class="adm-titre">Paramètres du site</h1>
      <div aria-live="polite">
        @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
        @if (confirmation(); as c) { <p class="adm-info" role="status">{{ c }}</p> }
      </div>

      @if (donnees(); as d) {
        <section class="adm-carte prep" aria-labelledby="titre-prep">
          <h2 id="titre-prep">Avant l'ouverture en production</h2>
          @if (bloquants() === 0 && recommandes() === 0) {
            <p class="prep__ok">Rien de bloquant ni de recommandé : les réglages essentiels sont complets.</p>
          } @else {
            <p>{{ bloquants() }} point(s) bloquant(s), {{ recommandes() }} recommandé(s).</p>
          }
          @if (d.preparation.length) {
            <ul>
              @for (pt of d.preparation; track pt.code) {
                <li [attr.data-gravite]="pt.gravite">
                  <span class="prep__etiquette">{{ libelleGravite(pt.gravite) }}</span>
                  <span>{{ pt.message }}</span>
                  <span>@if (pt.section === 'pages') { <a class="adm-lien" routerLink="/admin/pages">Ouvrir les pages</a> } @else { <button biBouton type="button" variante="fantome" (click)="aller(pt.section)">Corriger : {{ libelleSection(pt.section) }}</button> }</span>
                </li>
              }
            </ul>
          }
        </section>

        <div class="mise-en-page">
          <nav aria-label="Sections des paramètres">
            <label class="choix adm-etiquette">Section
              <select class="adm-saisie" name="section" [value]="section()" (change)="aller($any($event.target).value)">
                @for (s of sections; track s.cle) { <option [value]="s.cle" [selected]="s.cle === section()">{{ s.libelle }}</option> }
              </select>
            </label>
            <ul class="menu">
              @for (s of sections; track s.cle) {
                <li><button type="button" [attr.aria-current]="s.cle === section()" (click)="aller(s.cle)">{{ s.libelle }}</button></li>
              }
            </ul>
          </nav>

          <div class="section">
            @if (avertissements().length) {
              <div class="adm-carte avert" role="alert">
                <h2>À vérifier avant d'enregistrer</h2>
                <ul>@for (a of avertissements(); track a) { <li>{{ a }}</li> }</ul>
                <div class="adm-actions">
                  <button biBouton type="button" variante="principal" [chargement]="envoi()" (click)="enregistrerQuandMeme()">Enregistrer quand même</button>
                  <button biBouton type="button" variante="fantome" (click)="annulerAvertissement()">Modifier le texte</button>
                </div>
              </div>
            }
            <!-- Après un enregistrement, la section est recréée : le formulaire reprend les valeurs normalisées par le serveur -->
            @for (v of [cle()]; track v) {
              @switch (section()) {
                @case ('identite') { <bi-section-identite [p]="d" [occupe]="envoi()" (sauver)="sauver($event)" (rechargement)="recharger()" /> }
                @case ('coordonnees') { <bi-section-coordonnees [p]="d" [occupe]="envoi()" (sauver)="sauver($event)" /> }
                @case ('boutique-physique') { <bi-section-boutique [p]="d" [occupe]="envoi()" (sauver)="sauver($event)" /> }
                @case ('facturation') { <bi-section-facturation (rechargement)="recharger()" /> }
                @case ('retours') { <bi-section-retours [p]="d" [occupe]="envoi()" (sauver)="sauver($event)" /> }
                @case ('livraison') { <bi-section-livraison [p]="d" [occupe]="envoi()" (sauver)="sauver($event)" /> }
                @case ('zones') { <bi-section-zones (rechargement)="recharger()" /> }
                @case ('paiement-livraison') { <bi-section-paiement-livraison [p]="d" [occupe]="envoi()" (sauver)="sauver($event)" /> }
                @case ('sur-commande') { <bi-section-sur-commande [p]="d" [occupe]="envoi()" (sauver)="sauver($event)" /> }
                @case ('promesses') { <bi-section-promesses [p]="d" [occupe]="envoi()" (sauver)="sauver($event)" /> }
                @case ('fiche-produit') { <bi-section-fiche-produit [p]="d" [occupe]="envoi()" (sauver)="sauver($event)" /> }
                @case ('calculateur') { <bi-section-calculateur (rechargement)="recharger()" /> }
                @case ('interventions') { <bi-section-interventions (rechargement)="recharger()" /> }
                @case ('messages') { <bi-section-messages [nomSite]="d.identite.nomSite" (rechargement)="recharger()" /> }
                @case ('suivi') { <bi-section-suivi [p]="d" [occupe]="envoi()" (sauver)="sauver($event)" /> }
              }
            }
          </div>
        </div>
      }
    </main>
  `,
})
export class ParametresAdmin implements OnInit {
  private readonly api = inject(ApiAdminService);

  protected readonly sections = SECTIONS;
  protected readonly donnees = signal<ParametresSiteAdmin | null>(null);
  protected readonly section = signal('identite');
  protected readonly erreur = signal<string | null>(null);
  protected readonly confirmation = signal<string | null>(null);
  protected readonly envoi = signal(false);
  protected readonly avertissements = signal<string[]>([]);
  protected readonly cle = signal(0);
  private enAttente: DemandeSauvegarde | null = null;

  protected readonly bloquants = computed(() => this.donnees()?.preparation.filter((p) => p.gravite === 'BLOQUANT').length ?? 0);
  protected readonly recommandes = computed(() => this.donnees()?.preparation.filter((p) => p.gravite === 'RECOMMANDE').length ?? 0);

  constructor() {
    inject(SeoService).definirPage({ titre: 'Paramètres du site', indexable: false });
  }

  ngOnInit(): void {
    void this.recharger();
  }

  protected async recharger(): Promise<void> {
    try {
      this.donnees.set(await this.api.get<ParametresSiteAdmin>(URL));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  protected aller(cle: string): void {
    if (!SECTIONS.some((s) => s.cle === cle)) return;
    this.section.set(cle);
    this.erreur.set(null);
    this.confirmation.set(null);
    this.annulerAvertissement();
  }

  protected libelleSection(cle: string): string {
    return SECTIONS.find((s) => s.cle === cle)?.libelle ?? cle;
  }

  protected libelleGravite(g: string): string {
    return g === 'BLOQUANT' ? 'Bloquant' : g === 'RECOMMANDE' ? 'Recommandé' : 'À savoir';
  }

  protected sauver(demande: DemandeSauvegarde): Promise<void> {
    return this.ecrire(demande, false);
  }

  protected annulerAvertissement(): void {
    this.avertissements.set([]);
    this.enAttente = null;
  }

  protected enregistrerQuandMeme(): Promise<void> {
    return this.enAttente ? this.ecrire(this.enAttente, true) : Promise.resolve();
  }

  private async ecrire(demande: DemandeSauvegarde, confirmer: boolean): Promise<void> {
    const d = this.donnees();
    if (!d || this.envoi()) return;
    this.envoi.set(true);
    this.erreur.set(null);
    this.confirmation.set(null);
    try {
      const confirmation = confirmer ? '&confirmer=true' : '';
      this.donnees.set(await this.api.put<ParametresSiteAdmin>(`${URL}/${demande.section}?version=${d.version}${confirmation}`, demande.corps));
      this.annulerAvertissement();
      this.cle.update((n) => n + 1);
      this.confirmation.set('Paramètres enregistrés.');
    } catch (e) {
      const lue = lireErreur(e);
      const avert = (e as { error?: { avertissements?: string[] } }).error?.avertissements;
      if (lue.code === 'AVERTISSEMENT' && avert?.length) {
        this.avertissements.set(avert);
        this.enAttente = demande;
      } else {
        this.erreur.set(lue.message);
        if (lue.code === 'MODIFICATION_CONCURRENTE') await this.recharger();
      }
    } finally {
      this.envoi.set(false);
    }
  }
}
