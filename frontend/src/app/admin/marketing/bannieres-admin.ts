import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { SeoService } from '../../noyau/seo/seo.service';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { NoeudCategorie } from '../catalogue/modeles-catalogue';
import { ApiAdminService } from '../noyau/api-admin.service';
import { COTE_MIN_BANNIERE, reduirePhoto } from '../noyau/reduire-photo';
import {
  DetailBanniere, EmplacementBanniere, ImageBanniere, LIBELLES_EMPLACEMENT, LIBELLES_ETAT_BANNIERE, LigneBanniere, depuisChampDate, versChampDate,
} from './modeles-marketing';

const URL = '/api/admin/bannieres';

interface Formulaire {
  emplacement: EmplacementBanniere;
  categorieId: number | null;
  texteAlternatif: string;
  titre: string;
  sousTitre: string;
  texteBouton: string;
  lien: string;
  position: number;
  actif: boolean;
  dateDebut: string;
  dateFin: string;
}

interface ImageChoisie {
  url: string | null;
  idPublic: string | null;
  avertissements: string[];
}

/**
 * Bannières : images pour ordinateur et pour mobile (envoyées depuis l'écran, avec les avertissements de format de l'ADR 0005),
 * emplacement, programmation par dates, lien. Un texte qui cite un moyen de paiement inactif demande confirmation.
 */
