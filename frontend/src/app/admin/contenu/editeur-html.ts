import { ChangeDetectionStrategy, Component, ElementRef, inject, input, model, signal, viewChild } from '@angular/core';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { ApiAdminService } from '../noyau/api-admin.service';
import { Apercu } from './modeles-contenu';

interface Outil {
  libelle: string;
  titre: string;
  ouvrante: string;
  fermante: string;
  exemple: string;
}

const OUTILS: Outil[] = [
  { libelle: 'Titre', titre: 'Titre de section (h2)', ouvrante: '<h2>', fermante: '</h2>', exemple: 'Titre de section' },
  { libelle: 'Sous-titre', titre: 'Sous-titre (h3)', ouvrante: '<h3>', fermante: '</h3>', exemple: 'Sous-titre' },
  { libelle: 'Gras', titre: 'Texte en gras', ouvrante: '<strong>', fermante: '</strong>', exemple: 'texte' },
  { libelle: 'Italique', titre: 'Texte en italique', ouvrante: '<em>', fermante: '</em>', exemple: 'texte' },
  { libelle: 'Paragraphe', titre: 'Paragraphe', ouvrante: '<p>', fermante: '</p>', exemple: 'Texte du paragraphe' },
  { libelle: 'Liste', titre: 'Liste à puces', ouvrante: '<ul>\n  <li>', fermante: '</li>\n</ul>', exemple: 'Élément' },
  { libelle: 'Citation', titre: 'Citation', ouvrante: '<blockquote>', fermante: '</blockquote>', exemple: 'Citation' },
];

/**
 * Éditeur léger : un champ de texte HTML, une barre d'outils qui insère les balises autour de la sélection, un lien et
 * une image par adresse, et un aperçu qui montre le HTML <strong>tel qu'il sera enregistré</strong> (nettoyé côté serveur :
 * scripts, gestionnaires d'événements et styles en ligne disparaissent). Le contenu enregistré est toujours celui du serveur.
 */
@Component({
  selector: 'bi-editeur-html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  styles: `
    :host { display: block; }
    .barre { display: flex; flex-wrap: wrap; gap: var(--espace-1); margin-block-end: var(--espace-2); }
    .barre button { min-height: 2.75rem; min-width: 2.75rem; padding-inline: var(--espace-3); font: inherit; font-size: var(--taille-sm); color: var(--couleur-texte); background: var(--couleur-surface); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); cursor: pointer; }
    .barre button:hover { border-color: var(--couleur-accent); }
    textarea { width: 100%; max-width: 100%; min-height: 18rem; padding: var(--espace-3); font-family: var(--police-mono); font-size: 1rem; line-height: 1.5; color: var(--couleur-texte); background: var(--couleur-surface); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); resize: vertical; box-sizing: border-box; }
    .actions { display: flex; flex-wrap: wrap; align-items: center; gap: var(--espace-3); margin-block-start: var(--espace-2); }
    .actions button { min-height: 2.75rem; padding-inline: var(--espace-4); font: inherit; color: var(--couleur-texte); background: var(--couleur-surface); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); cursor: pointer; }
    .info { color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); }
    .erreur { color: var(--couleur-promo); }
    .rendu { margin-block-start: var(--espace-3); padding: var(--espace-4); background: var(--couleur-surface); border: 1px dashed var(--couleur-bordure); border-radius: var(--rayon-sm); overflow-wrap: anywhere; }
    .rendu :is(img, table) { max-width: 100%; }
  `,
  template: `
    <div class="barre" role="toolbar" aria-label="Mise en forme">
      @for (o of outils; track o.libelle) {
        <button type="button" [title]="o.titre" (click)="inserer(o)">{{ o.libelle }}</button>
      }
      <button type="button" title="Insérer un lien" (click)="insererLien()">Lien</button>
      <button type="button" title="Insérer une image (adresse https)" (click)="insererImage()">Image</button>
    </div>
    <textarea #zone [id]="idChamp()" [value]="valeur()" (input)="valeur.set(zone.value)" spellcheck="true" lang="fr" aria-label="Contenu (HTML)"></textarea>
    <div class="actions">
      <button type="button" (click)="apercevoir()" [disabled]="chargement()">{{ rendu() === null ? 'Voir l’aperçu nettoyé' : 'Actualiser l’aperçu' }}</button>
      @if (rendu() !== null) { <button type="button" (click)="rendu.set(null)">Masquer l’aperçu</button> }
      <span class="info" aria-live="polite">
        @if (chargement()) { Nettoyage en cours… }
        @else if (caracteres() !== null) { {{ caracteres() }} caractères de texte }
      </span>
    </div>
    @if (erreur(); as e) { <p class="erreur" role="alert">{{ e }}</p> }
    @if (rendu() !== null) {
      <div class="rendu" aria-label="Aperçu du contenu" [innerHTML]="rendu()"></div>
    }
  `,
})
export class EditeurHtml {
  private readonly api = inject(ApiAdminService);
  private readonly zone = viewChild.required<ElementRef<HTMLTextAreaElement>>('zone');

  /** Contenu HTML, en liaison bidirectionnelle (`[(valeur)]`). */
  readonly valeur = model('');
  readonly idChamp = input('contenu-html');

  protected readonly outils = OUTILS;
  protected readonly rendu = signal<string | null>(null);
  protected readonly caracteres = signal<number | null>(null);
  protected readonly chargement = signal(false);
  protected readonly erreur = signal<string | null>(null);

  protected inserer(outil: Outil): void {
    this.entourer(outil.ouvrante, outil.fermante, outil.exemple);
  }

  protected insererLien(): void {
    const adresse = prompt('Adresse du lien (https://…, mailto:… ou tel:…)', 'https://');
    if (!adresse || adresse === 'https://') return;
    this.entourer(`<a href="${echapper(adresse)}">`, '</a>', 'texte du lien');
  }

  protected insererImage(): void {
    const adresse = prompt("Adresse de l'image (https://…)", 'https://');
    if (!adresse || adresse === 'https://') return;
    const alt = prompt("Texte alternatif (décrit l'image)", '') ?? '';
    this.entourer(`<img src="${echapper(adresse)}" alt="${echapper(alt)}">`, '', '');
  }

  protected async apercevoir(): Promise<void> {
    this.chargement.set(true);
    this.erreur.set(null);
    try {
      const reponse = await this.api.post<Apercu>('/api/admin/contenu/apercu', { html: this.valeur() });
      this.rendu.set(reponse.html);
      this.caracteres.set(reponse.caracteres);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.chargement.set(false);
    }
  }

  /** Entoure la sélection (ou insère l'exemple) et replace le curseur après la balise. */
  private entourer(ouvrante: string, fermante: string, exemple: string): void {
    const champ = this.zone().nativeElement;
    const debut = champ.selectionStart ?? champ.value.length;
    const fin = champ.selectionEnd ?? debut;
    const selection = champ.value.slice(debut, fin) || exemple;
    const insertion = ouvrante + selection + fermante;
    this.valeur.set(champ.value.slice(0, debut) + insertion + champ.value.slice(fin));
    champ.value = this.valeur();
    champ.focus();
    champ.setSelectionRange(debut + insertion.length, debut + insertion.length);
  }
}

function echapper(texte: string): string {
  return texte.replace(/&/g, '&amp;').replace(/"/g, '&quot;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
}
