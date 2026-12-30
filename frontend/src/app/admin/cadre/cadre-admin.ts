import { ChangeDetectionStrategy, Component, DOCUMENT, OnInit, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { SessionService } from '../../noyau/auth/session.service';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { ApiAdminService, Moi } from '../noyau/api-admin.service';
import { documentOuvertHorsAdmin } from '../noyau/document-admin';

/**
 * Cadre de l'administration : navigation selon le rôle, avertissements permanents (un seul super-administrateur,
 * codes de secours presque épuisés) et fenêtre de réauthentification (code TOTP) pour les actions sensibles.
 */
@Component({
  selector: 'bi-cadre-admin',
  imports: [RouterOutlet, RouterLink, RouterLinkActive, FormsModule, Bouton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .cadre__barre { background: var(--couleur-sombre); color: var(--couleur-surface); }
    .cadre__nav { display: flex; flex-wrap: nowrap; gap: var(--espace-1); align-items: center; padding-block: var(--espace-1); overflow-x: auto; scrollbar-width: none; }
    .cadre__nav > * { flex: none; white-space: nowrap; }
    .cadre__resume { min-height: 2.75rem; display: flex; align-items: center; cursor: pointer; font-weight: 600; }
    .cadre__lien { display: inline-flex; align-items: center; min-height: 2.75rem; padding-inline: var(--espace-3); color: inherit; text-decoration: none; border-radius: var(--rayon-sm); }
    .cadre__lien.actif { background: var(--couleur-accent); }
    .cadre__espace { flex: 1; }
    /* Dès la tablette, le menu passe sur plusieurs lignes : aucun lien caché derrière un défilement horizontal */
    @media (min-width: 48rem) { .cadre__nav { flex-wrap: wrap; overflow-x: visible; } }
    .cadre__sortie { color: inherit; border-color: currentColor; }
    .cadre__alertes { padding-block: var(--espace-1) 0; }
    .cadre__alertes .adm-alerte { margin-block: var(--espace-2); }
    .cadre__essais { font-weight: 700; }
    .cadre__fenetre { position: fixed; inset: 0; z-index: var(--z-modale, 100); display: grid; place-items: center; padding: var(--espace-4); background: rgb(0 0 0 / 0.5); }
    .cadre__boite { width: min(24rem, 100%); }
    @media print { .cadre__barre, .cadre__alertes { display: none; } }
  `,
  template: `
    <header class="cadre__barre">
      <nav class="conteneur cadre__nav" aria-label="Administration">
        <a class="cadre__lien" routerLink="/admin" routerLinkActive="actif" [routerLinkActiveOptions]="{ exact: true }">Tableau de bord</a>
        <a class="cadre__lien" routerLink="/admin/commandes/a-confirmer" routerLinkActive="actif">À confirmer</a>
        <a class="cadre__lien" routerLink="/admin/commandes" routerLinkActive="actif" [routerLinkActiveOptions]="{ exact: true }">Commandes</a>
        <a class="cadre__lien" routerLink="/admin/commandes/a-acheter" routerLinkActive="actif">À acheter</a>
        @if (gestionCatalogue()) {
          <a class="cadre__lien" routerLink="/admin/produits" routerLinkActive="actif">Produits</a>
          <a class="cadre__lien" routerLink="/admin/stock" routerLinkActive="actif">Stock</a>
        }
        @if (relationClient()) {
          <a class="cadre__lien" routerLink="/admin/rendez-vous" routerLinkActive="actif">Rendez-vous</a>
          <a class="cadre__lien" routerLink="/admin/planning" routerLinkActive="actif">Planning</a>
          <a class="cadre__lien" routerLink="/admin/clients" routerLinkActive="actif">Clients</a>
          <a class="cadre__lien" routerLink="/admin/avis" routerLinkActive="actif">Avis</a>
          <a class="cadre__lien" routerLink="/admin/sav" routerLinkActive="actif">Après-vente</a>
          <a class="cadre__lien" routerLink="/admin/messages-a-appeler" routerLinkActive="actif">À appeler</a>
          <a class="cadre__lien" routerLink="/admin/devis" routerLinkActive="actif">Devis</a>
          <a class="cadre__lien" routerLink="/admin/echeancier" routerLinkActive="actif">Versements</a>
        }
        @if (administration()) {
          <a class="cadre__lien" routerLink="/admin/categories" routerLinkActive="actif">Catégories</a>
          <a class="cadre__lien" routerLink="/admin/marques" routerLinkActive="actif">Marques</a>
          <a class="cadre__lien" routerLink="/admin/caracteristiques" routerLinkActive="actif">Caractéristiques</a>
          <a class="cadre__lien" routerLink="/admin/packs" routerLinkActive="actif">Packs</a>
          <a class="cadre__lien" routerLink="/admin/installation" routerLinkActive="actif">Installation</a>
          <a class="cadre__lien" routerLink="/admin/disponibilites" routerLinkActive="actif">Capacités</a>
          <a class="cadre__lien" routerLink="/admin/collections" routerLinkActive="actif">Collections</a>
          <a class="cadre__lien" routerLink="/admin/codes-promo" routerLinkActive="actif">Codes promo</a>
          <a class="cadre__lien" routerLink="/admin/bannieres" routerLinkActive="actif">Bannières</a>
          <a class="cadre__lien" routerLink="/admin/pages" routerLinkActive="actif">Pages</a>
          <a class="cadre__lien" routerLink="/admin/articles" routerLinkActive="actif">Articles</a>
          <a class="cadre__lien" routerLink="/admin/conversions" routerLinkActive="actif">Conversions</a>
          <a class="cadre__lien" routerLink="/admin/paiements" routerLinkActive="actif">Remboursements</a>
          <a class="cadre__lien" routerLink="/admin/caisse" routerLinkActive="actif">Caisse techniciens</a>
          <a class="cadre__lien" routerLink="/admin/ecarts" routerLinkActive="actif">Écarts</a>
          <a class="cadre__lien" routerLink="/admin/remises" routerLinkActive="actif">À remettre</a>
          <a class="cadre__lien" routerLink="/admin/factures" routerLinkActive="actif">Factures</a>
          <a class="cadre__lien" routerLink="/admin/parametres" routerLinkActive="actif">Paramètres</a>
        }
        @if (estSuperAdmin()) {
          <a class="cadre__lien" routerLink="/admin/utilisateurs" routerLinkActive="actif">Équipe</a>
          <a class="cadre__lien" routerLink="/admin/journal" routerLinkActive="actif">Journal</a>
        }
        <span class="cadre__espace"></span>
        <a class="cadre__lien" routerLink="/admin/mon-compte" routerLinkActive="actif">Mon compte</a>
        <button biBouton type="button" variante="contour" class="cadre__sortie" (click)="deconnecter()">Se déconnecter</button>
      </nav>
    </header>

    @if (controlesCoupes()) {
      <div class="conteneur cadre__alertes">
        <p class="adm-alerte cadre__essais" role="status">Contrôles de connexion désactivés : essais en local seulement</p>
      </div>
    }

    @if (avertissements().length) {
      <details class="conteneur cadre__alertes">
        <summary class="cadre__resume">{{ avertissements().length }} avertissement(s) de sécurité</summary>
        @for (a of avertissements(); track a.code) {
          <p class="adm-alerte" role="status">{{ a.message }}</p>
        }
      </details>
    }

    <router-outlet />

    @if (api.reauthentificationOuverte()) {
      <div class="cadre__fenetre" role="dialog" aria-modal="true" aria-labelledby="reauth-titre">
        <form class="adm-carte adm-formulaire cadre__boite" (ngSubmit)="valider()">
          <h2 id="reauth-titre" class="adm-titre">Confirmez avec votre code</h2>
          <p>Cette action est sensible. Saisissez le code à 6 chiffres de votre application d'authentification.</p>
          <input class="adm-saisie adm-code" name="code" inputmode="numeric" autocomplete="one-time-code" maxlength="6" required
                 aria-label="Code à 6 chiffres" [(ngModel)]="code" />
          @if (erreur()) { <p class="adm-erreur" role="alert">{{ erreur() }}</p> }
          <div class="adm-actions">
            <button biBouton type="submit" [chargement]="envoi()">Confirmer</button>
            <button biBouton type="button" variante="fantome" (click)="annuler()">Annuler</button>
          </div>
        </form>
      </div>
    }
  `,
})
export class CadreAdmin implements OnInit {
  protected readonly api = inject(ApiAdminService);
  private readonly session = inject(SessionService);
  private readonly router = inject(Router);
  private readonly document = inject(DOCUMENT);

  protected readonly moi = signal<Moi | null>(null);
  protected readonly avertissements = computed(() => this.moi()?.avertissements ?? []);
  /** Contrôles de connexion coupés (essais en local) : bandeau sur toutes les pages de l'administration. */
  protected readonly controlesCoupes = computed(() => this.moi()?.controlesConnexionActifs === false);
  protected readonly estSuperAdmin = computed(() => this.session.utilisateur()?.role === 'SUPER_ADMIN');
  protected readonly administration = computed(() => ['ADMIN', 'SUPER_ADMIN'].includes(this.session.utilisateur()?.role ?? ''));
  protected readonly relationClient = computed(() =>
    ['SERVICE_CLIENT', 'ADMIN', 'SUPER_ADMIN'].includes(this.session.utilisateur()?.role ?? ''),
  );
  protected readonly gestionCatalogue = computed(() =>
    ['GESTIONNAIRE_STOCK', 'ADMIN', 'SUPER_ADMIN'].includes(this.session.utilisateur()?.role ?? ''),
  );
  protected readonly erreur = signal<string | null>(null);
  protected readonly envoi = signal(false);
  protected code = '';

  async ngOnInit(): Promise<void> {
    // La session est reprise après le rechargement (cookie), rien n'est à ressaisir
    if (documentOuvertHorsAdmin(this.document.defaultView)) {
      this.document.defaultView?.location.reload();
      return;
    }
    try {
      this.moi.set(await this.api.get<Moi>('/api/admin/moi'));
    } catch {
      // Le cadre reste utilisable ; l'intercepteur gère l'expiration de session
    }
  }

  protected async valider(): Promise<void> {
    if (this.envoi()) return;
    this.envoi.set(true);
    this.erreur.set(null);
    try {
      await this.api.validerCode(this.code.trim());
      this.code = '';
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.envoi.set(false);
    }
  }

  protected annuler(): void {
    this.code = '';
    this.erreur.set(null);
    this.api.annulerCode();
  }

  protected async deconnecter(): Promise<void> {
    await this.session.deconnecter();
    await this.router.navigateByUrl('/admin/connexion');
  }
}
