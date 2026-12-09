import { ChangeDetectionStrategy, Component, OnInit, inject, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { ApiAdminService } from '../noyau/api-admin.service';
import { DemandeSauvegarde, ParametresSiteAdmin } from './modeles-parametres';

interface ImageParametre {
  chemin: string;
  libelle: string;
  aide: string;
  url: (p: ParametresSiteAdmin) => string | null;
  fondSombre?: boolean;
}

const IMAGES: ImageParametre[] = [
  { chemin: 'logo', libelle: 'Logo', aide: 'PNG, JPEG, WebP ou SVG. Affiché sur fond clair.', url: (p) => p.identite.logoUrl },
  { chemin: 'logo-sombre', libelle: 'Logo pour fond sombre', aide: 'Version claire du logo, pour le pied de page.', url: (p) => p.identite.logoSombreUrl, fondSombre: true },
  { chemin: 'favicon', libelle: 'Favicon', aide: 'Image carrée, 512 px au moins. Les tailles d\'onglet et d\'écran d\'accueil sont déduites.', url: (p) => p.identite.faviconUrl },
  { chemin: 'image-partage', libelle: 'Image de partage', aide: '1200 × 630 px conseillé (600 × 315 au minimum). Utilisée par défaut quand une page est partagée.', url: (p) => p.identite.imagePartageUrl },
];

/** Nom du site, logos, favicon et image de partage (les images s'envoient directement). */
@Component({
  selector: 'bi-section-identite',
  imports: [FormsModule, Bouton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .image { display: flex; flex-direction: column; gap: var(--espace-2); padding-block: var(--espace-3); border-top: 1px solid var(--couleur-bordure); }
    .image__apercu { display: flex; align-items: center; justify-content: center; min-height: 4rem; padding: var(--espace-3); background: var(--couleur-fond); border-radius: var(--rayon-sm); }
    .image__apercu--sombre { background: var(--couleur-sombre); }
    .image__apercu--sombre .adm-info { margin: 0; background: transparent; border-color: transparent; color: var(--couleur-sombre-texte-secondaire); }
    .image__apercu img { max-width: 100%; max-height: 6rem; object-fit: contain; }
    input[type='file'] { min-height: 2.75rem; padding-block: var(--espace-2); font-size: 1rem; max-width: 100%; }
  `,
  template: `
    <form class="adm-carte adm-formulaire" (ngSubmit)="enregistrer()" aria-labelledby="titre-identite">
      <h2 id="titre-identite">Identité</h2>
      <label class="adm-etiquette">Nom du site
        <input class="adm-saisie" name="nomSite" required maxlength="80" autocomplete="off" [(ngModel)]="nomSite" />
      </label>
      <div class="adm-actions"><button biBouton type="submit" variante="principal" [chargement]="occupe()">Enregistrer le nom</button></div>
    </form>

    <section class="adm-carte" aria-labelledby="titre-images">
      <h2 id="titre-images">Images</h2>
      @if (erreur()) { <p class="adm-erreur" role="alert">{{ erreur() }}</p> }
      @for (i of images; track i.chemin) {
        <div class="image">
          <strong>{{ i.libelle }}</strong>
          <div class="image__apercu" [class.image__apercu--sombre]="i.fondSombre">
            @if (i.url(p()); as url) { <img [src]="url" [alt]="i.libelle + ' actuel'" /> } @else { <span class="adm-info">Aucune image envoyée.</span> }
          </div>
          <small>{{ i.aide }}</small>
          <label class="adm-etiquette">Remplacer
            <input type="file" accept="image/jpeg,image/png,image/webp,image/svg+xml" [disabled]="envoiEnCours() === i.chemin" (change)="envoyer(i.chemin, $event)" />
          </label>
          @if (envoiEnCours() === i.chemin) { <p class="adm-info" role="status">Envoi en cours…</p> }
        </div>
      }
    </section>
  `,
})
export class SectionIdentite implements OnInit {
  private readonly api = inject(ApiAdminService);

  readonly p = input.required<ParametresSiteAdmin>();
  readonly occupe = input(false);
  readonly sauver = output<DemandeSauvegarde>();
  /** Une image a changé : la page recharge les paramètres. */
  readonly rechargement = output<void>();

  protected readonly images = IMAGES;
  protected readonly erreur = signal<string | null>(null);
  protected readonly envoiEnCours = signal<string | null>(null);
  protected nomSite = '';

  ngOnInit(): void {
    this.nomSite = this.p().identite.nomSite;
  }

  protected enregistrer(): void {
    this.sauver.emit({ section: 'identite', corps: { nomSite: this.nomSite.trim() } });
  }

  protected async envoyer(chemin: string, evenement: Event): Promise<void> {
    const champ = evenement.target as HTMLInputElement;
    const fichier = champ.files?.[0];
    if (!fichier) return;
    this.erreur.set(null);
    this.envoiEnCours.set(chemin);
    const corps = new FormData();
    corps.append('fichier', fichier);
    try {
      await this.api.post(`/api/admin/parametres/${chemin}`, corps);
      this.rechargement.emit();
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      champ.value = '';
      this.envoiEnCours.set(null);
    }
  }
}
