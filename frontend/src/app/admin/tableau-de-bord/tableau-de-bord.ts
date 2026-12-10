import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { SessionService } from '../../noyau/auth/session.service';
import { SeoService } from '../../noyau/seo/seo.service';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';
import {
  ActionAFaire,
  ActionsAFaire,
  Chiffres,
  ChoixPeriode,
  PointSerie,
  bornesPeriode,
  formaterTaux,
} from './modeles-tableau-de-bord';

const URL = '/api/admin/tableau-de-bord';
const PERIODES: { choix: ChoixPeriode; libelle: string }[] = [
  { choix: '7', libelle: '7 jours' },
  { choix: '30', libelle: '30 jours' },
  { choix: 'mois', libelle: 'Ce mois' },
  { choix: 'mois-precedent', libelle: 'Mois dernier' },
  { choix: 'perso', libelle: 'Dates…' },
];

/**
 * Tableau de bord d'administration. En haut, ce qu'il y a à faire (compteurs cliquables, sans période, limités au rôle) ;
 * dessous, pour l'administration seulement, les chiffres d'une période choisie. Graphiques en SVG, sans bibliothèque.
 * Les définitions (commande passée, CA encaissé net d'avoirs, source, taux paniers → commandes) sont écrites à l'écran.
 */
@Component({
  selector: 'bi-tableau-de-bord',
  imports: [RouterLink, FormsModule, DatePipe, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    :host { display: block; }
    .tb { padding-block: var(--espace-6) var(--espace-12); display: flex; flex-direction: column; gap: var(--espace-6); }
    .tb h1 { margin: 0; }
    .tb h2 { margin: 0 0 var(--espace-3); font-size: var(--taille-lg); }
    .tb h3 { margin: 0 0 var(--espace-2); font-size: var(--taille-base); }
    .sous-titre { margin: 0; color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); }

    /* Compteurs : deux colonnes dès 360 px, jamais de débordement */
    .compteurs { list-style: none; margin: 0; padding: 0; display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--espace-2); }
    .compteur { display: flex; flex-direction: column; gap: var(--espace-1); min-height: 6.5rem; height: 100%; box-sizing: border-box; padding: var(--espace-3);
      color: inherit; text-decoration: none; background: var(--couleur-surface); border: 1px solid var(--couleur-bordure);
      border-inline-start: 4px solid var(--couleur-bordure-forte, var(--couleur-bordure)); border-radius: var(--rayon-2); }
    .compteur:hover, .compteur:focus-visible { border-color: var(--couleur-sombre); }
    .compteur--a-traiter { border-inline-start-color: var(--couleur-accent); }
    .compteur__nombre { font-family: var(--police-mono); font-size: var(--taille-3xl); font-weight: 700; line-height: 1; font-variant-numeric: tabular-nums; }
    .compteur--zero .compteur__nombre { color: var(--couleur-texte-secondaire); font-weight: 500; }
    .compteur__libelle { font-size: var(--taille-sm); font-weight: 600; line-height: 1.25; overflow-wrap: anywhere; }
    .compteur__detail { font-size: var(--taille-xs); color: var(--couleur-texte-secondaire); line-height: 1.3; overflow-wrap: anywhere; }
    .compteur__detail strong { color: var(--couleur-texte); font-family: var(--police-mono); }
    @media (min-width: 48rem) { .compteurs { grid-template-columns: repeat(4, minmax(0, 1fr)); } }

    /* Période */
    .periodes { display: flex; flex-wrap: wrap; gap: var(--espace-2); }
    .periode { min-height: 2.75rem; padding-inline: var(--espace-3); font: inherit; color: inherit; background: var(--couleur-surface);
      border: 1px solid var(--couleur-bordure-forte, var(--couleur-bordure)); border-radius: var(--rayon-2); cursor: pointer; }
    .periode[aria-pressed='true'] { background: var(--couleur-sombre); color: var(--couleur-surface); border-color: var(--couleur-sombre); }
    .dates { display: flex; flex-wrap: wrap; gap: var(--espace-3); margin-top: var(--espace-3); }
    .dates label { flex: 1 1 9rem; min-width: 0; }
    .dates input { width: 100%; max-width: 100%; box-sizing: border-box; min-height: 2.75rem; font-size: var(--taille-base); }

    /* Chiffres clés */
    .chiffres { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--espace-2); margin: 0; }
    .chiffre { display: flex; flex-direction: column; gap: var(--espace-1); padding: var(--espace-3); background: var(--couleur-surface); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-2); min-width: 0; }
    .chiffre--large { grid-column: 1 / -1; }
    .chiffre--pleine { grid-column: 1 / -1; }
    .chiffre dt { font-size: var(--taille-sm); font-weight: 600; }
    .chiffre dd { margin: 0; font-family: var(--police-mono); font-size: var(--taille-2xl); font-weight: 700; font-variant-numeric: tabular-nums; overflow-wrap: normal; }
    .chiffre small { font-size: var(--taille-xs); color: var(--couleur-texte-secondaire); font-family: inherit; font-weight: 400; line-height: 1.35; }
    @media (min-width: 48rem) { .chiffres { grid-template-columns: repeat(4, minmax(0, 1fr)); } .chiffre--large { grid-column: span 2; } .chiffre--pleine { grid-column: 1 / -1; } }

    .bloc { padding: var(--espace-3); background: var(--couleur-surface); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-2); min-width: 0; }
    .blocs { display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--espace-3); }
    @media (min-width: 64rem) { .blocs { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
    .note { margin: var(--espace-2) 0 0; font-size: var(--taille-xs); color: var(--couleur-texte-secondaire); line-height: 1.4; }
    .vide { margin: 0; color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); }

    /* Graphiques SVG : toute la largeur, hauteur fixe, couleurs par variables */
    .graphique { display: block; width: 100%; height: auto; }
    .graphique .axe { stroke: var(--couleur-bordure-forte, var(--couleur-bordure)); stroke-width: 1; }
    .graphique .barre { fill: var(--couleur-accent); }
    .graphique .barre--neutre { fill: var(--couleur-sombre); }
    .graphique .barre--negative { fill: var(--couleur-promo); }
    .graphique text { fill: var(--couleur-texte-secondaire); font-size: 11px; font-family: var(--police-mono); }
    .legende { display: flex; justify-content: space-between; gap: var(--espace-2); font-size: var(--taille-xs); color: var(--couleur-texte-secondaire); font-family: var(--police-mono); }

    .lignes { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: var(--espace-3); }
    .ligne__tete { display: flex; justify-content: space-between; align-items: baseline; gap: var(--espace-2); font-size: var(--taille-sm); }
    .ligne__nom { min-width: 0; overflow-wrap: anywhere; font-weight: 600; }
    .ligne__valeur { flex: none; font-family: var(--police-mono); font-variant-numeric: tabular-nums; text-align: end; }
    .ligne__meta { font-size: var(--taille-xs); color: var(--couleur-texte-secondaire); }
    .barre-h { display: block; width: 100%; height: 8px; margin-top: var(--espace-1); }
    .barre-h .fond { fill: var(--couleur-fond); }
    .barre-h .plein { fill: var(--couleur-accent); }
    .barre-h .plein--neutre { fill: var(--couleur-texte-secondaire); }

    .squelette { height: 6.5rem; background: var(--couleur-fond); border-radius: var(--rayon-2); animation: pulse 1.4s ease-in-out infinite; }
    @keyframes pulse { 50% { opacity: 0.55; } }
    @media (prefers-reduced-motion: reduce) { .squelette { animation: none; } }
  `,
  template: `
    <section class="conteneur tb">
      <header>
        <h1>Tableau de bord</h1>
        <p class="sous-titre">Ce qui attend l'équipe, puis les chiffres de la boutique.</p>
      </header>

      <section aria-labelledby="titre-actions">
        <h2 id="titre-actions">À faire maintenant</h2>
        @if (erreurActions()) {
          <p class="adm-erreur" role="alert">
            {{ erreurActions() }}
            <button type="button" class="adm-lien" (click)="chargerActions()">Réessayer</button>
          </p>
        } @else if (!actions()) {
          <ul class="compteurs" aria-hidden="true">
            @for (n of [1, 2, 3, 4]; track n) { <li><div class="squelette"></div></li> }
          </ul>
        } @else {
          <ul class="compteurs">
            @for (a of actions()!.actions; track a.code) {
              <li>
                <a
                  class="compteur"
                  [class.compteur--a-traiter]="a.nombre > 0"
                  [class.compteur--zero]="a.nombre === 0"
                  [routerLink]="chemin(a)"
                  [queryParams]="parametres(a)"
                  [attr.data-code]="a.code"
                >
                  <span class="compteur__nombre">{{ a.nombre }}</span>
                  <span class="compteur__libelle">{{ a.libelle }}</span>
                  @if (a.nombre === 0) {
                    <span class="compteur__detail">Rien à traiter</span>
                  } @else {
                    @if (a.montant !== null) {
                      <span class="compteur__detail"><strong>{{ a.montant | prixFcfa }}</strong></span>
                    }
                    @if (a.dont) {
                      <span class="compteur__detail"><strong>{{ a.dont }}</strong> {{ a.libelleDont }}</span>
                    }
                    @if (a.ancienneteJours !== null) {
                      <span class="compteur__detail">Plus ancien : {{ anciennete(a.ancienneteJours) }}</span>
                    }
                  }
                </a>
              </li>
            }
          </ul>
        }
      </section>

      @if (administration()) {
        <section aria-labelledby="titre-chiffres">
          <h2 id="titre-chiffres">Chiffres de la période</h2>
          <div class="periodes" role="group" aria-label="Période">
            @for (p of periodes; track p.choix) {
              <button type="button" class="periode" [attr.aria-pressed]="periode() === p.choix" (click)="choisir(p.choix)">{{ p.libelle }}</button>
            }
          </div>
          @if (periode() === 'perso') {
            <div class="dates">
              <label class="adm-etiquette">Du
                <input type="date" [ngModel]="du()" (ngModelChange)="du.set($event)" autocomplete="off" />
              </label>
              <label class="adm-etiquette">Au
                <input type="date" [ngModel]="au()" (ngModelChange)="au.set($event)" autocomplete="off" />
              </label>
            </div>
            <p class="note">Période limitée à un an. Les jours se comptent de minuit à minuit (heure du Sénégal, UTC).</p>
            <p><button type="button" class="periode" [disabled]="!datesValides()" (click)="chargerChiffres()">Afficher</button></p>
          }

          @if (erreurChiffres()) {
            <p class="adm-erreur" role="alert">{{ erreurChiffres() }}</p>
          } @else if (!chiffres()) {
            <div class="squelette"></div>
          } @else {
            @let c = chiffres()!;
            <p class="sous-titre">Du {{ c.du | date: 'dd/MM/yyyy' }} au {{ c.au | date: 'dd/MM/yyyy' }}, jours inclus.</p>

            <dl class="chiffres">
              <div class="chiffre chiffre--large">
                <dt>Commandes passées</dt>
                <dd data-chiffre="passees">{{ c.commandes.passees }}</dd>
                <small>Hors paiement en ligne jamais abouti. Dont {{ c.commandes.annulees }} annulée(s).</small>
              </div>
              <div class="chiffre chiffre--large">
                <dt>Panier moyen</dt>
                <dd data-chiffre="panier-moyen">{{ c.commandes.panierMoyen | prixFcfa }}</dd>
                <small>Sur {{ c.commandes.retenues }} commande(s) non annulée(s).</small>
              </div>
              <div class="chiffre chiffre--pleine">
                <dt>CA encaissé, net d'avoirs</dt>
                <dd data-chiffre="encaisse-net">{{ c.encaissements.net | prixFcfa }}</dd>
                <small>
                  Argent réellement reçu sur la période : {{ c.encaissements.livraison | prixFcfa }} encaissés à la livraison
                  + {{ c.encaissements.enLigne | prixFcfa }} payés en ligne
                  − {{ c.encaissements.avoirs | prixFcfa }} d'avoirs émis. Ce n'est pas la valeur des commandes passées
                  ({{ c.commandes.valeurRetenues | prixFcfa }} TTC pour les commandes non annulées).
                </small>
              </div>
            </dl>

            <div class="blocs">
              <section class="bloc" aria-labelledby="t-serie">
                <h3 id="t-serie">Commandes passées par {{ c.serie.pas === 'SEMAINE' ? 'semaine' : 'jour' }}</h3>
                @if (c.commandes.passees === 0) {
                  <p class="vide">Aucune commande sur cette période.</p>
                } @else {
                  <svg class="graphique" viewBox="0 0 320 120" role="img" [attr.aria-label]="'Commandes par ' + (c.serie.pas === 'SEMAINE' ? 'semaine' : 'jour') + ', maximum ' + maxCommandes()">
                    <line class="axe" x1="0" y1="100" x2="320" y2="100" />
                    @for (b of barresCommandes(); track b.x) {
                      <rect class="barre" [attr.x]="b.x" [attr.y]="b.y" [attr.width]="b.largeur" [attr.height]="b.hauteur"><title>{{ b.titre }}</title></rect>
                    }
                    <text x="0" y="12">{{ maxCommandes() }}</text>
                  </svg>
                  <div class="legende"><span>{{ premierJour() | date: 'dd/MM' }}</span><span>{{ dernierJour() | date: 'dd/MM' }}</span></div>
                }
              </section>

              <section class="bloc" aria-labelledby="t-encaisse">
                <h3 id="t-encaisse">Encaissé net d'avoirs par {{ c.serie.pas === 'SEMAINE' ? 'semaine' : 'jour' }}</h3>
                @if (!c.serie.points.length || (maxEncaisse() === 0 && minEncaisse() === 0)) {
                  <p class="vide">Aucun encaissement sur cette période.</p>
                } @else {
                  <svg class="graphique" viewBox="0 0 320 120" role="img" [attr.aria-label]="'Encaissé net par ' + (c.serie.pas === 'SEMAINE' ? 'semaine' : 'jour')">
                    <line class="axe" x1="0" [attr.y1]="ligneZero()" x2="320" [attr.y2]="ligneZero()" />
                    @for (b of barresEncaisse(); track b.x) {
                      <rect [class]="b.negative ? 'barre barre--negative' : 'barre barre--neutre'" [attr.x]="b.x" [attr.y]="b.y" [attr.width]="b.largeur" [attr.height]="b.hauteur"><title>{{ b.titre }}</title></rect>
                    }
                  </svg>
                  <div class="legende"><span>{{ premierJour() | date: 'dd/MM' }}</span><span>max {{ maxEncaisse() | prixFcfa }}</span><span>{{ dernierJour() | date: 'dd/MM' }}</span></div>
                }
              </section>

              <section class="bloc" aria-labelledby="t-top">
                <h3 id="t-top">Meilleures ventes</h3>
                @if (!c.meilleuresVentes.length) {
                  <p class="vide">Aucune vente sur cette période.</p>
                } @else {
                  <ol class="lignes">
                    @for (v of c.meilleuresVentes; track v.sku) {
                      <li>
                        <div class="ligne__tete">
                          <span class="ligne__nom">{{ v.nom }}</span>
                          <span class="ligne__valeur">{{ v.chiffreAffaires | prixFcfa }}</span>
                        </div>
                        <div class="ligne__meta">{{ v.quantite }} vendu(s) · {{ v.sku }}</div>
                        <svg class="barre-h" viewBox="0 0 100 8" preserveAspectRatio="none" aria-hidden="true">
                          <rect class="fond" width="100" height="8" /><rect class="plein" height="8" [attr.width]="part(v.chiffreAffaires, maxVentes())" />
                        </svg>
                      </li>
                    }
                  </ol>
                  <p class="note">Commandes non annulées, par chiffre d'affaires de la ligne. Les produits vendus en pack comptent au prix ventilé.</p>
                }
              </section>

              @if (c.packs?.length) {
                <section class="bloc" aria-labelledby="t-packs">
                  <h3 id="t-packs">Ventes de packs</h3>
                  <ol class="lignes">
                    @for (k of c.packs; track k.sku) {
                      <li>
                        <div class="ligne__tete">
                          <span class="ligne__nom">{{ k.nom }}</span>
                          <span class="ligne__valeur">{{ k.chiffreAffaires | prixFcfa }}</span>
                        </div>
                        <div class="ligne__meta">{{ k.quantite }} vendu(s) · {{ k.sku }}</div>
                      </li>
                    }
                  </ol>
                  <p class="note">Commandes non annulées.</p>
                </section>
              }

              <section class="bloc" aria-labelledby="t-sources">
                <h3 id="t-sources">Ventes par source</h3>
                @if (!c.sources.length) {
                  <p class="vide">Aucune vente sur cette période.</p>
                } @else {
                  <ul class="lignes">
                    @for (s of c.sources; track s.source) {
                      <li>
                        <div class="ligne__tete">
                          <span class="ligne__nom">{{ s.source }}</span>
                          <span class="ligne__valeur">{{ s.chiffreAffaires | prixFcfa }}</span>
                        </div>
                        <div class="ligne__meta">{{ s.commandes }} commande(s)</div>
                        <svg class="barre-h" viewBox="0 0 100 8" preserveAspectRatio="none" aria-hidden="true">
                          <rect class="fond" width="100" height="8" /><rect class="plein" [class.plein--neutre]="s.directOuInconnu" height="8" [attr.width]="part(s.chiffreAffaires, maxSources())" />
                        </svg>
                      </li>
                    }
                  </ul>
                  <p class="note">
                    « direct ou inconnu » : aucune source publicitaire ni site d'origine enregistré. C'est une visite directe, un lien
                    ouvert depuis une application de messagerie, ou un lien sans suivi. Ce n'est pas une source en soi.
                  </p>
                }
              </section>

              <section class="bloc" aria-labelledby="t-annul">
                <h3 id="t-annul">Annulations des commandes payées à la livraison</h3>
                @if (c.annulationsLivraison.commandes === 0) {
                  <p class="vide">Aucune commande à la livraison sur cette période.</p>
                } @else {
                  <p class="vide" data-chiffre="annulations">
                    <strong>{{ c.annulationsLivraison.annulees }}</strong> annulée(s) sur {{ c.annulationsLivraison.commandes }}
                    ({{ taux(c.annulationsLivraison.tauxBp) }}).
                  </p>
                  @if (c.annulationsLivraison.parMotif.length) {
                    <ul class="lignes">
                      @for (m of c.annulationsLivraison.parMotif; track m.motif) {
                        <li>
                          <div class="ligne__tete"><span class="ligne__nom">{{ m.libelle }}</span><span class="ligne__valeur">{{ m.nombre }}</span></div>
                          <svg class="barre-h" viewBox="0 0 100 8" preserveAspectRatio="none" aria-hidden="true">
                            <rect class="fond" width="100" height="8" /><rect class="plein" height="8" [attr.width]="part(m.nombre, c.annulationsLivraison.parMotif[0].nombre)" />
                          </svg>
                        </li>
                      }
                    </ul>
                  }
                  <p class="note">Commandes créées sur la période, selon leur état d'aujourd'hui : une commande récente peut encore être annulée.</p>
                }
              </section>

              <section class="bloc" aria-labelledby="t-paniers">
                <h3 id="t-paniers">Paniers → commandes (approximatif)</h3>
                <p class="vide" data-chiffre="paniers">
                  <strong>{{ taux(c.paniers.tauxBp) }}</strong> : {{ c.paniers.commandes }} commande(s) pour {{ c.paniers.actifs }} panier(s) modifié(s).
                </p>
                <p class="note">
                  Ce n'est pas le taux de conversion du site. Il ne compte que les paniers, pas les visiteurs qui n'en ont jamais
                  rempli un. Le vrai taux de conversion viendra avec GA4 (phase 7).
                </p>
              </section>
            </div>
          }
        </section>
      }
    </section>
  `,
})
export class TableauDeBord implements OnInit {
  private readonly api = inject(ApiAdminService);
  private readonly session = inject(SessionService);

  protected readonly periodes = PERIODES;
  protected readonly actions = signal<ActionsAFaire | null>(null);
  protected readonly erreurActions = signal<string | null>(null);
  protected readonly chiffres = signal<Chiffres | null>(null);
  protected readonly erreurChiffres = signal<string | null>(null);
  protected readonly periode = signal<ChoixPeriode>('30');
  protected readonly du = signal('');
  protected readonly au = signal('');

  protected readonly administration = computed(() =>
    ['ADMIN', 'SUPER_ADMIN'].includes(this.session.utilisateur()?.role ?? ''),
  );

  protected readonly datesValides = computed(() => {
    const du = this.du();
    const au = this.au();
    if (!du || !au || du > au) {
      return false;
    }
    return (Date.parse(au) - Date.parse(du)) / 86_400_000 < 366;
  });

  protected readonly points = computed<PointSerie[]>(() => this.chiffres()?.serie.points ?? []);
  protected readonly maxCommandes = computed(() => Math.max(1, ...this.points().map((p) => p.commandes)));
  protected readonly maxEncaisse = computed(() => Math.max(0, ...this.points().map((p) => p.encaisseNet)));
  protected readonly minEncaisse = computed(() => Math.min(0, ...this.points().map((p) => p.encaisseNet)));
  protected readonly maxVentes = computed(() => Math.max(1, ...(this.chiffres()?.meilleuresVentes ?? []).map((v) => v.chiffreAffaires)));
  protected readonly maxSources = computed(() => Math.max(1, ...(this.chiffres()?.sources ?? []).map((s) => s.chiffreAffaires)));
  protected readonly premierJour = computed(() => this.points()[0]?.debut ?? '');
  protected readonly dernierJour = computed(() => this.points()[this.points().length - 1]?.debut ?? '');

  /** Barres des commandes : zone 320 × 100, axe en bas. */
  protected readonly barresCommandes = computed(() => {
    const pts = this.points();
    const max = this.maxCommandes();
    const pas = 320 / Math.max(pts.length, 1);
    const largeur = Math.max(1, pas * 0.7);
    return pts.map((p, i) => {
      const hauteur = (p.commandes / max) * 88;
      return {
        x: round(i * pas + (pas - largeur) / 2),
        y: round(100 - hauteur),
        largeur: round(largeur),
        hauteur: round(hauteur),
        titre: `${p.debut} : ${p.commandes} commande(s)`,
        negative: false,
      };
    });
  });

  /** L'axe du zéro se place selon la part négative (avoirs supérieurs aux encaissements un jour donné). */
  protected readonly ligneZero = computed(() => {
    const haut = this.maxEncaisse();
    const bas = -this.minEncaisse();
    return haut + bas === 0 ? 100 : round(8 + (haut / (haut + bas)) * 92);
  });

  protected readonly barresEncaisse = computed(() => {
    const pts = this.points();
    const haut = this.maxEncaisse();
    const bas = -this.minEncaisse();
    const echelle = (haut + bas) === 0 ? 0 : 92 / (haut + bas);
    const zero = this.ligneZero();
    const pas = 320 / Math.max(pts.length, 1);
    const largeur = Math.max(1, pas * 0.7);
    return pts.map((p, i) => {
      const hauteur = Math.abs(p.encaisseNet) * echelle;
      return {
        x: round(i * pas + (pas - largeur) / 2),
        y: round(p.encaisseNet >= 0 ? zero - hauteur : zero),
        largeur: round(largeur),
        hauteur: round(hauteur),
        titre: `${p.debut} : ${p.encaisseNet} FCFA`,
        negative: p.encaisseNet < 0,
      };
    });
  });

  constructor() {
    inject(SeoService).definirPage({ titre: 'Tableau de bord', indexable: false });
  }

  ngOnInit(): void {
    void this.chargerActions();
    if (this.administration()) {
      this.choisir('30');
    }
  }

  async chargerActions(): Promise<void> {
    this.erreurActions.set(null);
    try {
      this.actions.set(await this.api.get<ActionsAFaire>(`${URL}/actions`));
    } catch (e) {
      this.erreurActions.set(lireErreur(e).message);
    }
  }

  choisir(choix: ChoixPeriode): void {
    this.periode.set(choix);
    if (choix === 'perso') {
      if (!this.du()) {
        const bornes = bornesPeriode('30', new Date());
        this.du.set(bornes.du);
        this.au.set(bornes.au);
      }
      return;
    }
    const bornes = bornesPeriode(choix, new Date());
    this.du.set(bornes.du);
    this.au.set(bornes.au);
    void this.chargerChiffres();
  }

  async chargerChiffres(): Promise<void> {
    this.erreurChiffres.set(null);
    this.chiffres.set(null);
    try {
      this.chiffres.set(await this.api.get<Chiffres>(`${URL}/chiffres`, { du: this.du(), au: this.au() }));
    } catch (e) {
      this.erreurChiffres.set(lireErreur(e).message);
    }
  }

  protected chemin(a: ActionAFaire): string {
    return a.lien.split('?')[0];
  }

  protected parametres(a: ActionAFaire): Record<string, string> | undefined {
    const requete = a.lien.split('?')[1];
    return requete ? Object.fromEntries(new URLSearchParams(requete)) : undefined;
  }

  protected anciennete(jours: number): string {
    return jours === 0 ? "aujourd'hui" : jours === 1 ? 'depuis 1 jour' : `depuis ${jours} jours`;
  }

  protected taux(pointsDeBase: number): string {
    return formaterTaux(pointsDeBase);
  }

  /** Largeur (0 à 100) d'une barre horizontale, au moins 1 pour qu'une petite valeur reste visible. */
  protected part(valeur: number, max: number): number {
    return valeur <= 0 ? 0 : Math.max(1, Math.round((valeur / Math.max(max, 1)) * 100));
  }
}

function round(n: number): number {
  return Math.round(n * 10) / 10;
}
