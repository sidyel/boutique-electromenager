import { ChangeDetectionStrategy, Component, OnInit, input, output } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { Bouton } from '../../partage/composants/bouton/bouton';
import { DemandeSauvegarde, ElementConfiance, ICONES, ParametresSiteAdmin } from './modeles-parametres';

/** Barre supérieure et bandeau de confiance de l'accueil, avec un aperçu avant l'enregistrement. */
@Component({
  selector: 'bi-section-promesses',
  imports: [FormsModule, Bouton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .element { display: flex; flex-direction: column; gap: var(--espace-3); padding: var(--espace-3); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); }
    .apercu { display: flex; flex-direction: column; gap: var(--espace-3); padding: var(--espace-3); background: var(--couleur-fond); border-left: 3px solid var(--couleur-accent); }
    .apercu__barre { margin: 0; padding: var(--espace-2) var(--espace-3); background: var(--couleur-sombre); color: var(--couleur-surface); font-size: var(--taille-sm); text-align: center; overflow-wrap: anywhere; }
    .apercu__liste { list-style: none; margin: 0; padding: 0; display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--espace-2); }
    @media (min-width: 40rem) { .apercu__liste { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
    .apercu__liste li { display: flex; flex-direction: column; padding: var(--espace-2) var(--espace-3); background: var(--couleur-surface); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); overflow-wrap: anywhere; }
    .apercu__liste small { color: var(--couleur-texte-secondaire); }
  `,
  template: `
    <form class="adm-carte adm-formulaire" (ngSubmit)="enregistrer()" aria-labelledby="titre-promesses">
      <h2 id="titre-promesses">Promesses commerciales et éléments de confiance</h2>
      <p class="adm-info">Rien n'est écrit en dur dans le site : seules les promesses saisies ici sont affichées. N'écrivez que ce que vous tenez.</p>
      <label class="adm-etiquette">Barre supérieure de l'en-tête
        <input class="adm-saisie" name="barre" maxlength="120" autocomplete="off" placeholder="Livraison à Dakar en 24 h" [(ngModel)]="f.barre" />
        <small>Vide : aucune barre.</small>
      </label>

      <fieldset class="adm-formulaire">
        <legend>Bandeau de confiance de l'accueil ({{ f.elements.length }}/6)</legend>
        @for (e of f.elements; track $index; let i = $index) {
          <div class="element">
            <label class="adm-etiquette">Pictogramme
              <select class="adm-saisie" [name]="'icone-' + i" [(ngModel)]="e.icone">
                <option [ngValue]="null">Aucun</option>
                @for (ic of icones; track ic.cle) { <option [ngValue]="ic.cle">{{ ic.libelle }}</option> }
              </select>
            </label>
            <label class="adm-etiquette">Titre (80 max.)
              <input class="adm-saisie" [name]="'titre-' + i" maxlength="80" autocomplete="off" [(ngModel)]="e.titre" />
            </label>
            <label class="adm-etiquette">Précision (160 max., facultatif)
              <input class="adm-saisie" [name]="'texte-' + i" maxlength="160" autocomplete="off" [(ngModel)]="e.texte" />
            </label>
            <div class="adm-actions"><button biBouton type="button" variante="fantome" (click)="retirer(i)">Retirer cet élément</button></div>
          </div>
        } @empty {
          <p class="adm-info">Aucun élément : le bandeau est masqué.</p>
        }
        <div class="adm-actions"><button biBouton type="button" variante="contour" [disabled]="f.elements.length >= 6" (click)="ajouter()">Ajouter un élément</button></div>
      </fieldset>

      <div class="apercu" aria-live="polite">
        <strong>Aperçu</strong>
        @if (f.barre.trim()) { <p class="apercu__barre">{{ f.barre.trim() }}</p> } @else { <p class="adm-info">Pas de barre supérieure.</p> }
        @if (visibles().length) {
          <ul class="apercu__liste">
            @for (e of visibles(); track $index) {
              <li><strong>{{ e.titre }}</strong>@if (e.texte) { <small>{{ e.texte }}</small> }</li>
            }
          </ul>
        } @else {
          <p class="adm-info">Pas de bandeau de confiance (un élément sans titre n'est pas affiché).</p>
        }
      </div>

      <div class="adm-actions"><button biBouton type="submit" variante="principal" [chargement]="occupe()">Enregistrer les promesses</button></div>
    </form>
  `,
})
export class SectionPromesses implements OnInit {
  readonly p = input.required<ParametresSiteAdmin>();
  readonly occupe = input(false);
  readonly sauver = output<DemandeSauvegarde>();

  protected readonly icones = ICONES;
  protected f = { barre: '', elements: [] as ElementConfiance[] };

  ngOnInit(): void {
    const s = this.p().promesses;
    this.f = { barre: s.messageBarreSuperieure ?? '', elements: s.elementsConfiance.map((e) => ({ ...e })) };
  }

  protected visibles(): ElementConfiance[] {
    return this.f.elements.filter((e) => (e.titre ?? '').trim());
  }

  protected ajouter(): void {
    this.f.elements = [...this.f.elements, { icone: null, titre: '', texte: '' }];
  }

  protected retirer(i: number): void {
    this.f.elements = this.f.elements.filter((_, rang) => rang !== i);
  }

  protected enregistrer(): void {
    this.sauver.emit({
      section: 'promesses',
      corps: {
        messageBarreSuperieure: this.f.barre.trim(),
        elementsConfiance: this.f.elements.map((e) => ({ icone: e.icone, titre: (e.titre ?? '').trim(), texte: (e.texte ?? '').trim() })),
      },
    });
  }
}
