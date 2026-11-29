import { ChangeDetectionStrategy, Component, DestroyRef, ElementRef, OnInit, inject, output, signal, viewChild } from '@angular/core';

import { Bouton } from '../../partage/composants/bouton/bouton';

/** Partie de l'API `BarcodeDetector` du navigateur utilisée ici (absente des types TypeScript). */
interface DetecteurCodes {
  detect(source: HTMLVideoElement): Promise<{ rawValue: string }[]>;
}
interface FabriqueDetecteur {
  new (options?: { formats?: string[] }): DetecteurCodes;
}

/** Formats des codes-barres du commerce (EAN/UPC) ; le QR n'est pas utile pour le matériel. */
const FORMATS = ['ean_13', 'ean_8', 'upc_a', 'upc_e', 'code_128'];

/** Vrai si le navigateur sait lire des codes-barres (Chrome Android) ; sinon la saisie manuelle reste proposée. */
export function lectureCodesDisponible(): boolean {
  return typeof window !== 'undefined' && 'BarcodeDetector' in window && !!navigator.mediaDevices?.getUserMedia;
}

/**
 * Lecture d'un code-barres (EAN/GTIN) avec l'appareil photo arrière, par l'API `BarcodeDetector` du navigateur : aucune
 * dépendance. Chargé à la demande (`@defer`) : ce code ne pèse pas sur l'ouverture de l'écran de stock. La caméra est coupée
 * dès qu'un code est lu, à la fermeture et à la destruction du composant.
 */
@Component({
  selector: 'bi-lecteur-code-barres',
  imports: [Bouton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styles: `
    .lecteur { position: fixed; inset: 0; z-index: var(--z-modale, 100); display: flex; flex-direction: column; background: var(--couleur-sombre); color: var(--couleur-surface); }
    .lecteur__video { flex: 1; min-height: 0; width: 100%; object-fit: cover; }
    .lecteur__bas { display: flex; flex-direction: column; gap: var(--espace-2); padding: var(--espace-3) var(--espace-4) var(--espace-4); }
    .lecteur__cadre { position: absolute; inset-inline: 10%; top: 30%; height: 20%; border: 2px solid var(--couleur-accent); border-radius: var(--rayon-sm); pointer-events: none; }
    .lecteur__message { margin: 0; }
  `,
  template: `
    <div class="lecteur" role="dialog" aria-modal="true" aria-label="Lecture d'un code-barres">
      <video #video class="lecteur__video" playsinline muted></video>
      <span class="lecteur__cadre" aria-hidden="true"></span>
      <div class="lecteur__bas">
        <p class="lecteur__message" role="status" aria-live="polite">{{ message() }}</p>
        <button biBouton type="button" variante="contour" (click)="ferme.emit()">Saisir le code à la main</button>
      </div>
    </div>
  `,
})
export class LecteurCodeBarres implements OnInit {
  private readonly destruction = inject(DestroyRef);
  private readonly video = viewChild.required<ElementRef<HTMLVideoElement>>('video');

  /** Code lu (chiffres du code-barres). */
  readonly code = output<string>();
  readonly ferme = output<void>();

  protected readonly message = signal('Placez le code-barres dans le cadre.');
  private flux: MediaStream | null = null;
  private minuterie: ReturnType<typeof setInterval> | null = null;
  private arrete = false;

  constructor() {
    this.destruction.onDestroy(() => this.arreter());
  }

  async ngOnInit(): Promise<void> {
    try {
      const Detecteur = (window as unknown as { BarcodeDetector: FabriqueDetecteur }).BarcodeDetector;
      const detecteur = new Detecteur({ formats: FORMATS });
      this.flux = await navigator.mediaDevices.getUserMedia({ video: { facingMode: { ideal: 'environment' } }, audio: false });
      if (this.arrete) {
        this.arreter();
        return;
      }
      const lecteur = this.video().nativeElement;
      lecteur.srcObject = this.flux;
      await lecteur.play();
      this.minuterie = setInterval(() => void this.lire(detecteur, lecteur), 300);
    } catch {
      this.message.set("La caméra n'est pas accessible : autorisez-la dans le navigateur, ou saisissez le code à la main.");
    }
  }

  private async lire(detecteur: DetecteurCodes, lecteur: HTMLVideoElement): Promise<void> {
    if (this.arrete || lecteur.readyState < 2) return;
    try {
      const codes = await detecteur.detect(lecteur);
      const valeur = codes[0]?.rawValue;
      if (valeur && !this.arrete) {
        this.arreter();
        this.code.emit(valeur);
      }
    } catch {
      // Image illisible : on réessaie à la prochaine image
    }
  }

  private arreter(): void {
    this.arrete = true;
    if (this.minuterie) clearInterval(this.minuterie);
    this.minuterie = null;
    this.flux?.getTracks().forEach((piste) => piste.stop());
    this.flux = null;
  }
}
