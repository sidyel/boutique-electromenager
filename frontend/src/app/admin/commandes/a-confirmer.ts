import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { PlateformeService } from '../../noyau/plateforme.service';
import { SeoService } from '../../noyau/seo/seo.service';
import { RdvCommande } from '../rendez-vous/rdv-commande';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';
import {
  DetailCommande,
  MOTIFS_ANNULATION,
  MotifAnnulation,
  PageCommandes,
  ResumeCommande,
  niveauAlerte,
} from './modeles-commande';

/** Intervalle d'actualisation de la file (ETag : une réponse 304 ne transfère rien tant que rien n'a changé). */
const INTERVALLE_MS = 30_000;

/**
 * Écran de confirmation des commandes à la livraison, pensé pour le téléphone : la commande la plus ancienne en haut,
 * l'historique du numéro pour repérer les fausses commandes, appel et WhatsApp en un toucher, confirmer ou annuler en
 * un geste (les actions restent en bas de l'écran, au pouce), puis la commande suivante s'affiche.
 */
@Component({
  selector: 'bi-a-confirmer',
  imports: [FormsModule, DatePipe, RouterLink, Bouton, PrixFcfaPipe, RdvCommande],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .conf { padding-block: var(--espace-4) 9rem; }
    .conf__entete { display: flex; justify-content: space-between; align-items: baseline; gap: var(--espace-3); margin-bottom: var(--espace-3); }
    .conf__entete h1 { margin: 0; font-size: var(--taille-xl); }
    .conf__tete { display: flex; flex-direction: column; gap: var(--espace-1); }
    .conf__numero { font-family: var(--police-mono); font-weight: 600; }
    .conf__tel { font-family: var(--police-mono); font-size: var(--taille-lg); }
    .conf__total { font-size: var(--taille-xl); font-weight: 700; }
    .conf__liste { margin: 0; padding: 0; list-style: none; }
    .conf__liste li { display: flex; justify-content: space-between; gap: var(--espace-3); padding-block: var(--espace-2); border-bottom: 1px solid var(--couleur-bordure); }
    .conf__alerte--risque { background: var(--couleur-danger-leger); border-color: var(--couleur-danger); color: var(--couleur-danger-fonce); }
    .conf__alerte--prudence { background: var(--couleur-alerte-fond); border-color: var(--couleur-alerte); }
    .conf__alerte--aucun { background: var(--couleur-succes-leger); border-color: var(--couleur-succes); color: var(--couleur-succes-fonce); }
    .conf__barre {
      position: fixed; inset-inline: 0; inset-block-end: 0; z-index: 20;
      display: flex; flex-direction: column; gap: var(--espace-2);
      padding: var(--espace-3) var(--espace-4) calc(var(--espace-3) + env(safe-area-inset-bottom));
      background: var(--couleur-surface); border-top: 1px solid var(--couleur-bordure);
    }
    .conf__ligne { display: grid; grid-template-columns: 1fr 1fr; gap: var(--espace-2); }
    .conf__feuille { position: fixed; inset: 0; z-index: 30; display: flex; align-items: flex-end; background: rgb(0 0 0 / 0.5); }
    .conf__contenu { width: 100%; max-height: 90dvh; overflow-y: auto; padding: var(--espace-4); background: var(--couleur-surface); border-radius: var(--rayon-md) var(--rayon-md) 0 0; }
    .conf__motif { display: flex; align-items: center; gap: var(--espace-3); min-height: 2.75rem; font-size: 1rem; }
    .conf__motif input { width: 1.25rem; height: 1.25rem; flex: none; }
    .conf__vide { text-align: center; padding-block: var(--espace-8); }
    @media (min-width: 48rem) {
      .conf__barre { position: static; border: 0; padding: 0; background: none; flex-direction: row; margin-top: var(--espace-4); }
      .conf__barre .conf__ligne { flex: 1; }
      .conf { padding-bottom: var(--espace-6); }
      .conf__feuille { align-items: center; justify-content: center; }
      .conf__contenu { max-width: 28rem; border-radius: var(--rayon-md); }
    }
  `,
  template: `
    <section class="conteneur conf" aria-live="polite">
      <div class="conf__entete">
        <h1>À confirmer</h1>
        <span>{{ total() }} en attente · <a routerLink="/admin/commandes">Toutes les commandes</a></span>
      </div>

      @if (info()) { <p class="adm-info" role="status">{{ info() }}</p> }
      @if (erreur()) { <p class="adm-erreur" role="alert">{{ erreur() }}</p> }

      @if (chargement()) {
        <p>Chargement…</p>
      } @else if (!courante()) {
        <div class="conf__vide adm-carte">
          <p><strong>Plus aucune commande à confirmer.</strong></p>
          <p>La liste s'actualise toute seule toutes les 30 secondes.</p>
        </div>
      } @else {
        @if (courante(); as c) {
          <div class="adm-carte conf__tete">
            <span class="conf__numero">{{ c.numero }}</span>
            <span>{{ c.nomClient || 'Client sans nom' }}</span>
            <span class="conf__tel">{{ c.telephone }}</span>
            <span class="conf__total">{{ c.total | prixFcfa }}</span>
            <small>Passée le {{ c.dateCreation | date: 'dd/MM HH:mm' }}
              @if (c.expireLe) { · annulée automatiquement le {{ c.expireLe | date: 'dd/MM HH:mm' }} }</small>
          </div>
        }

        @if (detail(); as d) {
          <p class="adm-alerte conf__alerte--{{ niveau() }}" style="margin-top: var(--espace-3)">
            @if (d.client.autres === 0) {
              <strong>Première commande de ce numéro.</strong>
            } @else {
              <strong>Ce numéro a {{ d.client.autres }} autre(s) commande(s)</strong> :
              {{ d.client.livrees }} livrée(s), {{ d.client.annulees }} annulée(s)
              @if (d.client.injoignables) { dont {{ d.client.injoignables }} injoignable(s) }
              @if (d.client.faussesAdresses) { , {{ d.client.faussesAdresses }} faux numéro }
              @if (d.client.enCours) { · {{ d.client.enCours }} en cours }
            }
          </p>
          @if (d.client.recentes.length) {
            <details>
              <summary style="min-height: 2.75rem; display: flex; align-items: center">Voir ces commandes</summary>
              <ul class="conf__liste">
                @for (o of d.client.recentes; track o.numero) {
                  <li><span>{{ o.numero }} · {{ o.date | date: 'dd/MM/yy' }}</span><span>{{ libelleStatut(o.statut) }}{{ o.motifAnnulation ? ' (' + libelleMotif(o.motifAnnulation) + ')' : '' }}</span></li>
                }
              </ul>
            </details>
          }

          <h2 style="font-size: var(--taille-lg); margin-block: var(--espace-4) var(--espace-2)">Articles</h2>
          <ul class="conf__liste">
            @for (l of d.lignes; track $index) {
              <li><span>{{ l.quantite }} × {{ l.nom }}<br /><small>{{ l.variante }}</small></span><span>{{ l.total | prixFcfa }}</span></li>
            }
          </ul>
          @if (d.adresse) { <p><strong>Livraison :</strong> {{ d.adresse }}</p> }
          <bi-rdv-commande [numero]="d.numero" />
          @if (d.acompteAttendu) {
            <p class="adm-alerte"><strong>Devis accepté : acompte attendu.</strong> La commande se confirme en
              <a [routerLink]="['/admin/commandes', d.numero]">enregistrant le versement</a>. Total {{ d.total | prixFcfa }}.</p>
          } @else {
          <p>Total à encaisser à la livraison : <strong>{{ d.total | prixFcfa }}</strong>
            (dont livraison {{ d.fraisLivraison | prixFcfa }}).</p>
          }
        } @else {
          <p>Chargement de la fiche…</p>
        }

        <div class="conf__barre">
          @if (detail(); as d) {
            <div class="conf__ligne">
              <a biBouton variante="secondaire" taille="lg" [href]="d.contact.lienAppel">Appeler</a>
              <a biBouton variante="secondaire" taille="lg" [href]="d.contact.lienWhatsapp" target="_blank" rel="noopener noreferrer">WhatsApp</a>
            </div>
          }
          <div class="conf__ligne">
            <button biBouton type="button" variante="danger" taille="lg" [disabled]="envoi()" (click)="ouvrirAnnulation()">Annuler</button>
            @if (detail() && !detail()!.acompteAttendu) {
              <button biBouton type="button" taille="lg" [chargement]="envoi()" (click)="confirmer()">Confirmer</button>
            }
          </div>
        </div>
      }
    </section>

    @if (annulationOuverte()) {
      <div class="conf__feuille" role="dialog" aria-modal="true" aria-labelledby="titre-annulation">
        <form class="conf__contenu adm-formulaire" (ngSubmit)="annuler()">
          <h2 id="titre-annulation" style="margin: 0; font-size: var(--taille-lg)">Motif de l'annulation</h2>
          @for (m of motifs; track m.code) {
            <label class="conf__motif">
              <input type="radio" name="motif" [value]="m.code" [(ngModel)]="motif" />
              <span>{{ m.libelle }}</span>
            </label>
          }
          @if (motif === 'AUTRE') {
            <label class="adm-etiquette">Précision
              <textarea class="adm-saisie" name="precision" rows="3" maxlength="500" required [(ngModel)]="precision"></textarea>
            </label>
          }
          <p>Le client sera prévenu par message, avec ce motif.</p>
          <div class="adm-actions">
            <button biBouton type="submit" variante="danger" [chargement]="envoi()" [disabled]="!motif">Annuler la commande</button>
            <button biBouton type="button" variante="fantome" (click)="fermerAnnulation()">Retour</button>
          </div>
        </form>
      </div>
    }
  `,
})
export class AConfirmer implements OnInit {
  private readonly api = inject(ApiAdminService);
  private readonly navigateur = inject(PlateformeService).estNavigateur;
  private readonly destruction = inject(DestroyRef);

  protected readonly motifs = MOTIFS_ANNULATION;
  protected readonly file = signal<ResumeCommande[]>([]);
  protected readonly courante = signal<ResumeCommande | null>(null);
  protected readonly detail = signal<DetailCommande | null>(null);
  protected readonly chargement = signal(true);
  protected readonly envoi = signal(false);
  protected readonly erreur = signal<string | null>(null);
  protected readonly info = signal<string | null>(null);
  protected readonly annulationOuverte = signal(false);
  protected readonly total = computed(() => this.file().length);
  protected readonly niveau = computed(() => (this.detail() ? niveauAlerte(this.detail()!.client) : 'aucun'));

  protected motif: MotifAnnulation | '' = '';
  protected precision = '';
  private etag: string | null = null;

  constructor() {
    inject(SeoService).definirPage({ titre: 'Commandes à confirmer', indexable: false });
  }

  ngOnInit(): void {
    if (!this.navigateur) return;
    void this.actualiser(true);
    const minuterie = setInterval(() => void this.actualiser(false), INTERVALLE_MS);
    this.destruction.onDestroy(() => clearInterval(minuterie));
  }

  protected libelleStatut(statut: string): string {
    return { LIVREE: 'Livrée', ANNULEE: 'Annulée', EN_ATTENTE_CONFIRMATION: 'À confirmer', CONFIRMEE: 'Confirmée' }[statut] ?? statut;
  }

  protected libelleMotif(code: string): string {
    return MOTIFS_ANNULATION.find((m) => m.code === code)?.libelle ?? code;
  }

  /** Relit la file ; la commande affichée reste en place tant qu'elle y est (un collègue peut l'avoir traitée entre-temps). */
  private async actualiser(premiere: boolean): Promise<void> {
    try {
      const r = await this.api.lireSiModifie<PageCommandes>(
        '/api/admin/commandes?statut=EN_ATTENTE_CONFIRMATION&taille=100',
        premiere ? null : this.etag,
      );
      this.etag = r.etag;
      if (r.corps === null) return;
      this.file.set(r.corps.elements);
      const actuelle = this.courante();
      if (!actuelle || !r.corps.elements.some((c) => c.numero === actuelle.numero)) {
        if (actuelle && !premiere) this.info.set(`La commande ${actuelle.numero} a été traitée par un collègue.`);
        await this.afficher(r.corps.elements[0] ?? null);
      }
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.chargement.set(false);
    }
  }

  private async afficher(commande: ResumeCommande | null): Promise<void> {
    this.courante.set(commande);
    this.detail.set(null);
    if (!commande) return;
    try {
      this.detail.set(await this.api.get<DetailCommande>(`/api/admin/commandes/${commande.numero}`));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  protected async confirmer(): Promise<void> {
    const c = this.courante();
    if (!c) return;
    await this.traiter(c, () => this.api.post(`/api/admin/commandes/${c.numero}/confirmer`), `Commande ${c.numero} confirmée.`);
  }

  protected ouvrirAnnulation(): void {
    this.motif = '';
    this.precision = '';
    this.annulationOuverte.set(true);
  }

  protected fermerAnnulation(): void {
    this.annulationOuverte.set(false);
  }

  protected async annuler(): Promise<void> {
    const c = this.courante();
    if (!c || !this.motif) return;
    const corps = { motif: this.motif, precision: this.precision.trim() || null };
    this.annulationOuverte.set(false);
    await this.traiter(c, () => this.api.post(`/api/admin/commandes/${c.numero}/annuler`, corps), `Commande ${c.numero} annulée.`);
  }

  /** Une seule action à la fois ; ensuite la commande suivante s'affiche sans quitter l'écran. */
  private async traiter(c: ResumeCommande, action: () => Promise<unknown>, succes: string): Promise<void> {
    if (this.envoi()) return;
    this.envoi.set(true);
    this.erreur.set(null);
    this.info.set(null);
    try {
      await action();
      this.info.set(succes);
    } catch (e) {
      const lue = lireErreur(e);
      // 409 : un collègue l'a déjà traitée, on passe simplement à la suivante
      if (lue.statut !== 409) {
        this.erreur.set(lue.message);
        this.envoi.set(false);
        return;
      }
      this.info.set(lue.message);
    }
    this.file.update((f) => f.filter((x) => x.numero !== c.numero));
    this.etag = null;
    try {
      const suivante = await this.api.get<ResumeCommande | null>(`/api/admin/commandes/a-confirmer/suivante`, { apres: c.numero });
      await this.afficher(suivante);
      if (this.navigateur) window.scrollTo({ top: 0 });
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.envoi.set(false);
    }
  }
}
