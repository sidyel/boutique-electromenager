import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  SecurityContext,
  effect,
  inject,
  input,
  output,
  viewChild,
} from '@angular/core';
import { DomSanitizer } from '@angular/platform-browser';

/** Adresse de lien acceptée par l'éditeur : web ou mailto/tel, jamais `javascript:` (le serveur nettoie aussi). */
export function lienAutorise(adresse: string): string | null {
  const propre = adresse.trim();
  return /^(https?:\/\/|mailto:|tel:)/i.test(propre) ? propre : null;
}

/**
 * Éditeur de texte léger pour la description longue : gras, listes, intertitre, lien. Pas de dépendance : une zone
 * `contenteditable` et quelques commandes du navigateur. Le HTML produit est <strong>toujours nettoyé par le serveur</strong>
 * (liste blanche OWASP) ; le contenu chargé ici est aussi passé par le nettoyeur d'Angular. Sur téléphone, les boutons
 * font 44 px et restent dans la largeur (retour à la ligne).
 */
@Component({
  selector: 'bi-editeur-riche',
  changeDetection: ChangeDetectionStrategy.OnPush,
  styles: `
    :host { display: block; }
    .barre { display: flex; flex-wrap: wrap; gap: var(--espace-1); margin-bottom: var(--espace-2); }
    .barre button { min-width: 2.75rem; min-height: 2.75rem; border: 1px solid var(--couleur-bordure); background: var(--couleur-surface); color: var(--couleur-texte); border-radius: var(--rayon-sm); cursor: pointer; font: inherit; }
    .barre button:hover { background: var(--gris-100); }
    .zone { min-height: 12rem; padding: var(--espace-3); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); background: var(--couleur-surface); font-size: 1rem; overflow-wrap: anywhere; }
    .zone:focus-visible { outline: 2px solid var(--couleur-accent); outline-offset: 1px; }
    .zone :is(h3, h4) { margin-block: var(--espace-3) var(--espace-1); }
  `,
  template: `
    <div class="barre" role="toolbar" [attr.aria-label]="'Mise en forme : ' + etiquette()">
      <button type="button" (click)="commande('bold')" aria-label="Gras"><strong>G</strong></button>
      <button type="button" (click)="commande('italic')" aria-label="Italique"><em>I</em></button>
      <button type="button" (click)="commande('formatBlock', 'h3')" aria-label="Intertitre">Titre</button>
      <button type="button" (click)="commande('formatBlock', 'p')" aria-label="Paragraphe">¶</button>
      <button type="button" (click)="commande('insertUnorderedList')" aria-label="Liste à puces">• Liste</button>
      <button type="button" (click)="commande('insertOrderedList')" aria-label="Liste numérotée">1. Liste</button>
      <button type="button" (click)="lien()" aria-label="Insérer un lien">Lien</button>
      <button type="button" (click)="commande('removeFormat')" aria-label="Effacer la mise en forme">Effacer</button>
    </div>
    <div #zone class="zone" contenteditable="true" role="textbox" aria-multiline="true" [attr.aria-label]="etiquette()" (input)="emettre()" (blur)="emettre()"></div>
  `,
})
export class EditeurRiche {
  readonly valeur = input<string>('');
  readonly etiquette = input<string>('Description');
  readonly valeurChange = output<string>();

  private readonly zone = viewChild.required<ElementRef<HTMLElement>>('zone');
  private readonly nettoyeur = inject(DomSanitizer);
  /** Dernier HTML émis : évite de réécrire la zone (et de perdre le curseur) quand la valeur revient du parent. */
  private derniere: string | null = null;

  constructor() {
    effect(() => {
      const valeur = this.valeur();
      if (valeur === this.derniere) return;
      this.derniere = valeur;
      this.zone().nativeElement.innerHTML = this.nettoyeur.sanitize(SecurityContext.HTML, valeur) ?? '';
    });
  }

  protected commande(nom: string, argument?: string): void {
    this.zone().nativeElement.focus();
    // execCommand est déprécié mais reste pris en charge partout ; aucune alternative légère n'existe pour contenteditable.
    document.execCommand(nom, false, argument);
    this.emettre();
  }

  protected lien(): void {
    const saisie = window.prompt('Adresse du lien (https://…)');
    const adresse = saisie ? lienAutorise(saisie) : null;
    if (saisie && !adresse) {
      window.alert('Adresse refusée : elle doit commencer par https://, http://, mailto: ou tel:.');
      return;
    }
    if (adresse) this.commande('createLink', adresse);
  }

  protected emettre(): void {
    const html = this.zone().nativeElement.innerHTML;
    const vide = this.zone().nativeElement.textContent?.trim() === '' && !html.includes('<li');
    this.derniere = vide ? '' : html;
    this.valeurChange.emit(this.derniere);
  }
}
