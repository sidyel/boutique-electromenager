import { NgOptimizedImage } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  afterRenderEffect,
  computed,
  inject,
  input,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { DomSanitizer, SafeResourceUrl } from '@angular/platform-browser';

import { MediaFiche } from '../../../noyau/api/modeles';
import { Icone } from '../../../partage/composants/icone/icone';
import { apercu } from '../fiche';

/** Facteur maximal du zoom (survol sur ordinateur, toucher en plein écran). */
export const ZOOM = 2;
/** En dessous, l'agrandissement n'apporte rien : pas de loupe (le clic ouvre toujours le plein écran). */
export const ZOOM_MIN_UTILE = 1.25;

/**
 * Facteur de zoom qui ne rend pas la photo floue : jamais plus de pixels affichés que la photo n'en a.
 * La photo est contenue dans le cadre (`object-fit: contain`) : à l'écran, elle mesure
 * `largeur × min(cadreL / largeur, cadreH / hauteur)`. Le facteur vaut au plus {@link ZOOM}, et 1 (pas de
 * zoom) sous {@link ZOOM_MIN_UTILE} ou si la taille réelle est inconnue (photo complète non chargée).
 */
export function facteurZoom(reelle: TailleReelle | undefined, cadreLargeur: number, cadreHauteur: number): number {
  if (!reelle || reelle.largeur <= 0 || reelle.hauteur <= 0 || cadreLargeur <= 0 || cadreHauteur <= 0) return 1;
  const facteur = Math.min(ZOOM, Math.max(reelle.largeur / cadreLargeur, reelle.hauteur / cadreHauteur));
  return facteur < ZOOM_MIN_UTILE ? 1 : facteur;
}

/** Taille réelle de la photo complète (`media.url`, sans largeur imposée) ; 0 × 0 : chargement impossible. */
export interface TailleReelle {
  largeur: number;
  hauteur: number;
}

/**
 * Galerie de la fiche produit.
 * - Une piste à défilement natif avec accrochage : balayage au doigt sur mobile, sans bibliothèque.
 * - Miniatures et flèches sur ordinateur ; compteur « 2 / 5 » sur mobile.
 * - Première image prioritaire (élément LCP), les suivantes en chargement différé.
 * - Zoom au survol sur ordinateur ; équivalent au toucher : plein écran (`<dialog>`) où un toucher
 *   agrandit l'image à l'endroit touché, déplaçable au doigt (défilement natif).
 * - Le zoom ne dépasse jamais la taille réelle de la photo ({@link facteurZoom}) : une photo de 600 px n'est pas
 *   agrandie jusqu'au flou. Taille lue sur la photo complète, au premier survol (ordinateur) ou à son affichage
 *   en plein écran ; si elle ne se charge pas, pas de loupe, et le clic ouvre toujours le plein écran.
 * - Vidéo YouTube : façade légère (aperçu + bouton lecture), lecteur youtube-nocookie chargé au clic.
 *   Vidéo hébergée : `preload="none"` avec image d'aperçu.
 */
@Component({
  selector: 'bi-galerie',
  imports: [Icone, NgOptimizedImage],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './galerie.html',
  styleUrl: './galerie.scss',
})
export class Galerie {
  private readonly assainisseur = inject(DomSanitizer);

  readonly medias = input.required<MediaFiche[]>();
  /** Nom du produit : texte alternatif par défaut. */
  readonly nom = input.required<string>();

  private readonly piste = viewChild<ElementRef<HTMLElement>>('piste');
  private readonly fenetre = viewChild<ElementRef<HTMLDialogElement>>('fenetre');
  private readonly pistePleinEcran = viewChild<ElementRef<HTMLElement>>('pistePleinEcran');

  protected readonly actif = signal(0);
  protected readonly pleinEcran = signal(false);
  /** Diapositive agrandie en plein écran (-1 : aucune). */
  protected readonly agrandie = signal(-1);
  /** Vidéos YouTube dont le lecteur a été demandé (id du média). */
  protected readonly lecteurs = signal<ReadonlySet<number>>(new Set());
  /** Zoom au survol : origine en % et facteur (ordinateur, souris uniquement). */
  protected readonly loupe = signal<{ index: number; x: number; y: number; facteur: number } | null>(null);
  /** Facteur de la diapositive agrandie en plein écran. */
  protected readonly facteurAgrandi = signal(ZOOM);
  /** Taille réelle des photos complètes, par identifiant de média (lue une seule fois). */
  protected readonly tailles = signal<ReadonlyMap<number, TailleReelle>>(new Map());
  private readonly lectures = new Set<number>();

  protected readonly apercu = apercu;
  protected readonly nombre = computed(() => this.medias().length);

  constructor() {
    // Nouvelle variante (photos propres) : retour à la première image (navigateur uniquement)
    afterRenderEffect(() => {
      this.medias();
      untracked(() => {
        this.actif.set(0);
        this.piste()?.nativeElement.scrollTo({ left: 0 });
      });
    });
  }

  protected alt(media: MediaFiche, index: number): string {
    const texte = media.texteAlternatif?.trim();
    if (texte) return texte;
    return index === 0 ? this.nom() : `${this.nom()}, vue ${index + 1}`;
  }

