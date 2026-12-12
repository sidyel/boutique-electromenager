import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';

interface Reglages {
  acompteActif: boolean;
  echelonneActif: boolean;
  creditPrevu: boolean;
  acomptePourcent: number;
  acompteObligatoireDes: number;
  echelonneDes: number;
  echeancesMax: number;
  intervalleJours: number;
  delaiMaxJours: number;
  joursDeGrace: number;
  rappelJoursAvant: number;
  fraisDossier: number;
  version: number;
}

interface Retard {
  numero: string;
  client: string;
  telephone: string;
  mode: string;
  total: number;
  verse: number;
  resteDu: number;
  rang: number;
  montant: number;
  dateEcheance: string;
  joursDeRetard: number;
}

interface Remboursement {
  id: number;
  numero: string;
  client: string;
  telephone: string;
  verse: number;
  fraisRetenus: number;
  aRembourser: number;
  statut: 'A_FAIRE' | 'FAIT';
  motif: string;
  decidePar: string;
  reference: string | null;
}

interface Element {
  id: number;
  nom: string;
  autorise: boolean;
}

interface Eligibilite {
  categories: Element[];
  produitsExclus: Element[];
}

/** Paiement en plusieurs fois : réglages, retards à traiter, remboursements à faire, produits et catégories admis. */
@Component({
  selector: 'bi-echeancier-admin',
  imports: [FormsModule, DatePipe, RouterLink, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrls: ['../admin.scss'],
  template: `
    <h1>Paiement en plusieurs fois</h1>
    @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
    @if (message(); as m) { <p class="adm-succes" role="status">{{ m }}</p> }

    <section class="adm-carte" aria-labelledby="titre-retards">
      <h2 id="titre-retards">Retards à traiter</h2>
      @for (r of retards(); track r.numero) {
        <p class="meta">
          <a [routerLink]="['/admin/commandes', r.numero]">{{ r.numero }}</a> · {{ r.client }} ·
          <a [href]="'tel:' + r.telephone">{{ r.telephone }}</a> · versé {{ r.verse | prixFcfa }} sur {{ r.total | prixFcfa }} ·
          {{ r.montant | prixFcfa }} dû depuis {{ r.dateEcheance | date: 'dd/MM/yyyy' }} ({{ r.joursDeRetard }} j)
        </p>
      } @empty { <p class="meta">Aucun retard.</p> }
      <p class="meta">Ouvrir la commande pour prolonger l’échéance ou annuler et rembourser (code TOTP demandé).</p>
    </section>

    <section class="adm-carte" aria-labelledby="titre-remb">
      <h2 id="titre-remb">Remboursements à faire</h2>
      @for (r of remboursements(); track r.id) {
        <form class="adm-formulaire" (ngSubmit)="rembourse(r)">
          <p class="meta"><a [routerLink]="['/admin/commandes', r.numero]">{{ r.numero }}</a> · {{ r.client }} ·
            <a [href]="'tel:' + r.telephone">{{ r.telephone }}</a> · versé {{ r.verse | prixFcfa }}, frais retenus
            {{ r.fraisRetenus | prixFcfa }}, <strong>à rendre {{ r.aRembourser | prixFcfa }}</strong> · décidé par {{ r.decidePar }}
            ({{ r.motif }})</p>
          @if (r.statut === 'A_FAIRE') {
            <div class="grille">
              <label class="adm-etiquette">Référence du remboursement
                <input class="adm-saisie" [name]="'ref' + r.id" maxlength="100" required autocomplete="off"
                  [ngModel]="references[r.id] ?? ''" (ngModelChange)="references[r.id] = $event" />
              </label>
            </div>
            <div class="adm-actions"><button biBouton type="submit" variante="contour">Remboursement fait</button></div>
          } @else {
            <p class="meta">Fait · référence {{ r.reference }}</p>
          }
        </form>
      } @empty { <p class="meta">Aucun remboursement.</p> }
    </section>

    @if (reglages(); as r) {
      <form class="adm-carte adm-formulaire" (ngSubmit)="enregistrer()" aria-labelledby="titre-reglages">
        <h2 id="titre-reglages">Réglages</h2>
        <label class="adm-case"><input type="checkbox" name="acompteActif" [(ngModel)]="r.acompteActif" /><span>Proposer « acompte puis solde à la livraison »</span></label>
        <label class="adm-case"><input type="checkbox" name="echelonneActif" [(ngModel)]="r.echelonneActif" /><span>Proposer le paiement échelonné (2 à 4 fois)</span></label>
        <label class="adm-case"><input type="checkbox" name="creditPrevu" [(ngModel)]="r.creditPrevu" /><span>Annoncer « payer après la livraison » (bientôt disponible, sans effet)</span></label>
        <div class="grille">
          <label class="adm-etiquette">Acompte (% du total)<input class="adm-saisie" type="number" name="p" min="1" max="99" [(ngModel)]="r.acomptePourcent" /></label>
          <label class="adm-etiquette">Acompte obligatoire dès (FCFA)<input class="adm-saisie" type="number" name="o" min="1" [(ngModel)]="r.acompteObligatoireDes" /></label>
          <label class="adm-etiquette">Échelonné dès (FCFA)<input class="adm-saisie" type="number" name="e" min="1" [(ngModel)]="r.echelonneDes" /></label>
          <label class="adm-etiquette">Versements au plus<input class="adm-saisie" type="number" name="m" min="2" max="4" [(ngModel)]="r.echeancesMax" /></label>
          <label class="adm-etiquette">Jours entre versements<input class="adm-saisie" type="number" name="i" min="1" max="60" [(ngModel)]="r.intervalleJours" /></label>
          <label class="adm-etiquette">Durée maximale (jours)<input class="adm-saisie" type="number" name="d" min="1" max="180" [(ngModel)]="r.delaiMaxJours" /></label>
          <label class="adm-etiquette">Jours de grâce<input class="adm-saisie" type="number" name="g" min="0" max="30" [(ngModel)]="r.joursDeGrace" /></label>
          <label class="adm-etiquette">Rappel (jours avant)<input class="adm-saisie" type="number" name="r" min="0" max="15" [(ngModel)]="r.rappelJoursAvant" /></label>
          <label class="adm-etiquette">Frais de dossier (FCFA)<input class="adm-saisie" type="number" name="f" min="0" [(ngModel)]="r.fraisDossier" /></label>
        </div>
        <p class="meta">Frais de dossier : 0 par défaut ; s’ils existent, ils sont annoncés au client avant le paiement.
          À faire valider par l’avocat avant toute valeur non nulle.</p>
        <div class="adm-actions"><button biBouton type="submit">Enregistrer</button></div>
      </form>
    }

    @if (eligibilite(); as e) {
      <section class="adm-carte" aria-labelledby="titre-elig">
        <h2 id="titre-elig">Catégories admises</h2>
        <p class="meta">Un panier n’a accès aux versements que si tous ses articles les admettent.</p>
        @for (c of e.categories; track c.id) {
          <label class="adm-case"><input type="checkbox" [ngModel]="c.autorise" (ngModelChange)="basculer('categories', c, $event)" [name]="'c' + c.id" /><span>{{ c.nom }}</span></label>
        }
        @if (e.produitsExclus.length) {
          <h3>Produits exclus</h3>
          @for (p of e.produitsExclus; track p.id) {
            <label class="adm-case"><input type="checkbox" [ngModel]="p.autorise" (ngModelChange)="basculer('produits', p, $event)" [name]="'p' + p.id" /><span>{{ p.nom }}</span></label>
          }
        }
      </section>
    }
  `,
})
export class EcheancierAdmin implements OnInit {
  private readonly api = inject(ApiAdminService);

  protected readonly reglages = signal<Reglages | null>(null);
  protected readonly retards = signal<Retard[]>([]);
  protected readonly remboursements = signal<Remboursement[]>([]);
  protected readonly eligibilite = signal<Eligibilite | null>(null);
  protected readonly erreur = signal<string | null>(null);
  protected readonly message = signal<string | null>(null);
  protected references: Record<number, string> = {};

  ngOnInit(): void {
    void this.charger();
  }

  private async charger(): Promise<void> {
    try {
      const [reglages, retards, remboursements, eligibilite] = await Promise.all([
        this.api.get<Reglages>('/api/admin/reglages-echeancier'),
        this.api.get<Retard[]>('/api/admin/echeancier/retards'),
        this.api.get<Remboursement[]>('/api/admin/echeancier/remboursements'),
        this.api.get<Eligibilite>('/api/admin/echeancier/eligibilite'),
      ]);
      this.reglages.set(reglages);
      this.retards.set(retards);
      this.remboursements.set(remboursements);
      this.eligibilite.set(eligibilite);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  protected async enregistrer(): Promise<void> {
    this.erreur.set(null);
    this.message.set(null);
    try {
      this.reglages.set(await this.api.put<Reglages>('/api/admin/reglages-echeancier', this.reglages()));
      this.message.set('Réglages enregistrés.');
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  protected async rembourse(r: Remboursement): Promise<void> {
    this.erreur.set(null);
    try {
      await this.api.post(`/api/admin/echeancier/remboursements/${r.id}/fait`, { reference: (this.references[r.id] ?? '').trim() });
      this.remboursements.set(await this.api.get<Remboursement[]>('/api/admin/echeancier/remboursements'));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  protected async basculer(type: 'categories' | 'produits', element: Element, autorise: boolean): Promise<void> {
    this.erreur.set(null);
    try {
      this.eligibilite.set(
        await this.api.put<Eligibilite>(`/api/admin/echeancier/eligibilite/${type}/${element.id}`, { autorise }),
      );
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }
}
