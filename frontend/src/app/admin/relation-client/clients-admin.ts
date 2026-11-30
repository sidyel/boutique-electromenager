import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { SessionService } from '../../noyau/auth/session.service';
import { SeoService } from '../../noyau/seo/seo.service';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';
import { Blocage, FicheClient, LIBELLES_MOTIF_SAV, LIBELLES_STATUT_SAV, LigneClient, PageApi } from './modeles-relation-client';

const URL = '/api/admin/clients';
const TAILLE = 20;

/** Sur mobile la fiche s'ouvre sous la liste : on la ramène à l'écran (navigateur seulement, jamais pendant le rendu serveur). */
function montrerFiche(): void {
  if (typeof document === 'undefined') return;
  setTimeout(() => document.querySelector('article[aria-label]')?.scrollIntoView?.({ block: 'start' }));
}

/**
 * Clients : liste avec recherche (nom, e-mail, téléphone) et fiche en <strong>lecture seule</strong> (commandes, avis, SAV,
 * consentement marketing). Blocage du paiement à la livraison par numéro de téléphone : motif obligatoire, réversible, le mobile
 * money reste possible. Export CSV réservé à l'administration, avec réauthentification (code TOTP).
 */
@Component({
  selector: 'bi-clients-admin',
  imports: [FormsModule, RouterLink, DatePipe, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .mise-en-page { display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--espace-4); }
    .mise-en-page > * { min-width: 0; }
    input, select, textarea { max-width: 100%; }
    @media (min-width: 64rem) { .mise-en-page { grid-template-columns: minmax(0, 24rem) minmax(0, 1fr); align-items: start; } }
    .recherche { display: flex; gap: var(--espace-2); }
    .recherche input { flex: 1; min-width: 0; }
    .liste { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: var(--espace-1); }
    .ligne { display: flex; flex-direction: column; gap: var(--espace-1); width: 100%; min-height: 2.75rem; padding: var(--espace-2) var(--espace-3); font: inherit; text-align: start; color: inherit; background: var(--couleur-surface); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); cursor: pointer; }
    .ligne[aria-current='true'] { border-color: var(--couleur-accent); background: var(--couleur-accent-leger); }
    .ligne__nom { font-weight: 600; overflow-wrap: anywhere; }
    .ligne__meta { color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); overflow-wrap: anywhere; }
    .pastille { display: inline-block; padding: 0 var(--espace-2); font-size: var(--taille-sm); font-weight: 600; color: var(--couleur-promo); border: 1px solid var(--couleur-promo); border-radius: var(--rayon-sm); }
    .pagination { display: flex; align-items: center; justify-content: space-between; gap: var(--espace-2); margin-block-start: var(--espace-3); }
    dl { display: grid; grid-template-columns: minmax(0, auto) minmax(0, 1fr); gap: var(--espace-1) var(--espace-3); margin: 0; }
    dt { color: var(--couleur-texte-secondaire); }
    dd { margin: 0; overflow-wrap: anywhere; }
    .sous-liste { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: var(--espace-1); }
    .sous-liste li { padding-block: var(--espace-1); border-block-end: 1px solid var(--couleur-bordure); overflow-wrap: anywhere; }
    .bloc { border: 2px solid var(--couleur-promo); }
  `,
  template: `
    <main class="conteneur adm-page">
      <h1 class="adm-titre">Clients</h1>
      <p class="adm-info">Lecture seule : les données personnelles ne se modifient pas ici.</p>
      <div aria-live="polite">
        @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
        @if (confirmation(); as c) { <p class="adm-info" role="status">{{ c }}</p> }
      </div>

      <form class="recherche" role="search" (ngSubmit)="chercher()">
        <input class="adm-saisie" type="search" inputmode="search" name="q" autocomplete="off" placeholder="Nom, e-mail, tél." aria-label="Rechercher un client" [(ngModel)]="q" />
        <button biBouton type="submit" variante="principal">Chercher</button>
      </form>
      @if (administration()) {
        <div class="adm-actions"><button biBouton type="button" variante="contour" [chargement]="export()" (click)="exporter()">Exporter les clients (CSV)</button></div>
      }

      <div class="mise-en-page">
        <section aria-label="Liste des clients">
          <ul class="liste">
            @for (c of page()?.elements ?? []; track c.id) {
              <li>
                <button type="button" class="ligne" [attr.aria-current]="fiche()?.id === c.id" (click)="ouvrir(c.id)">
                  <span class="ligne__nom">{{ c.prenom }} {{ c.nom }} @if (c.paiementLivraisonBloque) { <span class="pastille">Livraison bloquée</span> }</span>
                  <span class="ligne__meta">{{ c.email }}@if (c.telephone) { · {{ c.telephone }} }</span>
                  <span class="ligne__meta">{{ c.nombreCommandes }} commande(s) · {{ c.totalCommandes | prixFcfa }}</span>
                </button>
              </li>
            } @empty {
              <li class="ligne__meta">{{ chargement() ? 'Chargement…' : 'Aucun client.' }}</li>
            }
          </ul>
          @if (page(); as p) {
            <div class="pagination">
              <button biBouton type="button" variante="fantome" [disabled]="p.page <= 1" (click)="aller(p.page - 1)">Précédent</button>
              <span>Page {{ p.page }} / {{ p.totalPages || 1 }} ({{ p.totalElements }})</span>
              <button biBouton type="button" variante="fantome" [disabled]="p.page >= p.totalPages" (click)="aller(p.page + 1)">Suivant</button>
            </div>
          }
        </section>

        @if (fiche(); as f) {
          <article class="adm-carte" aria-label="Fiche client">
            <h2>{{ f.prenom }} {{ f.nom }}</h2>
            <dl>
              <dt>E-mail</dt><dd>{{ f.email }} @if (!f.emailVerifie) { (non vérifié) }</dd>
              <dt>Téléphone</dt><dd>@if (f.telephone) { <a [href]="'tel:' + f.telephone">{{ f.telephone }}</a> } @else { — }</dd>
              <dt>Inscrit le</dt><dd>{{ f.dateInscription | date: 'd MMM y' : undefined : 'fr' }}</dd>
              <dt>Compte</dt><dd>{{ f.actif ? 'Actif' : 'Désactivé' }}</dd>
              <dt>Commandes</dt><dd>{{ f.nombreCommandes }} · {{ f.totalCommandes | prixFcfa }}</dd>
              <dt>Marketing</dt>
              <dd>
                {{ f.consentementMarketing ? 'Accepte les e-mails marketing' : 'N’accepte pas les e-mails marketing' }}
                @if (f.dateConsentement) { depuis le {{ f.dateConsentement | date: 'd MMM y' : undefined : 'fr' }} ({{ f.sourceConsentement }}) }
              </dd>
            </dl>

            <section aria-labelledby="titre-blocage" [class.bloc]="f.blocageActif" class="adm-carte">
              <h3 id="titre-blocage">Paiement à la livraison</h3>
              @if (f.blocageActif; as b) {
                <p><strong>Bloqué</strong> depuis le {{ b.dateBlocage | date: 'd MMM y' : undefined : 'fr' }} par {{ b.bloquePar }}.<br />Motif : {{ b.motif }}</p>
                <p class="ligne__meta">Le client garde le paiement par mobile money. Il voit un message neutre, sans le motif.</p>
                <form class="adm-formulaire" (ngSubmit)="lever(b)" #lever_="ngForm">
                  <label class="adm-etiquette">Motif du déblocage (obligatoire)
                    <textarea class="adm-saisie" name="motifLevee" rows="2" required minlength="5" maxlength="500" [(ngModel)]="motif"></textarea>
                  </label>
                  <button biBouton type="submit" variante="principal" [chargement]="envoi()" [disabled]="lever_.invalid">Débloquer</button>
                </form>
              } @else if (f.telephone) {
                <p>Ce numéro peut payer à la livraison.</p>
                <form class="adm-formulaire" (ngSubmit)="bloquer(f)" #bloquer_="ngForm">
                  <label class="adm-etiquette">Motif du blocage (obligatoire)
                    <textarea class="adm-saisie" name="motifBlocage" rows="2" required minlength="5" maxlength="500" [(ngModel)]="motif" placeholder="Ex. colis refusé deux fois"></textarea>
                  </label>
                  <button biBouton type="submit" variante="danger" [chargement]="envoi()" [disabled]="bloquer_.invalid">Bloquer le paiement à la livraison</button>
                </form>
              } @else {
                <p>Aucun numéro enregistré sur ce compte.</p>
              }
              @if (historique().length) {
                <h4>Historique</h4>
                <ul class="sous-liste">
                  @for (h of historique(); track h.id) {
                    <li>
                      {{ h.dateBlocage | date: 'd MMM y' : undefined : 'fr' }} — bloqué par {{ h.bloquePar }} : {{ h.motif }}
                      @if (h.leve) { <br />Levé le {{ h.dateLevee | date: 'd MMM y' : undefined : 'fr' }} par {{ h.levePar }} : {{ h.motifLevee }} }
                    </li>
                  }
                </ul>
              }
            </section>

            <h3>Commandes</h3>
            <ul class="sous-liste">
              @for (c of f.commandes; track c.numero) {
                <li><a [routerLink]="['/admin/commandes']" [queryParams]="{ q: c.numero }">{{ c.numero }}</a> · {{ c.statut }} · {{ c.total | prixFcfa }} · {{ c.dateCreation | date: 'd MMM y' : undefined : 'fr' }}</li>
              } @empty { <li>Aucune commande.</li> }
            </ul>
            <h3>Avis</h3>
            <ul class="sous-liste">
              @for (a of f.avis; track a.id) { <li>{{ a.produitNom }} · {{ a.note }}/5 · {{ a.statut }}</li> } @empty { <li>Aucun avis.</li> }
            </ul>
            <h3>Après-vente</h3>
            <ul class="sous-liste">
              @for (s of f.sav; track s.id) {
                <li><a [routerLink]="['/admin/sav']" [queryParams]="{ ouvrir: s.id }">{{ s.commandeNumero }}</a> · {{ motifs[s.motif] }} · {{ statuts[s.statut] }}</li>
              } @empty { <li>Aucune demande.</li> }
            </ul>
          </article>
        }
      </div>
    </main>
  `,
})
export class ClientsAdmin implements OnInit {
  private readonly api = inject(ApiAdminService);
  private readonly session = inject(SessionService);

  protected readonly motifs = LIBELLES_MOTIF_SAV;
  protected readonly statuts = LIBELLES_STATUT_SAV;
  protected readonly administration = computed(() => ['ADMIN', 'SUPER_ADMIN'].includes(this.session.utilisateur()?.role ?? ''));
  protected readonly page = signal<PageApi<LigneClient> | null>(null);
  protected readonly fiche = signal<FicheClient | null>(null);
  protected readonly historique = computed<Blocage[]>(() => this.fiche()?.historiqueBlocages ?? []);
  protected readonly erreur = signal<string | null>(null);
  protected readonly confirmation = signal<string | null>(null);
  protected readonly chargement = signal(false);
  protected readonly envoi = signal(false);
  protected readonly export = signal(false);
  protected q = '';
  protected motif = '';
  private recherche = '';

  constructor() {
    inject(SeoService).definirPage({ titre: 'Clients', indexable: false });
  }

  ngOnInit(): void {
    void this.charger(1);
  }

  protected chercher(): void {
    this.recherche = this.q.trim();
    void this.charger(1);
  }

  protected aller(page: number): void {
    void this.charger(page);
  }

  private async charger(page: number): Promise<void> {
    this.chargement.set(true);
    this.erreur.set(null);
    try {
      const params: Record<string, string> = { page: String(page), taille: String(TAILLE) };
      if (this.recherche) params['q'] = this.recherche;
      this.page.set(await this.api.get<PageApi<LigneClient>>(URL, params));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.chargement.set(false);
    }
  }

  protected async ouvrir(id: number): Promise<void> {
    this.erreur.set(null);
    this.confirmation.set(null);
    this.motif = '';
    try {
      this.fiche.set(await this.api.get<FicheClient>(`${URL}/${id}`));
      montrerFiche();
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  protected async bloquer(f: FicheClient): Promise<void> {
    if (!f.telephone || this.envoi()) return;
    this.envoi.set(true);
    this.erreur.set(null);
    try {
      await this.api.post<Blocage>('/api/admin/blocages-telephone', { telephone: f.telephone, motif: this.motif.trim() });
      this.confirmation.set('Paiement à la livraison bloqué pour ce numéro.');
      await Promise.all([this.ouvrir(f.id), this.charger(this.page()?.page ?? 1)]);
      this.confirmation.set('Paiement à la livraison bloqué pour ce numéro.');
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.envoi.set(false);
    }
  }

  protected async lever(b: Blocage): Promise<void> {
    const f = this.fiche();
    if (!f || this.envoi()) return;
    this.envoi.set(true);
    this.erreur.set(null);
    try {
      await this.api.post<Blocage>(`/api/admin/blocages-telephone/${b.id}/lever`, { motif: this.motif.trim() });
      await Promise.all([this.ouvrir(f.id), this.charger(this.page()?.page ?? 1)]);
      this.confirmation.set('Blocage levé : ce numéro peut de nouveau payer à la livraison.');
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.envoi.set(false);
    }
  }

  protected async exporter(): Promise<void> {
    this.export.set(true);
    this.erreur.set(null);
    try {
      await this.api.telecharger(`${URL}/export.csv`, undefined, 'clients.csv');
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.export.set(false);
    }
  }
}
