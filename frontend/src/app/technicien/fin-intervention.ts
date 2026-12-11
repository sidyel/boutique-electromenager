import { ChangeDetectionStrategy, Component, OnInit, computed, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { Bouton } from '../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../partage/pipes/prix-fcfa.pipe';
import { ActionEnvoyee, Intervention, Marchands, MotifEcart, Moyen, SupplementCatalogue } from './modeles-technicien';

export type FinSaisie = Omit<ActionEnvoyee, 'cle' | 'faiteLe'>;

/**
 * Fin d'intervention : suppléments constatés, argent encaissé, puis validation par le client. Les mêmes règles que le
 * serveur sont vérifiées ici : hors réseau, un refus n'arriverait que bien plus tard.
 */
@Component({
  selector: 'bi-fin-intervention',
  imports: [FormsModule, Bouton, PrixFcfaPipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: './technicien.scss',
  template: `
    <form class="tec-formulaire" (ngSubmit)="valider()" novalidate>
      @if (catalogue().length) {
        <h2 class="tec-sous-titre">Suppléments constatés sur place</h2>
        @if (intervention().surDevis) {
          <p>N’ajoutez que ce qui dépasse le devis : le reste est déjà compté.</p>
        }
        <p class="tec-secondaire">Laissez vide si rien n'a été ajouté.</p>
        @for (s of catalogue(); track s.id) {
          <label class="tec-quantite">
            <span>{{ s.nom }}<br /><span class="tec-secondaire">{{ s.prix | prixFcfa }} / {{ s.unite }}</span></span>
            <input class="tec-saisie" type="number" inputmode="numeric" min="0" max="999" [name]="'q' + s.id"
              [ngModel]="quantites()[s.id] ?? null" (ngModelChange)="changerQuantite(s.id, $event)" />
          </label>
        }
        @if (totalSupplements() > 0) {
          <p><strong>Total des suppléments : {{ totalSupplements() | prixFcfa }}</strong></p>
        }
      }

      @if (intervention().aEncaisser > 0 || totalSupplements() > 0) {
        <h2 class="tec-sous-titre">Argent encaissé</h2>
        @if (intervention().aEncaisser > 0) {
          <label class="tec-etiquette">Pour la commande (à encaisser : {{ intervention().aEncaisser | prixFcfa }})
            <input class="tec-saisie" type="number" inputmode="numeric" min="0" name="montantCommande"
              [ngModel]="montantCommande()" (ngModelChange)="montantCommande.set($event)" />
          </label>
        }
        @if (totalSupplements() > 0) {
          <label class="tec-etiquette">Pour les suppléments
            <input class="tec-saisie" type="number" inputmode="numeric" min="0" name="montantSupplements"
              [ngModel]="montantSupplements() ?? totalSupplements()" (ngModelChange)="montantSupplements.set($event)" />
          </label>
        }
        <label class="tec-etiquette">Moyen de paiement
          <select class="tec-saisie" name="moyen" [(ngModel)]="moyen">
            <option value="ESPECES">Espèces</option>
            @if (marchands().wave) { <option value="WAVE_LIVREUR">Wave</option> }
            @if (marchands().orangeMoney) { <option value="ORANGE_MONEY_LIVREUR">Orange Money</option> }
          </select>
        </label>
        @if (numeroMarchand(); as numero) {
          <p class="tec-bandeau" role="status">Le client paie sur le numéro de la boutique : <strong>{{ numero }}</strong>.
            Jamais sur votre numéro ni sur un autre.</p>
        }
        @if (manque()) {
          <label class="tec-etiquette">Il manque de l'argent : pourquoi ?
            <select class="tec-saisie" name="motifEcart" [(ngModel)]="motifEcart">
              <option [ngValue]="null">Choisir…</option>
              <option value="MONNAIE_MANQUANTE">Monnaie manquante</option>
              <option value="ARTICLE_CONTESTE">Article contesté</option>
              <option value="REMISE_ACCORDEE">Remise accordée</option>
              <option value="AUTRE">Autre</option>
            </select>
          </label>
          <label class="tec-etiquette">Précision
            <input class="tec-saisie" name="motifEcartPrecision" maxlength="300" [(ngModel)]="motifEcartPrecision" />
          </label>
        }
      }

      <h2 class="tec-sous-titre">Validation par le client</h2>
      <p class="tec-secondaire">Tendez le téléphone au client.</p>
      <label class="tec-etiquette">Nom du client
        <input class="tec-saisie" name="signataire" autocomplete="off" maxlength="120" [(ngModel)]="signataire" />
      </label>
      <label class="tec-case">
        <input type="checkbox" name="atteste" [(ngModel)]="atteste" />
        <span>J'atteste que l'installation a été faite et fonctionne.</span>
      </label>

      @if (erreur()) { <p class="tec-bandeau tec-bandeau--erreur" role="alert">{{ erreur() }}</p> }
      <div class="tec-actions">
        <button biBouton type="button" variante="contour" (click)="annule.emit()">Retour</button>
        <button biBouton type="submit">Terminé</button>
      </div>
    </form>
  `,
})
export class FinIntervention implements OnInit {
  readonly intervention = input.required<Intervention>();
  readonly catalogue = input.required<SupplementCatalogue[]>();
  readonly marchands = input.required<Marchands>();
  readonly termine = output<FinSaisie>();
  readonly annule = output<void>();

  protected readonly quantites = signal<Record<number, number>>({});
  protected readonly montantCommande = signal<number | null>(null);
  /** Null tant que le technicien n'a rien changé : le total des suppléments est proposé. */
  protected readonly montantSupplements = signal<number | null>(null);
  protected readonly erreur = signal<string | null>(null);
  protected readonly totalSupplements = computed(() =>
    this.catalogue().reduce((total, s) => total + s.prix * (this.quantites()[s.id] ?? 0), 0),
  );

  protected moyen: Moyen = 'ESPECES';
  protected motifEcart: MotifEcart | null = null;
  protected motifEcartPrecision = '';
  protected signataire = '';
  protected atteste = false;

  protected numeroMarchand(): string | null {
    if (this.moyen === 'WAVE_LIVREUR') return this.marchands().wave;
    return this.moyen === 'ORANGE_MONEY_LIVREUR' ? this.marchands().orangeMoney : null;
  }

  ngOnInit(): void {
    this.montantCommande.set(this.intervention().aEncaisser);
  }

  protected changerQuantite(id: number, valeur: number | null): void {
    this.quantites.update((q) => ({ ...q, [id]: Math.max(0, Math.min(999, Math.floor(valeur ?? 0))) }));
    this.montantSupplements.set(null);
  }

  private recuCommande(): number {
    return this.intervention().aEncaisser > 0 ? (this.montantCommande() ?? 0) : 0;
  }

  private recuSupplements(): number {
    return this.totalSupplements() > 0 ? (this.montantSupplements() ?? this.totalSupplements()) : 0;
  }

  protected manque(): boolean {
    return this.recuCommande() < this.intervention().aEncaisser || this.recuSupplements() < this.totalSupplements();
  }

  protected valider(): void {
    const probleme = this.verifier();
    this.erreur.set(probleme);
    if (probleme) return;
    const supplements = Object.entries(this.quantites())
      .filter(([, quantite]) => quantite > 0)
      .map(([id, quantite]) => ({ supplementId: Number(id), quantite }));
    const encaisse = this.recuCommande() + this.recuSupplements() > 0;
    this.termine.emit({
      type: 'TERMINER',
      signataire: this.signataire.trim(),
      atteste: true,
      supplements,
      montantCommande: this.recuCommande(),
      montantSupplements: this.recuSupplements(),
      // le serveur exige un moyen dès qu'une somme était due, même s'il n'a rien reçu
      moyen: encaisse || this.intervention().aEncaisser > 0 ? this.moyen : undefined,
      motifEcart: this.manque() ? (this.motifEcart ?? undefined) : undefined,
      motifEcartPrecision: this.manque() ? this.motifEcartPrecision.trim() || undefined : undefined,
    });
  }

  private verifier(): string | null {
    if (this.recuCommande() < 0 || this.recuSupplements() < 0) return 'Un montant ne peut pas être négatif.';
    if (this.recuCommande() > this.intervention().aEncaisser) return 'Le montant dépasse ce qui est dû pour la commande.';
    if (this.recuSupplements() > this.totalSupplements()) return 'Le montant dépasse le total des suppléments.';
    if (this.manque() && !this.motifEcart) return 'Indiquez pourquoi il manque de l’argent.';
    if (this.manque() && this.motifEcart === 'AUTRE' && !this.motifEcartPrecision.trim()) return 'Précisez le motif.';
    if (!this.signataire.trim()) return 'Le client doit saisir son nom.';
    if (!this.atteste) return 'Le client doit cocher l’attestation.';
    return null;
  }
}
