import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { SeoService } from '../../noyau/seo/seo.service';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { ApiAdminService } from '../noyau/api-admin.service';
import { COTE_MIN_PRODUIT, reduirePhoto } from '../noyau/reduire-photo';

interface MediaAdmin {
  id: number;
  type: 'IMAGE' | 'VIDEO' | 'YOUTUBE';
  url: string;
  urlMiniature: string | null;
  texteAlternatif: string;
  texteAlternatifSuggere: string;
  position: number;
  principal: boolean;
  varianteId: number | null;
  libelleVariante: string | null;
  stocke: boolean;
}

interface MediasProduit {
  produitId: number;
  slug: string;
  nom: string;
  actif: boolean;
  nombreImages: number;
  maxImages: number;
  nombreVideos: number;
  maxVideos: number;
  texteAlternatifSuggere: string;
  medias: MediaAdmin[];
  /** Remarques non bloquantes du dernier envoi (photo de moins de 800 px…). */
  avertissements?: string[];
}

/** Déplace l'élément `de` à la position `vers` (ordre des photos) ; renvoie les identifiants dans le nouvel ordre. */
export function reordonner(ids: number[], de: number, vers: number): number[] {
  if (de === vers || de < 0 || vers < 0 || de >= ids.length || vers >= ids.length) return ids;
  const copie = [...ids];
  const [deplace] = copie.splice(de, 1);
  copie.splice(vers, 0, deplace);
  return copie;
}

/**
 * Photos d'un produit : ajout (plusieurs fichiers à la fois), texte alternatif obligatoire, image principale, ordre
 * (boutons « monter / descendre », utilisables au pouce) et lien YouTube. Le serveur refuse de supprimer la dernière image
 * d'un produit publié. Les vidéos envoyées directement vers Cloudinary restent à faire (engagement 6c).
 */
