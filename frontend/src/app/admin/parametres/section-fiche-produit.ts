import { ChangeDetectionStrategy, Component, OnInit, input, output } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { Bouton } from '../../partage/composants/bouton/bouton';
import { DemandeSauvegarde, ParametresSiteAdmin } from './modeles-parametres';

/** Fiche produit : bouton d'achat principal, quantité maximale par ligne, avis, seuil des « Meilleures ventes ». */
@Component({
  selector: 'bi-section-fiche-produit',
  imports: [FormsModule, Bouton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .case { display: flex; align-items: center; gap: var(--espace-2); min-height: 2.75rem; }
    .case input { width: 1.5rem; height: 1.5rem; flex: none; }
    .apercu { margin: 0; padding: var(--espace-3); background: var(--couleur-fond); border-left: 3px solid var(--couleur-accent); }
  `,
  template: `
    <form class="adm-carte adm-formulaire" (ngSubmit)="enregistrer()" aria-labelledby="titre-fiche">
      <h2 id="titre-fiche">Fiche produit</h2>
      <label class="adm-etiquette">Bouton d'achat mis en avant
        <select class="adm-saisie" name="bouton" [(ngModel)]="f.boutonPrincipal">
          <option value="PANIER">Ajouter au panier</option>
          <option value="WHATSAPP">Commander sur WhatsApp</option>
        </select>
      </label>
      <label class="adm-etiquette">Quantité maximale par ligne de panier
        <input class="adm-saisie" name="quantite" type="number" inputmode="numeric" min="1" max="99" required [(ngModel)]="f.quantiteMaxParLigne" />
        <small>Valeur par défaut ; une variante peut avoir sa propre limite.</small>
      </label>
      <label class="case"><input type="checkbox" name="avis" [(ngModel)]="f.avisReservesAuxAcheteurs" /> Avis réservés aux acheteurs (commande livrée)</label>
      <label class="adm-etiquette">Seuil des « Meilleures ventes »
        <input class="adm-saisie" name="seuil" type="number" inputmode="numeric" min="1" max="1000" [placeholder]="'Par défaut : ' + p().ficheProduit.seuilParDefaut" [(ngModel)]="f.seuilMeilleuresVentes" />
        <small>Nombre de produits ayant déjà été vendus à partir duquel l'accueil affiche « Meilleures ventes » au lieu de « Sélection du moment ». Vide : valeur par défaut.</small>
      </label>
      <p class="apercu" aria-live="polite">
        <strong>Effet :</strong> un client peut commander au plus {{ f.quantiteMaxParLigne }} exemplaire(s) par produit.
        {{ f.avisReservesAuxAcheteurs ? 'Seuls les clients dont la commande est livrée peuvent publier un avis.' : 'Tout client connecté peut publier un avis.' }}
        L'accueil affiche « Meilleures ventes » dès {{ f.seuilMeilleuresVentes ?? p().ficheProduit.seuilParDefaut }} produit(s) vendu(s).
      </p>
      <div class="adm-actions"><button biBouton type="submit" variante="principal" [chargement]="occupe()">Enregistrer la fiche produit</button></div>
    </form>
  `,
})
export class SectionFicheProduit implements OnInit {
  readonly p = input.required<ParametresSiteAdmin>();
  readonly occupe = input(false);
  readonly sauver = output<DemandeSauvegarde>();

  protected f = { boutonPrincipal: 'PANIER' as 'PANIER' | 'WHATSAPP', quantiteMaxParLigne: 5, avisReservesAuxAcheteurs: true, seuilMeilleuresVentes: null as number | null };

  ngOnInit(): void {
    const s = this.p().ficheProduit;
    this.f = { boutonPrincipal: s.boutonPrincipal, quantiteMaxParLigne: s.quantiteMaxParLigne, avisReservesAuxAcheteurs: s.avisReservesAuxAcheteurs, seuilMeilleuresVentes: s.seuilMeilleuresVentes };
  }

  protected enregistrer(): void {
    this.sauver.emit({ section: 'fiche-produit', corps: { ...this.f, seuilMeilleuresVentes: this.f.seuilMeilleuresVentes || null } });
  }
}
