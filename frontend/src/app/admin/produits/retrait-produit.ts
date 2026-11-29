import { ChangeDetectionStrategy, Component, OnInit, inject, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';
import { ApercuRetrait, ProduitDetail, Remplacant } from './modeles-produit';

/**
 * Retrait d'un produit du catalogue, avec le choix (facultatif) du produit qui le remplace. Chaque choix est contrôlé et
 * décrit par le serveur avant la confirmation : réponse HTTP de l'ancienne adresse (301 ou 410), adresse cible, anciennes
 * adresses concernées. Un remplaçant refusé (le produit lui-même, une boucle de redirections, un produit non publié) bloque
 * la confirmation et affiche la raison. La recherche se lance par le bouton ou la touche Entrée : un appel par demande.
 */
@Component({
  selector: 'bi-retrait-produit',
  imports: [FormsModule, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .modale { position: fixed; inset: 0; z-index: var(--z-modale, 100); display: grid; place-items: center; padding: var(--espace-4); background: rgb(0 0 0 / 0.5); }
    .modale__boite { width: min(36rem, 100%); max-height: 90dvh; overflow: auto; }
    .recherche { display: flex; gap: var(--espace-2); align-items: stretch; }
    .recherche input { flex: 1; min-width: 0; }
    .resultats { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: var(--espace-1); }
    .choix { display: flex; gap: var(--espace-3); align-items: center; width: 100%; min-height: 2.75rem; padding: var(--espace-2); text-align: start; background: var(--couleur-surface); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); color: inherit; font: inherit; cursor: pointer; }
    .choix[aria-pressed='true'] { border-color: var(--couleur-accent); background: var(--couleur-accent-leger); }
    .choix img, .vide-image { width: 3rem; height: 3rem; flex: none; object-fit: contain; background: var(--couleur-fond); border-radius: var(--rayon-sm); }
    .choix__texte { display: flex; flex-direction: column; min-width: 0; }
    .choix__nom { font-weight: 600; overflow-wrap: anywhere; }
    .choix__meta { color: var(--couleur-texte-secondaire); font-size: var(--taille-petite, 0.875rem); }
    .apercu { border-inline-start: 4px solid var(--couleur-info); padding: var(--espace-2) var(--espace-3); background: var(--couleur-fond); }
    .apercu--301 { border-color: var(--couleur-succes); }
    .apercu--410 { border-color: var(--couleur-accent); }
    .apercu__statut { font-family: var(--police-mono); font-weight: 700; }
    .adresse { font-family: var(--police-mono); overflow-wrap: anywhere; }
  `,
  template: `
    <div class="modale" role="dialog" aria-modal="true" aria-labelledby="titre-retrait">
      <div class="adm-carte adm-formulaire modale__boite">
        <h2 id="titre-retrait">Retirer « {{ nom() }} » du catalogue ?</h2>
        <p>Le produit n'est plus vendu et disparaît du site. Les commandes passées restent intactes. Vous pouvez indiquer
          le produit qui le remplace : ses anciennes adresses y redirigeront définitivement (301), ce qui conserve le
          référencement Google.</p>

        <form class="recherche" role="search" (ngSubmit)="chercher()">
          <input class="adm-saisie" type="search" name="rechercheRemplacant" inputmode="search" autocomplete="off"
                 aria-label="Rechercher le produit remplaçant (nom, adresse ou SKU)"
                 placeholder="Remplaçant : nom, adresse ou SKU" [(ngModel)]="saisie" />
          <button biBouton type="submit" variante="secondaire" [chargement]="recherche()">Chercher</button>
        </form>

        @if (resultats(); as liste) {
          @if (liste.length === 0) {
            <p class="adm-info" role="status">Aucun produit publié ne correspond. Seuls les produits en vente peuvent remplacer un produit retiré.</p>
          } @else {
            <ul class="resultats" aria-label="Produits remplaçants possibles">
              @for (r of liste; track r.id) {
                <li>
                  <button type="button" class="choix" [attr.aria-pressed]="choisi()?.id === r.id" (click)="choisir(r)">
                    @if (r.vignette) { <img [src]="r.vignette" alt="" width="48" height="48" loading="lazy" /> } @else { <span class="vide-image"></span> }
                    <span class="choix__texte">
                      <span class="choix__nom">{{ r.nom }}</span>
                      <span class="choix__meta">{{ r.marque }}@if (r.prixMinimum !== null) { · dès {{ r.prixMinimum | prixFcfa }} }</span>
                    </span>
                  </button>
                </li>
              }
            </ul>
          }
        }

        @if (choisi(); as c) {
          <p class="adm-info">Remplaçant choisi : <strong>{{ c.nom }}</strong>
            <button biBouton type="button" variante="fantome" (click)="choisir(null)">Ne pas en choisir</button></p>
        }

        <div aria-live="polite">
          @if (apercu(); as a) {
            <div class="apercu" [class.apercu--301]="a.statutHttp === 301" [class.apercu--410]="a.statutHttp === 410">
              <p><span class="apercu__statut">{{ a.statutHttp }}</span> —
                <span class="adresse">{{ a.ancienneAdresse }}</span>
                @if (a.adresseCible) { → <span class="adresse">{{ a.adresseCible }}</span> }</p>
              <p>{{ a.explication }}</p>
            </div>
          }
          @if (erreurApercu(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
        </div>
        @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }

        <div class="adm-actions">
          <button biBouton type="button" variante="principal" [chargement]="envoi()" [disabled]="!apercu() || chargementApercu()" (click)="confirmer()">
            Confirmer le retrait
          </button>
          <button biBouton type="button" variante="fantome" (click)="annule.emit()">Annuler</button>
        </div>
      </div>
    </div>
  `,
})
export class RetraitProduit implements OnInit {
  private readonly api = inject(ApiAdminService);

  readonly produitId = input.required<number>();
  readonly nom = input.required<string>();
  /** Le produit est retiré (réponse du serveur). */
  readonly retire = output<ProduitDetail>();
  readonly annule = output<void>();

  protected saisie = '';
  protected readonly resultats = signal<Remplacant[] | null>(null);
  protected readonly choisi = signal<Remplacant | null>(null);
  protected readonly apercu = signal<ApercuRetrait | null>(null);
  protected readonly erreurApercu = signal<string | null>(null);
  protected readonly erreur = signal<string | null>(null);
  protected readonly recherche = signal(false);
  protected readonly chargementApercu = signal(false);
  protected readonly envoi = signal(false);
  /** Numéro de la dernière demande d'aperçu : une réponse tardive d'un ancien choix est ignorée. */
  private demande = 0;

  ngOnInit(): void {
    // Sans remplaçant d'abord : la personne voit tout de suite ce que « retirer seul » donne (410)
    void this.chargerApercu(null);
  }

  protected async chercher(): Promise<void> {
    const texte = this.saisie.trim();
    if (texte.length < 2 || this.recherche()) {
      this.resultats.set(null);
      return;
    }
    this.recherche.set(true);
    this.erreur.set(null);
    try {
      this.resultats.set(await this.api.get<Remplacant[]>(`/api/admin/produits/${this.produitId()}/remplacants`, { q: texte }));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.recherche.set(false);
    }
  }

  protected async choisir(remplacant: Remplacant | null): Promise<void> {
    this.choisi.set(remplacant);
    await this.chargerApercu(remplacant?.id ?? null);
  }

  private async chargerApercu(remplacantId: number | null): Promise<void> {
    const numero = ++this.demande;
    this.chargementApercu.set(true);
    this.erreurApercu.set(null);
    this.apercu.set(null);
    try {
      const params: Record<string, string> = remplacantId === null ? {} : { remplacantId: String(remplacantId) };
      const reponse = await this.api.get<ApercuRetrait>(`/api/admin/produits/${this.produitId()}/retrait/apercu`, params);
      if (numero === this.demande) this.apercu.set(reponse);
    } catch (e) {
      // Remplaçant refusé (boucle, non publié…) : la raison s'affiche, la confirmation reste bloquée
      if (numero === this.demande) this.erreurApercu.set(lireErreur(e).message);
    } finally {
      if (numero === this.demande) this.chargementApercu.set(false);
    }
  }

  protected async confirmer(): Promise<void> {
    if (!this.apercu() || this.envoi()) return;
    this.envoi.set(true);
    this.erreur.set(null);
    try {
      const detail = await this.api.post<ProduitDetail>(`/api/admin/produits/${this.produitId()}/retirer`, {
        remplacantId: this.choisi()?.id ?? null,
      });
      this.retire.emit(detail);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.envoi.set(false);
    }
  }
}
