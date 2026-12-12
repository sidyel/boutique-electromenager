import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';

import { reduirePhoto } from '../../../admin/noyau/reduire-photo';
import { lireErreur } from '../../../noyau/auth/erreurs-api';
import { CommandeSavEligible, CouvertureSav, LIBELLES_OBJET, ObjetSav } from '../../../noyau/sav/modeles-sav';
import { SavService } from '../../../noyau/sav/sav.service';
import { SeoService } from '../../../noyau/seo/seo.service';
import { Bouton } from '../../../partage/composants/bouton/bouton';

const PHOTOS_MAX = 10;

/** Nouvelle demande : commande, appareil, objet ; la garantie s'affiche avant l'envoi ; photos envoyées en direct. */
@Component({
  selector: 'bi-nouvelle-demande-sav',
  imports: [FormsModule, RouterLink, Bouton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../espace.scss',
  template: `
    <a class="espace__retour" routerLink="/compte/sav">← Mes demandes</a>
    <h1 class="espace__titre">Nouvelle demande d’après-vente</h1>

    @if (chargee() && commandes().length === 0) {
      <p class="espace__aide">
        Le service après-vente s’ouvre une fois la commande livrée. Pour toute urgence, appelez-nous ou écrivez-nous sur WhatsApp
        en rappelant votre numéro de commande.
      </p>
    }
    @if (erreur()) {
      <p class="auth__erreur" role="alert">{{ erreur() }}</p>
    }
    @if (commandes().length) {
      <form class="auth__formulaire" (ngSubmit)="envoyer()" #f="ngForm">
        <label class="champ__etiquette">Commande
          <select class="champ__saisie" name="commande" [ngModel]="numero()" (ngModelChange)="choisirCommande($event)" required>
            <option value="">Choisir…</option>
            @for (c of commandes(); track c.numero) { <option [value]="c.numero">{{ c.numero }}</option> }
          </select>
        </label>
        @if (commande(); as c) {
          <label class="champ__etiquette">Ce qui ne va pas
            <select class="champ__saisie" name="objet" [ngModel]="objet()" (ngModelChange)="choisirObjet($event)">
              @for (o of listeObjets; track o) { <option [value]="o">{{ objets[o] }}</option> }
            </select>
          </label>
          <label class="champ__etiquette">Appareil concerné
            <select class="champ__saisie" name="ligne" [ngModel]="ligneId()" (ngModelChange)="choisirLigne($event)" required>
              <option [ngValue]="null">Choisir…</option>
              @for (a of c.appareils; track a.ligneId) { <option [ngValue]="a.ligneId">{{ a.nom }}@if (a.variante) { — {{ a.variante }} }</option> }
            </select>
          </label>
        }
        @if (couverture(); as v) {
          <p class="couverture" [class.couverture--ok]="v.couverte" role="status">
            <strong>{{ v.couverte ? 'Couvert par la garantie' : 'Intervention payante' }}</strong><br />
            {{ v.message }}
          </p>
        }
        <label class="champ__etiquette">Décrivez le problème
          <textarea class="champ__saisie" name="description" rows="5" maxlength="4000" minlength="10" required
            [(ngModel)]="description" autocomplete="off"></textarea>
        </label>
        <label class="champ__etiquette">Photos (facultatif, {{ PHOTOS_MAX }} au plus)
          <input class="champ__saisie" type="file" accept="image/jpeg,image/png,image/webp,image/heic" multiple
            [disabled]="enEnvoi() || cles().length >= PHOTOS_MAX" (change)="ajouterPhotos($event)" />
        </label>
        @if (cles().length) { <p class="espace__aide">{{ cles().length }} photo(s) prête(s).</p> }
        <button biBouton type="submit" [chargement]="enEnvoi()" [disabled]="!pret()">Envoyer la demande</button>
      </form>
    }
  `,
  styles: `
    .couverture { border: 1px solid var(--couleur-bordure); border-left: 4px solid var(--couleur-accent); padding: var(--espace-3); margin: 0; }
    .couverture--ok { border-left-color: var(--couleur-succes); }
  `,
})
export class NouvelleDemandeSav implements OnInit {
  private readonly service = inject(SavService);
  private readonly routeur = inject(Router);

  protected readonly PHOTOS_MAX = PHOTOS_MAX;
  protected readonly objets = LIBELLES_OBJET;
  protected readonly listeObjets = Object.keys(LIBELLES_OBJET) as ObjetSav[];
  protected readonly commandes = signal<CommandeSavEligible[]>([]);
  protected readonly chargee = signal(false);
  protected readonly erreur = signal<string | null>(null);
  protected readonly numero = signal('');
  protected readonly objet = signal<ObjetSav>('APPAREIL');
  protected readonly ligneId = signal<number | null>(null);
  protected readonly couverture = signal<CouvertureSav | null>(null);
  protected readonly cles = signal<string[]>([]);
  protected readonly enEnvoi = signal(false);
  protected description = '';

  constructor() {
    inject(SeoService).definirPage({ titre: 'Nouvelle demande d’après-vente', indexable: false });
  }

  protected commande(): CommandeSavEligible | undefined {
    return this.commandes().find((c) => c.numero === this.numero());
  }

  protected pret(): boolean {
    return !!this.numero() && !!this.ligneId() && this.description.trim().length >= 10 && !this.enEnvoi();
  }

  async ngOnInit(): Promise<void> {
    try {
      this.commandes.set(await this.service.commandes());
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.chargee.set(true);
    }
  }

  protected choisirCommande(numero: string): void {
    this.numero.set(numero);
    this.ligneId.set(null);
    this.couverture.set(null);
    const appareils = this.commande()?.appareils ?? [];
    if (appareils.length === 1) this.choisirLigne(appareils[0].ligneId);
  }

  protected choisirObjet(objet: ObjetSav): void {
    this.objet.set(objet);
    void this.actualiserCouverture();
  }

  protected choisirLigne(ligne: number | null): void {
    this.ligneId.set(ligne);
    void this.actualiserCouverture();
  }

  private async actualiserCouverture(): Promise<void> {
    this.couverture.set(null);
    if (!this.numero() || !this.ligneId()) return;
    try {
      this.couverture.set(await this.service.couverture(this.numero(), this.ligneId(), this.objet()));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  protected async ajouterPhotos(evenement: Event): Promise<void> {
    const champ = evenement.target as HTMLInputElement;
    const fichiers = Array.from(champ.files ?? []).slice(0, PHOTOS_MAX - this.cles().length);
    this.enEnvoi.set(true);
    this.erreur.set(null);
    try {
      for (const fichier of fichiers) {
        const cle = await this.service.envoyerPhoto(await reduirePhoto(fichier));
        this.cles.update((l) => [...l, cle]);
      }
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      champ.value = '';
      this.enEnvoi.set(false);
    }
  }

  protected async envoyer(): Promise<void> {
    if (!this.pret()) return;
    this.enEnvoi.set(true);
    this.erreur.set(null);
    try {
      const d = await this.service.creer({
        commande: this.numero(), ligneId: this.ligneId(), objet: this.objet(), description: this.description.trim(), photos: this.cles(),
      });
      await this.routeur.navigate(['/compte/sav', d.id]);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.enEnvoi.set(false);
    }
  }
}