@Component({
  selector: 'bi-bannieres-admin',
  imports: [FormsModule, Bouton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .mise-en-page { display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--espace-4); }
    .mise-en-page > * { min-width: 0; }
    input, select, textarea { max-width: 100%; }
    @media (min-width: 64rem) { .mise-en-page { grid-template-columns: minmax(0, 1fr) minmax(0, 30rem); align-items: start; } }
    .liste { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: var(--espace-1); }
    .ban { display: flex; align-items: center; gap: var(--espace-3); width: 100%; min-height: 2.75rem; padding: var(--espace-2) var(--espace-3); font: inherit; text-align: start; color: inherit; background: var(--couleur-surface); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); cursor: pointer; }
    .ban[aria-current='true'] { border-color: var(--couleur-accent); background: var(--couleur-accent-leger); }
    .ban img { width: 6rem; height: 2.5rem; flex: none; object-fit: cover; background: var(--couleur-fond); border-radius: var(--rayon-sm); }
    .ban__texte { display: flex; flex-direction: column; min-width: 0; }
    .ban__nom { font-weight: 600; overflow-wrap: anywhere; }
    .ban__meta { color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); }
    .grille { display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--espace-3); }
    @media (min-width: 40rem) { .grille { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); } }
    .case { display: flex; align-items: center; gap: var(--espace-2); min-height: 2.75rem; }
    .case input { width: 1.5rem; height: 1.5rem; flex: none; }
    .image { display: flex; flex-direction: column; gap: var(--espace-2); }
    .image img { max-width: 100%; max-height: 10rem; object-fit: contain; background: var(--couleur-fond); border-radius: var(--rayon-sm); }
    .image--mobile img { max-height: 12rem; }
    input[type='file'] { min-height: 2.75rem; padding-block: var(--espace-2); font-size: 1rem; max-width: 100%; }
    .avert { border: 2px solid var(--couleur-promo); }
    .avert ul { margin: 0; padding-inline-start: var(--espace-4); }
  `,
  template: `
    <main class="conteneur adm-page">
      <h1 class="adm-titre">Bannières</h1>
      <div class="adm-actions"><button biBouton type="button" variante="principal" (click)="nouvelle()">Nouvelle bannière</button></div>
      <div aria-live="polite">
        @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
        @if (confirmation(); as c) { <p class="adm-info" role="status">{{ c }}</p> }
      </div>

      <div class="mise-en-page">
        <ul class="liste" aria-label="Bannières">
          @for (b of bannieres(); track b.id) {
            <li>
              <button type="button" class="ban" [attr.aria-current]="selection()?.id === b.id" (click)="ouvrir(b.id)">
                <img [src]="b.imageOrdinateurUrl" alt="" width="96" height="40" loading="lazy" />
                <span class="ban__texte">
                  <span class="ban__nom">{{ b.titre || 'Sans titre' }}</span>
                  <span class="ban__meta">{{ libellesEmplacement[b.emplacement] }}{{ b.categorieNom ? ' · ' + b.categorieNom : '' }} · {{ libellesEtat[b.etat] }}</span>
                </span>
              </button>
            </li>
          } @empty {
            <li class="adm-info">Aucune bannière.</li>
          }
        </ul>

        @if (ouvert()) {
          <form class="adm-carte adm-formulaire" (ngSubmit)="enregistrer(false)" aria-labelledby="titre-banniere">
            <h2 id="titre-banniere">{{ selection() ? 'Modifier la bannière' : 'Nouvelle bannière' }}</h2>

            <label class="adm-etiquette">Emplacement
              <select class="adm-saisie" name="emplacement" [(ngModel)]="f.emplacement">
                @for (e of emplacements; track e) { <option [value]="e">{{ libellesEmplacement[e] }}</option> }
              </select>
            </label>
            @if (f.emplacement === 'ENTETE_CATEGORIE') {
              <label class="adm-etiquette">Catégorie
                <select class="adm-saisie" name="categorie" required [(ngModel)]="f.categorieId">
                  <option [ngValue]="null">Choisir…</option>
                  @for (c of categories(); track c.id) { <option [ngValue]="c.id">{{ c.nom }}</option> }
                </select>
              </label>
            }

            <div class="image">
              <strong>Image pour ordinateur (1920 × 600 px conseillé)</strong>
              @if (ordinateur().url) { <img [src]="ordinateur().url" alt="Aperçu de l'image pour ordinateur" /> }
              <label class="adm-etiquette">{{ ordinateur().url ? 'Remplacer' : 'Envoyer' }} l'image
                <input type="file" name="fichierOrdinateur" accept="image/jpeg,image/png,image/webp" (change)="envoyer('ORDINATEUR', $event)" />
              </label>
              @for (a of ordinateur().avertissements; track a) { <p class="adm-alerte" role="status">{{ a }}</p> }
            </div>
            <div class="image image--mobile">
              <strong>Image pour mobile (800 × 1000 px conseillé)</strong>
              @if (mobile().url) { <img [src]="mobile().url" alt="Aperçu de l'image pour mobile" /> }
              <label class="adm-etiquette">{{ mobile().url ? 'Remplacer' : 'Envoyer' }} l'image
                <input type="file" name="fichierMobile" accept="image/jpeg,image/png,image/webp" (change)="envoyer('MOBILE', $event)" />
              </label>
              @for (a of mobile().avertissements; track a) { <p class="adm-alerte" role="status">{{ a }}</p> }
            </div>
            @if (envoiImage()) { <p class="adm-info" role="status">Envoi de l'image…</p> }

            <label class="adm-etiquette">Texte alternatif (décrit l'image, obligatoire)
              <input class="adm-saisie" name="alt" required maxlength="255" autocomplete="off" [(ngModel)]="f.texteAlternatif" />
            </label>
            <label class="adm-etiquette">Titre (120 max.)
              <input class="adm-saisie" name="titre" maxlength="120" autocomplete="off" [(ngModel)]="f.titre" />
            </label>
            <label class="adm-etiquette">Sous-titre (255 max.)
              <input class="adm-saisie" name="sousTitre" maxlength="255" autocomplete="off" [(ngModel)]="f.sousTitre" />
            </label>
            <div class="grille">
              <label class="adm-etiquette">Texte du bouton (40 max.)
                <input class="adm-saisie" name="bouton" maxlength="40" autocomplete="off" [(ngModel)]="f.texteBouton" />
              </label>
              <label class="adm-etiquette">Lien (« /categorie/climatiseurs » ou https://…)
                <input class="adm-saisie" name="lien" maxlength="500" autocomplete="off" autocapitalize="none" inputmode="url" [(ngModel)]="f.lien" />
              </label>
              <label class="adm-etiquette">Début d'affichage (heure de Dakar)
                <input class="adm-saisie" name="debut" type="datetime-local" [(ngModel)]="f.dateDebut" />
              </label>
              <label class="adm-etiquette">Fin d'affichage (heure de Dakar)
                <input class="adm-saisie" name="fin" type="datetime-local" [(ngModel)]="f.dateFin" />
              </label>
              <label class="adm-etiquette">Position (0 = en premier)
                <input class="adm-saisie" name="position" type="number" inputmode="numeric" min="0" max="99" [(ngModel)]="f.position" />
              </label>
            </div>
            <label class="case"><input type="checkbox" name="actif" [(ngModel)]="f.actif" /> Bannière active</label>

            @if (avertissements().length) {
              <div class="adm-carte avert" role="alert">
                <strong>À vérifier avant d'enregistrer</strong>
                <ul>@for (a of avertissements(); track a) { <li>{{ a }}</li> }</ul>
                <div class="adm-actions">
                  <button biBouton type="button" variante="principal" [chargement]="envoi()" (click)="enregistrer(true)">Enregistrer quand même</button>
                  <button biBouton type="button" variante="fantome" (click)="avertissements.set([])">Modifier le texte</button>
                </div>
              </div>
            }
            @if (erreurFiche(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
            <div class="adm-actions">
              <button biBouton type="submit" variante="principal" [chargement]="envoi()">Enregistrer</button>
              <button biBouton type="button" variante="fantome" (click)="fermer()">Fermer</button>
              @if (selection()) { <button biBouton type="button" variante="danger" (click)="supprimer()">Supprimer</button> }
            </div>
          </form>
        }
      </div>
    </main>
  `,
})
export class BannieresAdmin implements OnInit {
  private readonly api = inject(ApiAdminService);

  protected readonly emplacements: EmplacementBanniere[] = ['ACCUEIL_CARROUSEL', 'ACCUEIL_PROMO', 'ENTETE_CATEGORIE', 'TUNNEL_CONFIANCE', 'PIED_DE_PAGE'];
  protected readonly libellesEmplacement = LIBELLES_EMPLACEMENT;
  protected readonly libellesEtat = LIBELLES_ETAT_BANNIERE;
  protected readonly bannieres = signal<LigneBanniere[]>([]);
  protected readonly categories = signal<{ id: number; nom: string }[]>([]);
  protected readonly selection = signal<DetailBanniere | null>(null);
  protected readonly ouvert = signal(false);
  protected readonly erreur = signal<string | null>(null);
  protected readonly erreurFiche = signal<string | null>(null);
  protected readonly confirmation = signal<string | null>(null);
  protected readonly avertissements = signal<string[]>([]);
  protected readonly envoi = signal(false);
  protected readonly envoiImage = signal(false);
  protected readonly ordinateur = signal<ImageChoisie>(sansImage());
  protected readonly mobile = signal<ImageChoisie>(sansImage());
  protected f: Formulaire = vide();

  constructor() {
    inject(SeoService).definirPage({ titre: 'Bannières', indexable: false });
  }

  ngOnInit(): void {
    void this.charger();
    void this.chargerCategories();
  }

  private async charger(): Promise<void> {
    try {
      this.bannieres.set(await this.api.get<LigneBanniere[]>(URL));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  private async chargerCategories(): Promise<void> {
    try {
      const noeuds = await this.api.get<NoeudCategorie[]>('/api/admin/categories');
      this.categories.set(noeuds.map((n) => ({ id: n.id, nom: n.nom })).sort((a, b) => a.nom.localeCompare(b.nom, 'fr')));
    } catch {
      this.categories.set([]);
    }
  }

  protected nouvelle(): void {
    this.selection.set(null);
    this.f = vide();
    this.ordinateur.set(sansImage());
    this.mobile.set(sansImage());
    this.avertissements.set([]);
    this.erreurFiche.set(null);
    this.ouvert.set(true);
  }

  protected async ouvrir(id: number): Promise<void> {
    this.erreur.set(null);
    this.confirmation.set(null);
    try {
      this.afficher(await this.api.get<DetailBanniere>(`${URL}/${id}`));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  private afficher(d: DetailBanniere): void {
    this.selection.set(d);
    this.f = {
      emplacement: d.emplacement, categorieId: d.categorieId, texteAlternatif: d.texteAlternatif, titre: d.titre ?? '', sousTitre: d.sousTitre ?? '',
      texteBouton: d.texteBouton ?? '', lien: d.lien ?? '', position: d.position, actif: d.actif, dateDebut: versChampDate(d.dateDebut), dateFin: versChampDate(d.dateFin),
    };
    this.ordinateur.set({ url: d.imageOrdinateurUrl, idPublic: d.imageOrdinateurIdPublic, avertissements: [] });
    this.mobile.set({ url: d.imageMobileUrl, idPublic: d.imageMobileIdPublic, avertissements: [] });
    this.avertissements.set([]);
    this.erreurFiche.set(null);
    this.ouvert.set(true);
  }

  protected fermer(): void {
    this.ouvert.set(false);
    this.selection.set(null);
  }

  protected async envoyer(format: 'ORDINATEUR' | 'MOBILE', evenement: Event): Promise<void> {
    const champ = evenement.target as HTMLInputElement;
    const fichier = champ.files?.[0];
    if (!fichier) return;
    this.erreurFiche.set(null);
    this.envoiImage.set(true);
    try {
      const corps = new FormData();
      corps.append('fichier', await reduirePhoto(fichier, COTE_MIN_BANNIERE));
      corps.append('format', format);
      const image = await this.api.post<ImageBanniere>(`${URL}/images`, corps);
      (format === 'ORDINATEUR' ? this.ordinateur : this.mobile).set({ url: image.url, idPublic: image.idPublic, avertissements: image.avertissements });
    } catch (e) {
      this.erreurFiche.set(lireErreur(e).message);
    } finally {
      champ.value = '';
      this.envoiImage.set(false);
    }
  }

  protected async enregistrer(confirmer: boolean): Promise<void> {
    if (this.envoi()) return;
    if (!this.ordinateur().url || !this.mobile().url) {
      this.erreurFiche.set("Envoyez l'image pour ordinateur et l'image pour mobile.");
      return;
    }
    this.envoi.set(true);
    this.erreurFiche.set(null);
    this.confirmation.set(null);
    const s = this.selection();
    const corps = {
      emplacement: this.f.emplacement, categorieId: this.f.emplacement === 'ENTETE_CATEGORIE' ? this.f.categorieId : null,
      imageOrdinateurUrl: this.ordinateur().url, imageOrdinateurIdPublic: this.ordinateur().idPublic,
      imageMobileUrl: this.mobile().url, imageMobileIdPublic: this.mobile().idPublic,
      texteAlternatif: this.f.texteAlternatif.trim(), titre: this.f.titre.trim() || null, sousTitre: this.f.sousTitre.trim() || null,
      texteBouton: this.f.texteBouton.trim() || null, lien: this.f.lien.trim() || null, position: this.f.position ?? 0, actif: this.f.actif,
      dateDebut: depuisChampDate(this.f.dateDebut), dateFin: depuisChampDate(this.f.dateFin), version: s?.version ?? null,
    };
    const suffixe = confirmer ? '?confirmer=true' : '';
    try {
      const d = s ? await this.api.put<DetailBanniere>(`${URL}/${s.id}${suffixe}`, corps) : await this.api.post<DetailBanniere>(`${URL}${suffixe}`, corps);
      this.confirmation.set(s ? 'Bannière enregistrée.' : 'Bannière créée.');
      await this.charger();
      this.afficher(d);
    } catch (e) {
      const lue = lireErreur(e);
      const avert = (e as { error?: { avertissements?: string[] } }).error?.avertissements;
      if (lue.code === 'AVERTISSEMENT' && avert?.length) {
        this.avertissements.set(avert);
      } else {
        this.erreurFiche.set(lue.message);
        if (lue.code === 'MODIFICATION_CONCURRENTE') await this.charger();
      }
    } finally {
      this.envoi.set(false);
    }
  }

  protected async supprimer(): Promise<void> {
    const s = this.selection();
    if (!s || !confirm('Supprimer définitivement cette bannière et ses images ?')) return;
    try {
      await this.api.supprimer(`${URL}/${s.id}`);
      this.fermer();
      this.confirmation.set('Bannière supprimée.');
      await this.charger();
    } catch (e) {
      this.erreurFiche.set(lireErreur(e).message);
    }
  }
}

function sansImage(): ImageChoisie {
  return { url: null, idPublic: null, avertissements: [] };
}

function vide(): Formulaire {
  return { emplacement: 'ACCUEIL_CARROUSEL', categorieId: null, texteAlternatif: '', titre: '', sousTitre: '', texteBouton: '', lien: '', position: 0, actif: true, dateDebut: '', dateFin: '' };
}