  protected lienYoutube(media: MediaFiche): SafeResourceUrl {
    // Identifiant validé par le backend (oEmbed) ; domaine sans cookie, lecture immédiate après le clic
    const id = encodeURIComponent(media.idYoutube ?? '');
    return this.assainisseur.bypassSecurityTrustResourceUrl(
      `https://www.youtube-nocookie.com/embed/${id}?autoplay=1&rel=0`,
    );
  }

  protected lire(media: MediaFiche): void {
    this.lecteurs.update((ids) => new Set(ids).add(media.id));
  }

  /** Défilement de la piste (balayage) : met à jour le compteur et la miniature active. */
  protected suivreDefilement(element: HTMLElement): void {
    const largeur = element.clientWidth;
    if (largeur > 0) this.actif.set(Math.round(element.scrollLeft / largeur));
  }

  protected aller(index: number): void {
    const borne = Math.min(Math.max(index, 0), this.nombre() - 1);
    const piste = this.piste()?.nativeElement;
    this.actif.set(borne);
    piste?.scrollTo({ left: borne * piste.clientWidth, behavior: 'smooth' });
  }

  // --- Zoom au survol (ordinateur) ------------------------------------------------------------

  protected survoler(evenement: PointerEvent, index: number): void {
    if (evenement.pointerType !== 'mouse') return;
    const media = this.medias()[index];
    if (!media) return;
    const reelle = this.tailles().get(media.id);
    if (!reelle) {
      // Taille réelle inconnue : lecture de la photo complète (une seule fois), pas de loupe en attendant
      this.lireTaille(media);
      return;
    }
    const zone = (evenement.currentTarget as HTMLElement).getBoundingClientRect();
    const facteur = facteurZoom(reelle, zone.width, zone.height);
    if (facteur <= 1) {
      this.loupe.set(null);
      return;
    }
    this.loupe.set({
      index,
      x: ((evenement.clientX - zone.left) / zone.width) * 100,
      y: ((evenement.clientY - zone.top) / zone.height) * 100,
      facteur,
    });
  }

  /** Charge la photo complète hors de la page pour connaître sa taille ; échec : 0 × 0 (pas de loupe). */
  private lireTaille(media: MediaFiche): void {
    if (this.lectures.has(media.id) || typeof Image === 'undefined') return;
    this.lectures.add(media.id);
    const image = new Image();
    image.decoding = 'async';
    image.onload = () => this.noterTaille(media.id, image.naturalWidth, image.naturalHeight);
    image.onerror = () => this.noterTaille(media.id, 0, 0);
    image.src = media.url;
  }

  /** Taille réelle d'une photo complète (chargement en plein écran ou lecture au survol). */
  protected noterTaille(id: number, largeur: number, hauteur: number): void {
    this.lectures.add(id);
    if (this.tailles().get(id)?.largeur === largeur && this.tailles().get(id)?.hauteur === hauteur) return;
    this.tailles.update((tailles) => new Map(tailles).set(id, { largeur, hauteur }));
  }

  /** Plein écran : la photo peut-elle être agrandie sans flou ? (inconnu : non, en attendant son chargement) */
  protected agrandissable(media: MediaFiche, cadre: HTMLElement): boolean {
    return facteurZoom(this.tailles().get(media.id), cadre.clientWidth, cadre.clientHeight) > 1;
  }

  protected quitterSurvol(): void {
    this.loupe.set(null);
  }

  // --- Plein écran ------------------------------------------------------------------------------

  protected ouvrirPleinEcran(index: number): void {
    this.loupe.set(null);
    this.agrandie.set(-1);
    this.pleinEcran.set(true);
    // Le contenu est créé par le rendu suivant : ouverture et positionnement juste après
    queueMicrotask(() =>
      requestAnimationFrame(() => {
        this.fenetre()?.nativeElement.showModal();
        const piste = this.pistePleinEcran()?.nativeElement;
        piste?.scrollTo({ left: index * piste.clientWidth });
      }),
    );
  }

  protected fermerPleinEcran(): void {
    this.fenetre()?.nativeElement.close();
  }

  /** Fermeture (bouton, Échap, geste retour d'Android) : on revient sur l'image regardée. */
  protected apresFermeture(): void {
    const piste = this.pistePleinEcran()?.nativeElement;
    const index = piste && piste.clientWidth > 0 ? Math.round(piste.scrollLeft / piste.clientWidth) : this.actif();
    this.pleinEcran.set(false);
    this.agrandie.set(-1);
    this.aller(index);
  }

  /** Toucher ou clic en plein écran : agrandit à l'endroit touché, ou revient à la taille normale. */
  protected basculerZoom(evenement: MouseEvent, index: number): void {
    const cadre = evenement.currentTarget as HTMLElement;
    if (this.agrandie() === index) {
      this.agrandie.set(-1);
      return;
    }
    const zone = cadre.getBoundingClientRect();
    const media = this.medias()[index];
    const facteur = media ? facteurZoom(this.tailles().get(media.id), zone.width, zone.height) : 1;
    // Photo trop petite pour être agrandie sans flou, ou pas encore chargée : rien à faire
    if (facteur <= 1) return;
    const x = (evenement.clientX - zone.left) / zone.width;
    const y = (evenement.clientY - zone.top) / zone.height;
    this.facteurAgrandi.set(facteur);
    this.agrandie.set(index);
    // Après agrandissement, le point touché reste sous le doigt
    requestAnimationFrame(() => {
      cadre.scrollTo({
        left: x * cadre.scrollWidth - zone.width / 2,
        top: y * cadre.scrollHeight - zone.height / 2,
      });
    });
  }

}
