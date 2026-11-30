import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { SeoService } from '../../noyau/seo/seo.service';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { ApiAdminService } from '../noyau/api-admin.service';
import { AvisAdmin, LIBELLES_STATUT_AVIS, PageApi, StatutAvis } from './modeles-relation-client';

const URL = '/api/admin/avis';

/**
 * Modération des avis : « À modérer » par défaut. Approuver, rejeter (motif obligatoire, jamais montré au public) et répondre au
 * nom de la boutique. La signature affichée est celle que le public verra (ADR 0004 : « Prénom I. », « Client vérifié »,
 * « Client »). Seuls les avis approuvés comptent dans la note du produit.
 */
@Component({
  selector: 'bi-avis-admin',
  imports: [FormsModule, DatePipe, Bouton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    input, select, textarea { max-width: 100%; }
    .filtres { display: flex; flex-wrap: wrap; gap: var(--espace-2); align-items: end; }
    .filtres label { flex: 1 1 12rem; min-width: 0; }
    .liste { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: var(--espace-3); }
    .avis { display: flex; flex-direction: column; gap: var(--espace-2); }
    .avis__tete { display: flex; flex-wrap: wrap; gap: var(--espace-2); align-items: baseline; justify-content: space-between; }
    .avis__produit { font-weight: 600; overflow-wrap: anywhere; }
    .avis__meta { color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); }
    .note { font-family: var(--police-mono); font-weight: 700; }
    .etat { display: inline-block; padding: 0 var(--espace-2); font-size: var(--taille-sm); font-weight: 600; border: 1px solid currentColor; border-radius: var(--rayon-sm); }
    .etat--EN_ATTENTE { color: var(--couleur-info); }
    .etat--APPROUVE { color: var(--couleur-succes); }
    .etat--REJETE { color: var(--couleur-promo); }
    .texte { margin: 0; overflow-wrap: anywhere; white-space: pre-line; }
    .reponse { padding: var(--espace-2) var(--espace-3); background: var(--couleur-fond); border-inline-start: 3px solid var(--couleur-accent); overflow-wrap: anywhere; }
    .photos { display: flex; flex-wrap: wrap; gap: var(--espace-2); }
    .photos img { width: 5rem; height: 5rem; object-fit: cover; border-radius: var(--rayon-sm); }
    .actions { display: flex; flex-wrap: wrap; gap: var(--espace-2); }
    .pagination { display: flex; align-items: center; justify-content: space-between; gap: var(--espace-2); margin-block-start: var(--espace-3); }
  `,
  template: `
    <main class="conteneur adm-page">
      <h1 class="adm-titre">Avis clients</h1>
      <div aria-live="polite">
        @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
        @if (confirmation(); as c) { <p class="adm-info" role="status">{{ c }}</p> }
      </div>

      <form class="filtres" role="search" (ngSubmit)="filtrer()">
        <label class="adm-etiquette">Statut
          <select class="adm-saisie" name="statut" [(ngModel)]="statut" (ngModelChange)="filtrer()">
            <option value="EN_ATTENTE">À modérer</option>
            <option value="APPROUVE">Approuvés</option>
            <option value="REJETE">Rejetés</option>
            <option value="TOUS">Tous</option>
          </select>
        </label>
        <label class="adm-etiquette">Recherche
          <input class="adm-saisie" type="search" inputmode="search" name="q" autocomplete="off" placeholder="Produit, auteur, texte" [(ngModel)]="q" />
        </label>
        <button biBouton type="submit" variante="principal">Chercher</button>
      </form>

      <ul class="liste" aria-label="Avis">
        @for (a of page()?.elements ?? []; track a.id) {
          <li class="adm-carte avis">
            <div class="avis__tete">
              <span class="avis__produit">{{ a.produitNom }}</span>
              <span class="etat etat--{{ a.statut }}">{{ etats[a.statut] }}</span>
            </div>
            <p class="avis__meta">
              <span class="note">{{ a.note }}/5</span> · affiché « {{ a.signature }} »@if (a.achatVerifie) { · achat vérifié } · {{ a.dateCreation | date: 'd MMM y' : undefined : 'fr' }}
            </p>
            @if (a.titre) { <p class="texte"><strong>{{ a.titre }}</strong></p> }
            @if (a.commentaire) { <p class="texte">{{ a.commentaire }}</p> }
            @if (a.photos.length) {
              <div class="photos">@for (p of a.photos; track p) { <a [href]="p" target="_blank" rel="noopener"><img [src]="p" alt="Photo jointe à l'avis" loading="lazy" /></a> }</div>
            }
            @if (a.motifRejet) { <p class="avis__meta">Motif du rejet (interne) : {{ a.motifRejet }}</p> }
            @if (a.reponseBoutique) { <p class="reponse"><strong>Réponse de la boutique :</strong> {{ a.reponseBoutique }}</p> }

            @if (ouvert()?.id === a.id) {
              <form class="adm-formulaire" (ngSubmit)="valider(a)" #form="ngForm">
                @if (ouvert()?.action === 'REJETER') {
                  <label class="adm-etiquette">Motif du rejet (obligatoire, non montré au public)
                    <textarea class="adm-saisie" name="texte" rows="3" required minlength="5" maxlength="500" [(ngModel)]="texte"></textarea>
                  </label>
                } @else {
                  <label class="adm-etiquette">Réponse de la boutique (vide : retirer la réponse)
                    <textarea class="adm-saisie" name="texte" rows="3" maxlength="1000" [(ngModel)]="texte"></textarea>
                  </label>
                }
                <div class="actions">
                  <button biBouton type="submit" [variante]="ouvert()?.action === 'REJETER' ? 'danger' : 'principal'" [chargement]="envoi()" [disabled]="form.invalid">
                    {{ ouvert()?.action === 'REJETER' ? 'Rejeter l’avis' : 'Enregistrer la réponse' }}
                  </button>
                  <button biBouton type="button" variante="fantome" (click)="ouvert.set(null)">Annuler</button>
                </div>
              </form>
            } @else {
              <div class="actions">
                @if (a.statut !== 'APPROUVE') { <button biBouton type="button" variante="principal" [chargement]="envoi()" (click)="approuver(a)">Approuver</button> }
                @if (a.statut !== 'REJETE') { <button biBouton type="button" variante="danger" (click)="ouvrir(a, 'REJETER')">Rejeter…</button> }
                <button biBouton type="button" variante="contour" (click)="ouvrir(a, 'REPONDRE')">{{ a.reponseBoutique ? 'Modifier la réponse' : 'Répondre' }}</button>
              </div>
            }
          </li>
        } @empty {
          <li class="avis__meta">{{ chargement() ? 'Chargement…' : 'Aucun avis dans cette vue.' }}</li>
        }
      </ul>
      @if (page(); as p) {
        <div class="pagination">
          <button biBouton type="button" variante="fantome" [disabled]="p.page <= 1" (click)="charger(p.page - 1)">Précédent</button>
          <span>Page {{ p.page }} / {{ p.totalPages || 1 }} ({{ p.totalElements }})</span>
          <button biBouton type="button" variante="fantome" [disabled]="p.page >= p.totalPages" (click)="charger(p.page + 1)">Suivant</button>
        </div>
      }
    </main>
  `,
})
export class AvisAdminEcran implements OnInit {
  private readonly api = inject(ApiAdminService);

  protected readonly etats = LIBELLES_STATUT_AVIS;
  protected readonly page = signal<PageApi<AvisAdmin> | null>(null);
  protected readonly erreur = signal<string | null>(null);
  protected readonly confirmation = signal<string | null>(null);
  protected readonly chargement = signal(false);
  protected readonly envoi = signal(false);
  protected readonly ouvert = signal<{ id: number; action: 'REJETER' | 'REPONDRE' } | null>(null);
  protected statut: StatutAvis | 'TOUS' = 'EN_ATTENTE';
  protected q = '';
  protected texte = '';

  constructor() {
    inject(SeoService).definirPage({ titre: 'Avis clients', indexable: false });
  }

  ngOnInit(): void {
    void this.charger(1);
  }

  protected filtrer(): void {
    void this.charger(1);
  }

  protected async charger(page: number): Promise<void> {
    this.chargement.set(true);
    this.erreur.set(null);
    try {
      const params: Record<string, string> = { statut: this.statut, page: String(page), taille: '20' };
      if (this.q.trim()) params['q'] = this.q.trim();
      this.page.set(await this.api.get<PageApi<AvisAdmin>>(URL, params));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.chargement.set(false);
    }
  }

  protected ouvrir(a: AvisAdmin, action: 'REJETER' | 'REPONDRE'): void {
    this.texte = action === 'REPONDRE' ? (a.reponseBoutique ?? '') : '';
    this.ouvert.set({ id: a.id, action });
  }

  protected approuver(a: AvisAdmin): Promise<void> {
    return this.envoyer(a, 'approuver', 'Avis approuvé : il est publié et compte dans la note du produit.', () => this.api.post<AvisAdmin>(`${URL}/${a.id}/approuver`, { version: a.version }));
  }

  protected valider(a: AvisAdmin): Promise<void> {
    const rejet = this.ouvert()?.action === 'REJETER';
    return rejet
      ? this.envoyer(a, 'rejeter', 'Avis rejeté.', () => this.api.post<AvisAdmin>(`${URL}/${a.id}/rejeter`, { version: a.version, motif: this.texte.trim() }))
      : this.envoyer(a, 'repondre', 'Réponse enregistrée.', () => this.api.put<AvisAdmin>(`${URL}/${a.id}/reponse`, { version: a.version, reponse: this.texte.trim() }));
  }

  private async envoyer(a: AvisAdmin, _action: string, message: string, appel: () => Promise<AvisAdmin>): Promise<void> {
    if (this.envoi()) return;
    this.envoi.set(true);
    this.erreur.set(null);
    this.confirmation.set(null);
    try {
      await appel();
      this.ouvert.set(null);
      await this.charger(this.page()?.page ?? 1);
      this.confirmation.set(message);
    } catch (e) {
      const lue = lireErreur(e);
      this.erreur.set(lue.message);
      if (lue.code === 'MODIFICATION_CONCURRENTE') await this.charger(this.page()?.page ?? 1);
    } finally {
      this.envoi.set(false);
    }
  }
}