@Component({
  selector: 'bi-medias-produit-admin',
  imports: [FormsModule, RouterLink, Bouton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .medias { display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--espace-3); margin-block: var(--espace-4); }
    .media { display: grid; grid-template-columns: 6rem minmax(0, 1fr); gap: var(--espace-3); align-items: start; }
    .media img { width: 6rem; height: 6rem; object-fit: cover; border-radius: var(--rayon-sm); background: var(--gris-100); }
    .media__corps { display: flex; flex-direction: column; gap: var(--espace-2); min-width: 0; }
    .media__actions { grid-column: 1 / -1; display: flex; flex-wrap: wrap; gap: var(--espace-2); }
    .principale { color: var(--couleur-succes); font-weight: 700; }
    .fige { color: var(--couleur-texte-secondaire); font-size: var(--taille-petite, 0.875rem); }
    @media (min-width: 48rem) { .medias { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
  `,
  template: `
    <section class="conteneur adm-page">
      <p><a [routerLink]="['/admin/produits', id()]">← Fiche du produit</a></p>
      <h1 class="adm-titre">Photos et vidéos{{ donnees() ? ' — ' + donnees()!.nom : '' }}</h1>
      @if (message()) { <p class="adm-info" role="status">{{ message() }}</p> }
      @if (erreur()) { <p class="adm-erreur" role="alert">{{ erreur() }}</p> }
      @for (a of avertissements(); track $index) { <p class="adm-alerte" role="status">{{ a }}</p> }

      @if (donnees(); as d) {
        <p>{{ d.nombreImages }} / {{ d.maxImages }} images · {{ d.nombreVideos }} / {{ d.maxVideos }} vidéos</p>

        <div class="medias">
          @for (m of d.medias; track m.id; let i = $index) {
            <article class="adm-carte media">
              @if (m.type === 'IMAGE') {
                <img [src]="m.urlMiniature || m.url" [alt]="m.texteAlternatif" width="96" height="96" loading="lazy" />
              } @else {
                <span aria-hidden="true">{{ m.type === 'YOUTUBE' ? 'YouTube' : 'Vidéo' }}</span>
              }
              <div class="media__corps">
                @if (m.principal) { <span class="principale">Image principale</span> }
                <label class="adm-etiquette">Texte alternatif
                  <input class="adm-saisie" [name]="'alt' + m.id" maxlength="200" autocomplete="off" [ngModel]="m.texteAlternatif" (ngModelChange)="saisies.set(m.id, $event)" />
                </label>
                @if (m.libelleVariante) { <span class="fige">Variante : {{ m.libelleVariante }}</span> }
                @if (!m.stocke) { <span class="fige">Image de démonstration (non stockée sur Cloudinary).</span> }
              </div>
              <div class="media__actions">
                <button biBouton type="button" variante="secondaire" (click)="enregistrerTexte(m)">Enregistrer le texte</button>
                @if (m.type === 'IMAGE' && !m.principal) {
                  <button biBouton type="button" variante="contour" (click)="principale(m)">Mettre en principale</button>
                }
                <button biBouton type="button" variante="contour" [disabled]="i === 0" (click)="deplacer(i, i - 1)" aria-label="Monter">↑</button>
                <button biBouton type="button" variante="contour" [disabled]="i === d.medias.length - 1" (click)="deplacer(i, i + 1)" aria-label="Descendre">↓</button>
                <button biBouton type="button" variante="danger" (click)="supprimer(m)">Supprimer</button>
              </div>
            </article>
          } @empty {
            <p class="adm-carte">Aucune photo pour l'instant.</p>
          }
        </div>

        <form class="adm-carte adm-formulaire" (ngSubmit)="envoyer()">
          <h2>Ajouter des images</h2>
          <p class="fige">JPEG, PNG, WebP ou HEIC (iPhone, converti en JPEG). Les grandes photos sont réduites avant l'envoi ; 5 Mo au plus par fichier envoyé. Chaque image a besoin d'un texte alternatif : il décrit l'image aux personnes qui ne la voient pas et à Google.</p>
          <label class="adm-etiquette">Fichiers
            <input class="adm-saisie" type="file" name="fichiers" accept="image/jpeg,image/png,image/webp,image/heic,image/heif,.heic,.heif" multiple (change)="choisir($event)" />
          </label>
          @for (f of fichiers(); track f.fichier.name + $index; let i = $index) {
            <label class="adm-etiquette">Texte alternatif de « {{ f.fichier.name }} »
              <input class="adm-saisie" [name]="'nouveau' + i" maxlength="200" autocomplete="off" [(ngModel)]="f.texte" />
            </label>
          }
          <div><button biBouton type="submit" [chargement]="envoi()" [disabled]="!fichiers().length">Envoyer</button></div>
        </form>

        <form class="adm-carte adm-formulaire" (ngSubmit)="ajouterYoutube()">
          <h2>Ajouter une vidéo YouTube</h2>
          <label class="adm-etiquette">Lien de la vidéo
            <input class="adm-saisie" type="url" inputmode="url" name="lien" autocomplete="off" required [(ngModel)]="youtube.lien" />
          </label>
          <label class="adm-etiquette">Texte alternatif
            <input class="adm-saisie" name="texteYoutube" maxlength="200" autocomplete="off" required [(ngModel)]="youtube.texte" />
          </label>
          <div><button biBouton type="submit" variante="secondaire" [chargement]="envoi()">Ajouter la vidéo</button></div>
        </form>
      }
    </section>
  `,
})
export class MediasProduitAdmin {
  readonly id = input.required<string>();

  private readonly api = inject(ApiAdminService);
  protected readonly donnees = signal<MediasProduit | null>(null);
  protected readonly fichiers = signal<{ fichier: File; texte: string }[]>([]);
  protected readonly erreur = signal<string | null>(null);
  protected readonly message = signal<string | null>(null);
  /** Avertissements du dernier envoi : la photo est acceptée, ce n'est pas une erreur. */
  protected readonly avertissements = signal<string[]>([]);
  protected readonly envoi = signal(false);
  /** Textes alternatifs en cours de saisie, par identifiant de média. */
  protected readonly saisies = new Map<number, string>();
  protected youtube = { lien: '', texte: '' };
  private readonly base = computed(() => `/api/admin/produits/${this.id()}/medias`);

  constructor() {
    inject(SeoService).definirPage({ titre: 'Photos du produit', indexable: false });
    effect(() => void this.charger());
  }

  private async charger(): Promise<void> {
    try {
      this.donnees.set(await this.api.get<MediasProduit>(this.base()));
      this.saisies.clear();
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  private async executer(action: () => Promise<MediasProduit>, succes: string): Promise<void> {
    this.erreur.set(null);
    this.message.set(null);
    this.avertissements.set([]);
    this.envoi.set(true);
    try {
      const reponse = await action();
      this.donnees.set(reponse);
      this.avertissements.set(reponse.avertissements ?? []);
      this.saisies.clear();
      this.message.set(succes);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.envoi.set(false);
    }
  }

  protected choisir(evenement: Event): void {
    const liste = (evenement.target as HTMLInputElement).files;
    const suggestion = this.donnees()?.texteAlternatifSuggere ?? '';
    this.fichiers.set(Array.from(liste ?? []).map((fichier) => ({ fichier, texte: suggestion })));
  }

  protected envoyer(): Promise<void> {
    return this.executer(async () => {
      const corps = new FormData();
      // Une photo à la fois : plusieurs images de 50 mégapixels en mémoire feraient tomber un téléphone modeste
      for (const f of this.fichiers()) {
        corps.append('fichiers', await reduirePhoto(f.fichier, COTE_MIN_PRODUIT));
        corps.append('textesAlternatifs', f.texte.trim());
      }
      const reponse = await this.api.post<MediasProduit>(this.base(), corps);
      this.fichiers.set([]);
      return reponse;
    }, 'Images ajoutées.');
  }

  protected ajouterYoutube(): Promise<void> {
    return this.executer(async () => {
      const reponse = await this.api.post<MediasProduit>(`${this.base()}/youtube`, {
        lien: this.youtube.lien.trim(),
        texteAlternatif: this.youtube.texte.trim(),
      });
      this.youtube = { lien: '', texte: '' };
      return reponse;
    }, 'Vidéo ajoutée.');
  }

  protected enregistrerTexte(m: MediaAdmin): Promise<void> {
    const texte = (this.saisies.get(m.id) ?? m.texteAlternatif).trim();
    return this.executer(() => this.api.patch<MediasProduit>(`${this.base()}/${m.id}`, { texteAlternatif: texte }), 'Texte alternatif enregistré.');
  }

  protected principale(m: MediaAdmin): Promise<void> {
    return this.executer(() => this.api.put<MediasProduit>(`${this.base()}/${m.id}/principal`, {}), 'Image principale changée.');
  }

  protected deplacer(de: number, vers: number): Promise<void> {
    const ids = (this.donnees()?.medias ?? []).map((m) => m.id);
    return this.executer(() => this.api.put<MediasProduit>(`${this.base()}/ordre`, { ids: reordonner(ids, de, vers) }), 'Ordre enregistré.');
  }

  protected supprimer(m: MediaAdmin): Promise<void> {
    if (!window.confirm('Supprimer ce média définitivement ?')) return Promise.resolve();
    return this.executer(() => this.api.supprimer<MediasProduit>(`${this.base()}/${m.id}`), 'Média supprimé.');
  }
}
