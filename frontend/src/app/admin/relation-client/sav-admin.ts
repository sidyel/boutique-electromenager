import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { SeoService } from '../../noyau/seo/seo.service';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';
import { reduirePhoto } from '../noyau/reduire-photo';
import {
  CommandeSav, DetailSav, LIBELLES_GARANTIE_SAV, LIBELLES_MOTIF_SAV, LIBELLES_OBJET_SAV, LIBELLES_STATUT_SAV, LigneSav, MotifSav, ObjetSav,
  PageApi, StatutSav,
} from './modeles-relation-client';

const URL = '/api/admin/sav';

/** Sur mobile la fiche s'ouvre sous la liste : on la ramène à l'écran (navigateur seulement, jamais pendant le rendu serveur). */
function montrerFiche(): void {
  if (typeof document === 'undefined') return;
  setTimeout(() => document.querySelector('article[aria-label]')?.scrollIntoView?.({ block: 'start' }));
}

/**
 * Après-vente : demandes actives par défaut (les plus anciennes d'abord), fiche avec le fil de messages (notes internes
 * signalées, jamais montrées au client), changement de statut, photos, et saisie d'une demande <strong>au nom d'un client</strong>
 * sur une commande expédiée ou livrée. La première réponse visible de l'équipe passe la demande « Ouverte » à « En cours ».
 */
@Component({
  selector: 'bi-sav-admin',
  imports: [FormsModule, RouterLink, DatePipe, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .mise-en-page { display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--espace-4); }
    .mise-en-page > * { min-width: 0; }
    input, select, textarea { max-width: 100%; }
    @media (min-width: 64rem) { .mise-en-page { grid-template-columns: minmax(0, 24rem) minmax(0, 1fr); align-items: start; } }
    .filtres { display: flex; flex-wrap: wrap; gap: var(--espace-2); align-items: end; }
    .filtres label { flex: 1 1 11rem; min-width: 0; }
    .liste { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: var(--espace-1); }
    .ligne { display: flex; flex-direction: column; gap: var(--espace-1); width: 100%; min-height: 2.75rem; padding: var(--espace-2) var(--espace-3); font: inherit; text-align: start; color: inherit; background: var(--couleur-surface); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); cursor: pointer; }
    .ligne[aria-current='true'] { border-color: var(--couleur-accent); background: var(--couleur-accent-leger); }
    .ligne__nom { font-weight: 600; overflow-wrap: anywhere; }
    .ligne__meta { color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); overflow-wrap: anywhere; }
    .pagination { display: flex; align-items: center; justify-content: space-between; gap: var(--espace-2); margin-block-start: var(--espace-3); }
    dl { display: grid; grid-template-columns: minmax(0, auto) minmax(0, 1fr); gap: var(--espace-1) var(--espace-3); margin: 0; }
    dt { color: var(--couleur-texte-secondaire); }
    dd { margin: 0; overflow-wrap: anywhere; }
    .fil { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: var(--espace-2); }
    .message { padding: var(--espace-2) var(--espace-3); background: var(--couleur-fond); border-radius: var(--rayon-sm); overflow-wrap: anywhere; }
    .message--boutique { border-inline-start: 3px solid var(--couleur-accent); }
    .message--interne { background: var(--couleur-accent-leger); border-style: dashed; border-width: 1px; border-color: var(--couleur-accent); }
    .message__entete { color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); }
    .message p { margin: var(--espace-1) 0 0; white-space: pre-line; }
    .formats { margin: var(--espace-1) 0 0; font-size: var(--taille-sm); color: var(--couleur-texte-secondaire); }
    .photos { display: flex; flex-wrap: wrap; gap: var(--espace-2); }
    .photos img { width: 5rem; height: 5rem; object-fit: cover; border-radius: var(--rayon-sm); }
    .case { display: flex; align-items: center; gap: var(--espace-2); min-height: 2.75rem; }
    .case input { width: 1.5rem; height: 1.5rem; flex: none; }
    input[type='file'] { min-height: 2.75rem; padding-block: var(--espace-2); font-size: 1rem; max-width: 100%; }
    .recherche-commande { display: flex; gap: var(--espace-2); align-items: end; }
    .recherche-commande label { flex: 1; min-width: 0; }
    .commande-choisie { margin: 0; padding: var(--espace-2) var(--espace-3); background: var(--couleur-accent-leger); border-radius: var(--rayon-sm); overflow-wrap: anywhere; }
    .photo { display: inline-flex; flex-direction: column; gap: var(--espace-1); align-items: start; }
    .actions { display: flex; flex-wrap: wrap; gap: var(--espace-2); }
  `,
  template: `
    <main class="conteneur adm-page">
      <h1 class="adm-titre">Après-vente</h1>
      <div class="adm-actions"><button biBouton type="button" variante="principal" (click)="nouvelle()">Saisir une demande</button></div>
      <div aria-live="polite">
        @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
        @if (confirmation(); as c) { <p class="adm-info" role="status">{{ c }}</p> }
      </div>

      <form class="filtres" role="search" (ngSubmit)="filtrer()">
        <label class="adm-etiquette">Statut
          <select class="adm-saisie" name="statut" [(ngModel)]="statut" (ngModelChange)="filtrer()">
            <option value="ACTIVES">À traiter</option>
            @for (s of listeStatuts; track s) { <option [value]="s">{{ statuts[s] }}</option> }
            <option value="TOUS">Toutes</option>
          </select>
        </label>
        <label class="adm-etiquette">Objet
          <select class="adm-saisie" name="objet" [(ngModel)]="objet" (ngModelChange)="filtrer()">
            <option value="">Tous</option>
            @for (o of listeObjets; track o) { <option [value]="o">{{ objets[o] }}</option> }
          </select>
        </label>
        <label class="adm-etiquette">Intervention
          <select class="adm-saisie" name="payante" [(ngModel)]="payante" (ngModelChange)="filtrer()">
            <option value="">Toutes</option><option value="false">Gratuites</option><option value="true">Payantes</option>
          </select>
        </label>
        <label class="adm-etiquette">Garantie
          <select class="adm-saisie" name="garantie" [(ngModel)]="garantie" (ngModelChange)="filtrer()">
            <option value="">Toutes</option>
            @for (g of listeGaranties; track g) { <option [value]="g">{{ garanties[g] }}</option> }
          </select>
        </label>
        <label class="adm-etiquette">Recherche
          <input class="adm-saisie" type="search" inputmode="search" name="q" autocomplete="off" placeholder="N° de commande" [(ngModel)]="q" />
        </label>
        <button biBouton type="submit" variante="principal">Chercher</button>
      </form>

      <div class="mise-en-page">
        <section aria-label="Demandes">
          <ul class="liste">
            @for (d of page()?.elements ?? []; track d.id) {
              <li>
                <button type="button" class="ligne" [attr.aria-current]="detail()?.id === d.id" (click)="ouvrir(d.id)">
                  <span class="ligne__nom">{{ d.commandeNumero }} · {{ d.clientNom }}</span>
                  <span class="ligne__meta">{{ objets[d.objet] }} · {{ statuts[d.statut] }}@if (d.garantie) { · {{ garanties[d.garantie] }} }@if (d.payante) { · payante } · {{ d.nombreMessages }} message(s)</span>
                  <span class="ligne__meta">Ouverte le {{ d.dateCreation | date: 'd MMM y' : undefined : 'fr' }}@if (d.creeeParEquipe) { · saisie par l'équipe }</span>
                </button>
              </li>
            } @empty {
              <li class="ligne__meta">{{ chargement() ? 'Chargement…' : 'Aucune demande dans cette vue.' }}</li>
            }
          </ul>
          @if (page(); as p) {
            <div class="pagination">
              <button biBouton type="button" variante="fantome" [disabled]="p.page <= 1" (click)="charger(p.page - 1)">Précédent</button>
              <span>Page {{ p.page }} / {{ p.totalPages || 1 }} ({{ p.totalElements }})</span>
              <button biBouton type="button" variante="fantome" [disabled]="p.page >= p.totalPages" (click)="charger(p.page + 1)">Suivant</button>
            </div>
          }
        </section>

        @if (creation()) {
          <form class="adm-carte adm-formulaire" (ngSubmit)="creer()" #fc="ngForm" aria-label="Nouvelle demande">
            <h2>Saisir une demande au nom d'un client</h2>
            <div class="recherche-commande">
              <label class="adm-etiquette">Retrouver la commande (n° CMD-…, téléphone ou nom)
                <input class="adm-saisie" name="rechercheCommande" type="search" inputmode="search" autocomplete="off" placeholder="CMD-… ou 77…"
                  [(ngModel)]="rechercheCommande" (keydown.enter)="chercherCommandes(); $event.preventDefault()" />
              </label>
              <button biBouton type="button" variante="contour" [chargement]="rechercheEnCours()" (click)="chercherCommandes()">Chercher</button>
            </div>
            @if (choisie(); as c) {
              <p class="commande-choisie" role="status"><strong>{{ c.numero }}</strong> · {{ c.nomClient }} · {{ c.telephone }} · {{ c.statut }}
                <button biBouton type="button" variante="fantome" (click)="choisie.set(null); nouvelleDemande.commandeId = null">Changer</button></p>
              @if (c.lignes.length) {
                <label class="adm-etiquette">Produit concerné (facultatif)
                  <select class="adm-saisie" name="ligneId" [(ngModel)]="nouvelleDemande.ligneCommandeId">
                    <option [ngValue]="null">Toute la commande</option>
                    @for (l of c.lignes; track l.id) { <option [ngValue]="l.id">{{ l.nomProduit }} × {{ l.quantite }}</option> }
                  </select>
                </label>
              }
            } @else if (resultats() !== null) {
              <ul class="liste" aria-label="Commandes trouvées">
                @for (c of resultats(); track c.id) {
                  <li>
                    <button type="button" class="ligne" [disabled]="!c.eligible" (click)="choisir(c)">
                      <span class="ligne__nom">{{ c.numero }} · {{ c.nomClient }}</span>
                      <span class="ligne__meta">{{ c.telephone }} · {{ c.statut }} · {{ c.dateCreation | date: 'd MMM y' : undefined : 'fr' }}</span>
                      @if (!c.eligible) { <span class="ligne__meta">Non utilisable : la commande doit être expédiée ou livrée.</span> }
                    </button>
                  </li>
                } @empty { <li class="ligne__meta">Aucune commande trouvée.</li> }
              </ul>
            }
            <label class="adm-etiquette">Motif
              <select class="adm-saisie" name="motif" [(ngModel)]="nouvelleDemande.motif">
                @for (m of listeMotifs; track m) { <option [value]="m">{{ motifs[m] }}</option> }
              </select>
            </label>
            <label class="adm-etiquette">Description (ce que le client a dit)
              <textarea class="adm-saisie" name="description" rows="4" required maxlength="4000" [(ngModel)]="nouvelleDemande.description"></textarea>
            </label>
            @if (erreurFiche(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
            <div class="adm-actions">
              <button biBouton type="submit" variante="principal" [chargement]="envoi()" [disabled]="fc.invalid || !nouvelleDemande.commandeId">Créer la demande</button>
              <button biBouton type="button" variante="fantome" (click)="creation.set(false)">Annuler</button>
            </div>
          </form>
        } @else if (detail(); as d) {
          <article class="adm-carte" aria-label="Demande d'après-vente">
            <h2>{{ d.commandeNumero }} · {{ objets[d.objet] }}</h2>
            <dl>
              <dt>Client</dt><dd>{{ d.clientNom }}@if (d.clientId) { (<a [routerLink]="['/admin/clients']" [queryParams]="{ ouvrir: d.clientId }">fiche</a>) }</dd>
              <dt>Contact</dt><dd>{{ d.clientEmail }} · <a [href]="'tel:' + d.clientTelephone">{{ d.clientTelephone }}</a></dd>
              <dt>Commande</dt><dd><a [routerLink]="['/admin/commandes']" [queryParams]="{ q: d.commandeNumero }">{{ d.commandeNumero }}</a> ({{ d.commandeStatut }})</dd>
              @if (d.ligne; as l) { <dt>Produit</dt><dd>{{ l.nomProduit }} ({{ l.sku }}) × {{ l.quantite }}</dd> }
              @if (d.garantie) {
                <dt>Garantie</dt><dd>{{ garanties[d.garantie] }}@if (d.garantieJusquAu) { jusqu'au {{ d.garantieJusquAu | date: 'd MMM y' : undefined : 'fr' }} }
                  · @if (d.payante) { intervention payante@if (d.montantEstime) { (déplacement {{ d.montantEstime | prixFcfa }}) } } @else { intervention gratuite }</dd>
              }
              @if (d.motifRefus) { <dt>Motif du refus</dt><dd>{{ d.motifRefus }}</dd> }
              <dt>Ouverte</dt><dd>{{ d.dateCreation | date: 'd MMM y, HH:mm' : undefined : 'fr' }}@if (d.creeeParEquipe) { · saisie par l'équipe }</dd>
            </dl>
            <p class="message">{{ d.description }}</p>

            <label class="adm-etiquette">Statut
              <select class="adm-saisie" name="statutDemande" [ngModel]="d.statut" (ngModelChange)="choisirStatut(d, $event)">
                @for (s of listeStatuts; track s) { <option [value]="s" [disabled]="s === 'PLANIFIEE' && d.statut !== 'PLANIFIEE'">{{ statuts[s] }}</option> }
              </select>
            </label>
            @if (refusEnCours(); as r) {
              <div class="adm-formulaire" role="group" aria-label="Refuser la demande">
                <label class="adm-etiquette">Motif du refus (communiqué au client)
                  <textarea class="adm-saisie" name="motifRefus" rows="3" maxlength="1000" [(ngModel)]="motifRefus"></textarea>
                </label>
                <div class="actions">
                  <button biBouton type="button" variante="principal" [disabled]="envoi() || !motifRefus.trim()" (click)="confirmerRefus(d)">Refuser la demande</button>
                  <button biBouton type="button" variante="fantome" (click)="refusEnCours.set(false)">Annuler</button>
                </div>
              </div>
            }

            <h3>Intervention</h3>
            @if (d.passage; as p) {
              <p>Prévue le {{ p.date | date: 'EEEE d MMMM y' : undefined : 'fr' }}, {{ p.creneau === 'MATIN' ? 'le matin' : 'l\'après-midi' }}
                @if (p.technicien) { · {{ p.technicien }} }@if (p.etape) { · {{ p.etape }} }</p>
              @if (!p.etape) { <button biBouton type="button" variante="fantome" [disabled]="envoi()" (click)="annulerIntervention(d)">Annuler l'intervention</button> }
            }
            @if (d.statut !== 'RESOLUE' && d.statut !== 'REFUSEE') {
              <form class="adm-formulaire filtres" (ngSubmit)="planifier(d)" aria-label="Planifier l'intervention">
                <label class="adm-etiquette">Jour
                  <input class="adm-saisie" type="date" name="jourIntervention" required [(ngModel)]="planification.date" />
                </label>
                <label class="adm-etiquette">Moment
                  <select class="adm-saisie" name="creneauIntervention" [(ngModel)]="planification.creneau">
                    <option value="MATIN">Matin</option><option value="APRES_MIDI">Après-midi</option>
                  </select>
                </label>
                <label class="adm-etiquette">Technicien
                  <select class="adm-saisie" name="technicienIntervention" required [(ngModel)]="planification.technicienId">
                    <option [ngValue]="null">Choisir…</option>
                    @for (t of techniciens(); track t.id) { <option [ngValue]="t.id">{{ t.nom }}</option> }
                  </select>
                </label>
                <button biBouton type="submit" variante="principal" [disabled]="envoi() || !planification.date || !planification.technicienId">{{ d.passage ? 'Déplacer' : 'Planifier' }}</button>
              </form>
            }

            @if (d.photosClient.length) {
              <h3>Photos du client ({{ d.photosClient.length }})</h3>
              <div class="photos">@for (p of d.photosClient; track p) { <div class="photo"><a [href]="p" target="_blank" rel="noopener"><img [src]="p" alt="Photo envoyée par le client" loading="lazy" /></a></div> }</div>
            }

            <h3>Photos ({{ d.photos.length }}/10)</h3>
            @if (d.photos.length) {
              <div class="photos">@for (p of d.photos; track p) { <div class="photo"><a [href]="p" target="_blank" rel="noopener"><img [src]="p" alt="Photo jointe à la demande" loading="lazy" /></a><button biBouton type="button" variante="fantome" [disabled]="envoiPhoto()" (click)="retirerPhoto(d, p)">Retirer</button></div> }</div>
            }
            <input type="file" accept="image/jpeg,image/png,image/webp,image/heic,image/heif,.heic,.heif" [disabled]="envoiPhoto() || d.photos.length >= 10" (change)="ajouterPhoto(d, $event)" aria-label="Ajouter une photo" />
            <p class="formats">JPEG, PNG, WebP ou HEIC (iPhone, converti en JPEG). Les grandes photos sont réduites avant l'envoi.</p>
            @if (erreurPhoto(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }

            <h3>Échanges</h3>
            <ul class="fil">
              @for (m of d.messages; track m.id) {
                <li class="message" [class.message--boutique]="m.deLaBoutique" [class.message--interne]="m.noteInterne">
                  <span class="message__entete">{{ m.nomAuteur }} · {{ m.date | date: 'd MMM, HH:mm' : undefined : 'fr' }}@if (m.noteInterne) { · <strong>note interne, invisible du client</strong> }</span>
                  <p>{{ m.contenu }}</p>
                </li>
              }
            </ul>
            <form class="adm-formulaire" (ngSubmit)="envoyerMessage(d)" #fm="ngForm">
              <label class="adm-etiquette">Nouveau message
                <textarea class="adm-saisie" name="contenu" rows="3" required maxlength="4000" [(ngModel)]="message"></textarea>
              </label>
              <label class="case"><input type="checkbox" name="noteInterne" [(ngModel)]="noteInterne" /> Note interne (le client ne la voit pas)</label>
              @if (erreurFiche(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
              <div class="actions">
                <button biBouton type="submit" variante="principal" [chargement]="envoi()" [disabled]="fm.invalid">{{ noteInterne ? 'Ajouter la note' : 'Répondre au client' }}</button>
              </div>
            </form>
          </article>
        }
      </div>
    </main>
  `,
})
export class SavAdmin implements OnInit {
  private readonly api = inject(ApiAdminService);
  private readonly route = inject(ActivatedRoute);

  protected readonly motifs = LIBELLES_MOTIF_SAV;
  protected readonly statuts = LIBELLES_STATUT_SAV;
  protected readonly listeMotifs = Object.keys(LIBELLES_MOTIF_SAV) as MotifSav[];
  protected readonly listeStatuts = Object.keys(LIBELLES_STATUT_SAV) as StatutSav[];
  protected readonly objets = LIBELLES_OBJET_SAV;
  protected readonly garanties = LIBELLES_GARANTIE_SAV;
  protected readonly listeObjets = Object.keys(LIBELLES_OBJET_SAV) as ObjetSav[];
  protected readonly listeGaranties = Object.keys(LIBELLES_GARANTIE_SAV) as (keyof typeof LIBELLES_GARANTIE_SAV)[];
  protected readonly refusEnCours = signal(false);
  protected readonly techniciens = signal<{ id: number; nom: string }[]>([]);
  protected objet = '';
  protected payante = '';
  protected garantie = '';
  protected motifRefus = '';
  protected planification: { date: string; creneau: 'MATIN' | 'APRES_MIDI'; technicienId: number | null } = {
    date: '', creneau: 'MATIN', technicienId: null,
  };
  protected readonly page = signal<PageApi<LigneSav> | null>(null);
  protected readonly detail = signal<DetailSav | null>(null);
  protected readonly creation = signal(false);
  protected readonly erreur = signal<string | null>(null);
  protected readonly erreurFiche = signal<string | null>(null);
  protected readonly confirmation = signal<string | null>(null);
  protected readonly chargement = signal(false);
  protected readonly envoi = signal(false);
  protected readonly envoiPhoto = signal(false);
  protected readonly erreurPhoto = signal<string | null>(null);
  protected readonly resultats = signal<CommandeSav[] | null>(null);
  protected readonly choisie = signal<CommandeSav | null>(null);
  protected readonly rechercheEnCours = signal(false);
  protected rechercheCommande = '';
  protected statut: StatutSav | 'ACTIVES' | 'TOUS' = 'ACTIVES';
  protected q = '';
  protected message = '';
  protected noteInterne = false;
  protected nouvelleDemande: { commandeId: number | null; ligneCommandeId: number | null; motif: MotifSav; description: string } = vide();

  constructor() {
    inject(SeoService).definirPage({ titre: 'Après-vente', indexable: false });
  }

  ngOnInit(): void {
    void this.charger(1);
    this.api.get<{ techniciens: { id: number; nom: string; actif: boolean }[] }>('/api/admin/techniciens').then(
      (r) => this.techniciens.set(r.techniciens.filter((t) => t.actif)),
      () => undefined,
    );
    const id = Number(this.route.snapshot.queryParamMap.get('ouvrir'));
    if (id > 0) void this.ouvrir(id);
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
      if (this.objet) params['objet'] = this.objet;
      if (this.payante) params['payante'] = this.payante;
      if (this.garantie) params['garantie'] = this.garantie;
      this.page.set(await this.api.get<PageApi<LigneSav>>(URL, params));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.chargement.set(false);
    }
  }

  protected async ouvrir(id: number): Promise<void> {
    this.erreurPhoto.set(null);
    this.erreur.set(null);
    this.erreurFiche.set(null);
    this.confirmation.set(null);
    try {
      this.afficher(await this.api.get<DetailSav>(`${URL}/${id}`));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  private afficher(d: DetailSav): void {
    this.creation.set(false);
    this.detail.set(d);
    montrerFiche();
    this.message = '';
    this.noteInterne = false;
  }

  protected nouvelle(): void {
    this.nouvelleDemande = vide();
    this.rechercheCommande = '';
    this.resultats.set(null);
    this.choisie.set(null);
    this.erreurFiche.set(null);
    this.detail.set(null);
    this.creation.set(true);
  }

  protected async chercherCommandes(): Promise<void> {
    const q = this.rechercheCommande.trim();
    if (q.length < 3) {
      this.erreurFiche.set('Saisissez au moins 3 caractères : numéro de commande, téléphone ou nom.');
      return;
    }
    this.rechercheEnCours.set(true);
    this.erreurFiche.set(null);
    try {
      this.resultats.set(await this.api.get<CommandeSav[]>(`${URL}/commandes`, { q }));
    } catch (e) {
      this.erreurFiche.set(lireErreur(e).message);
    } finally {
      this.rechercheEnCours.set(false);
    }
  }

  protected choisir(c: CommandeSav): void {
    this.choisie.set(c);
    this.nouvelleDemande.commandeId = c.id;
    this.nouvelleDemande.ligneCommandeId = null;
  }

  /** Retire une photo (le fichier est aussi supprimé du stockage) après confirmation. */
  protected async retirerPhoto(d: DetailSav, url: string): Promise<void> {
    if (typeof window !== 'undefined' && !window.confirm('Retirer cette photo ? Elle sera supprimée définitivement.')) return;
    this.envoiPhoto.set(true);
    this.erreurFiche.set(null);
    try {
      await this.api.supprimer(`${URL}/${d.id}/photos?url=${encodeURIComponent(url)}`);
      await this.ouvrir(d.id);
      this.confirmation.set('Photo retirée.');
    } catch (e) {
      this.erreurFiche.set(lireErreur(e).message);
    } finally {
      this.envoiPhoto.set(false);
    }
  }

  protected async creer(): Promise<void> {
    if (this.envoi() || !this.nouvelleDemande.commandeId) return;
    const n = this.nouvelleDemande;
    await this.executer(async () => {
      const d = await this.api.post<DetailSav>(URL, {
        commandeId: n.commandeId, ligneCommandeId: n.ligneCommandeId || null, motif: n.motif, description: n.description.trim(),
      });
      this.afficher(d);
      await this.charger(1);
      this.confirmation.set('Demande créée au nom du client.');
    });
  }

  protected envoyerMessage(d: DetailSav): Promise<void> {
    return this.executer(async () => {
      const maj = await this.api.post<DetailSav>(`${URL}/${d.id}/messages`, { version: d.version, contenu: this.message.trim(), noteInterne: this.noteInterne });
      this.afficher(maj);
      await this.charger(this.page()?.page ?? 1);
      this.confirmation.set(this.noteInterne ? 'Note ajoutée.' : 'Réponse enregistrée.');
    });
  }

  protected choisirStatut(d: DetailSav, statut: StatutSav): Promise<void> {
    this.refusEnCours.set(statut === 'REFUSEE' && d.statut !== 'REFUSEE');
    this.motifRefus = '';
    if (statut === 'REFUSEE' || statut === 'PLANIFIEE') return Promise.resolve();
    return this.changerStatut(d, statut);
  }

  protected confirmerRefus(d: DetailSav): Promise<void> {
    return this.changerStatut(d, 'REFUSEE', this.motifRefus.trim());
  }

  protected planifier(d: DetailSav): Promise<void> {
    const p = this.planification;
    return this.executer(async () => {
      this.afficher(await this.api.post<DetailSav>(`${URL}/${d.id}/intervention`, { date: p.date, creneau: p.creneau, technicienId: p.technicienId }));
      await this.charger(this.page()?.page ?? 1);
      this.confirmation.set('Intervention planifiée : le client est prévenu.');
    });
  }

  protected annulerIntervention(d: DetailSav): Promise<void> {
    return this.executer(async () => {
      this.afficher(await this.api.supprimer<DetailSav>(`${URL}/${d.id}/intervention`));
      await this.charger(this.page()?.page ?? 1);
      this.confirmation.set('Intervention annulée.');
    });
  }

  protected changerStatut(d: DetailSav, statut: StatutSav, motif?: string): Promise<void> {
    if (statut === d.statut) return Promise.resolve();
    return this.executer(async () => {
      this.refusEnCours.set(false);
      this.afficher(await this.api.put<DetailSav>(`${URL}/${d.id}/statut`, { version: d.version, statut, motif: motif ?? null }));
      await this.charger(this.page()?.page ?? 1);
      this.confirmation.set(`Statut : ${this.statuts[statut]}.`);
    });
  }

  protected async ajouterPhoto(d: DetailSav, evenement: Event): Promise<void> {
    const champ = evenement.target as HTMLInputElement;
    const fichier = champ.files?.[0];
    if (!fichier) return;
    this.envoiPhoto.set(true);
    this.erreurFiche.set(null);
    this.erreurPhoto.set(null);
    try {
      const corps = new FormData();
      corps.append('fichier', await reduirePhoto(fichier));
      await this.api.post(`${URL}/${d.id}/photos`, corps);
      await this.ouvrir(d.id);
      this.confirmation.set('Photo ajoutée.');
    } catch (e) {
      this.erreurPhoto.set(lireErreur(e).message);
    } finally {
      champ.value = '';
      this.envoiPhoto.set(false);
    }
  }

  private async executer(action: () => Promise<void>): Promise<void> {
    if (this.envoi()) return;
    this.envoi.set(true);
    this.erreurFiche.set(null);
    this.confirmation.set(null);
    try {
      await action();
    } catch (e) {
      const lue = lireErreur(e);
      this.erreurFiche.set(lue.message);
      if (lue.code === 'MODIFICATION_CONCURRENTE') {
        const id = this.detail()?.id;
        if (id) await this.ouvrir(id);
        this.erreurFiche.set(lue.message);
      }
    } finally {
      this.envoi.set(false);
    }
  }
}

function vide() {
  return { commandeId: null as number | null, ligneCommandeId: null as number | null, motif: 'DEFECTUEUX' as MotifSav, description: '' };
}
