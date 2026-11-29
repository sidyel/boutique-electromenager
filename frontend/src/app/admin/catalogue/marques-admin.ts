import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { ApiAdminService } from '../noyau/api-admin.service';
import { DetailMarque, LigneMarque } from './modeles-catalogue';

interface Formulaire {
  nom: string;
  slug: string;
  description: string;
  metaTitre: string;
  metaDescription: string;
}

const URL = '/api/admin/marques';

/** Marques : nom, adresse (l'ancienne adresse redirige en 301), logo, texte pour Google. Suppression refusée tant que des produits la portent. */
@Component({
  selector: 'bi-marques-admin',
  imports: [FormsModule, Bouton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .mise-en-page { display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--espace-4); }
    .mise-en-page > * { min-width: 0; }
    input, select, textarea { max-width: 100%; }
    @media (min-width: 64rem) { .mise-en-page { grid-template-columns: minmax(0, 1fr) minmax(0, 26rem); align-items: start; } }
    .liste { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: var(--espace-1); }
    .marque { display: flex; align-items: center; gap: var(--espace-3); width: 100%; min-height: 2.75rem; padding: var(--espace-2) var(--espace-3); font: inherit; text-align: start; color: inherit; background: var(--couleur-surface); border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); cursor: pointer; }
    .marque[aria-current='true'] { border-color: var(--couleur-accent); background: var(--couleur-accent-leger); }
    .marque img, .marque__vide { width: 3rem; height: 2rem; flex: none; object-fit: contain; background: var(--couleur-fond); border-radius: var(--rayon-sm); }
    .marque__texte { display: flex; flex-direction: column; min-width: 0; }
    .marque__nom { font-weight: 600; overflow-wrap: anywhere; }
    .marque__meta { color: var(--couleur-texte-secondaire); font-size: var(--taille-sm); }
    .mono { font-family: var(--police-mono); overflow-wrap: anywhere; }
    .logo { display: flex; gap: var(--espace-3); align-items: center; flex-wrap: wrap; }
    .logo img { max-width: 8rem; max-height: 4rem; object-fit: contain; background: var(--couleur-fond); border-radius: var(--rayon-sm); }
    input[type='file'] { min-height: 2.75rem; padding-block: var(--espace-2); font-size: 1rem; max-width: 100%; }
    textarea.adm-saisie { min-height: 5rem; resize: vertical; }
  `,
  template: `
    <main class="conteneur adm-page">
      <h1 class="adm-titre">Marques</h1>
      <div class="adm-actions"><button biBouton type="button" variante="principal" (click)="nouvelle()">Nouvelle marque</button></div>
      <div aria-live="polite">
        @if (erreur(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
        @if (confirmation(); as c) { <p class="adm-info" role="status">{{ c }}</p> }
      </div>

      <div class="mise-en-page">
        <ul class="liste" aria-label="Marques">
          @for (m of marques(); track m.id) {
            <li>
              <button type="button" class="marque" [attr.aria-current]="selection()?.id === m.id" (click)="ouvrir(m.id)">
                @if (m.logoUrl) { <img [src]="m.logoUrl" alt="" width="48" height="32" loading="lazy" /> } @else { <span class="marque__vide"></span> }
                <span class="marque__texte">
                  <span class="marque__nom">{{ m.nom }}</span>
                  <span class="marque__meta">{{ m.produits }} produit(s)</span>
                </span>
              </button>
            </li>
          } @empty {
            <li class="adm-info">Aucune marque.</li>
          }
        </ul>

        @if (ouvert()) {
          <form class="adm-carte adm-formulaire" (ngSubmit)="enregistrer()" aria-labelledby="titre-marque">
            <h2 id="titre-marque">{{ selection() ? 'Modifier « ' + selection()!.nom + ' »' : 'Nouvelle marque' }}</h2>
            <label class="adm-etiquette">Nom
              <input class="adm-saisie" name="nom" required maxlength="80" autocomplete="off" [(ngModel)]="f.nom" />
            </label>
            <label class="adm-etiquette">Adresse (/marque/…)
              <input class="adm-saisie mono" name="slug" maxlength="100" autocomplete="off" autocapitalize="none" spellcheck="false"
                     placeholder="tirée du nom si vide" [(ngModel)]="f.slug" />
            </label>
            @if (adresseChangee(); as a) {
              <p class="adm-info" role="status">L'ancienne adresse <span class="mono">/marque/{{ a }}</span> redirigera définitivement (301) vers la nouvelle.</p>
            }
            <label class="adm-etiquette">Description
              <textarea class="adm-saisie" name="description" maxlength="5000" [(ngModel)]="f.description"></textarea>
            </label>
            <label class="adm-etiquette">Titre pour Google (70 max.)
              <input class="adm-saisie" name="metaTitre" maxlength="70" autocomplete="off" [(ngModel)]="f.metaTitre" />
            </label>
            <label class="adm-etiquette">Description pour Google (170 max.)
              <textarea class="adm-saisie" name="metaDescription" maxlength="170" [(ngModel)]="f.metaDescription"></textarea>
            </label>

            @if (selection(); as s) {
              <div class="logo">
                @if (s.logoUrl) { <img [src]="s.logoUrl" alt="Logo actuel" width="128" height="64" /> }
                <label class="adm-etiquette">Logo (PNG, JPEG ou WebP)
                  <input type="file" accept="image/jpeg,image/png,image/webp" (change)="envoyerLogo($event)" />
                </label>
                @if (s.logoUrl) { <button biBouton type="button" variante="fantome" (click)="retirerLogo()">Retirer le logo</button> }
              </div>
            }

            @if (erreurFiche(); as e) { <p class="adm-erreur" role="alert">{{ e }}</p> }
            <div class="adm-actions">
              <button biBouton type="submit" variante="principal" [chargement]="envoi()">Enregistrer</button>
              <button biBouton type="button" variante="fantome" (click)="fermer()">Fermer</button>
              @if (selection(); as s) {
                <button biBouton type="button" variante="danger" [disabled]="s.produits > 0" (click)="supprimer()">Supprimer</button>
              }
            </div>
            @if (selection(); as s) {
              @if (s.produits > 0) {
                <p class="adm-info">Suppression impossible : {{ s.produits }} produit(s) portent cette marque.</p>
              }
            }
          </form>
        }
      </div>
    </main>
  `,
})
export class MarquesAdmin implements OnInit {
  private readonly api = inject(ApiAdminService);

  protected readonly marques = signal<LigneMarque[]>([]);
  protected readonly selection = signal<DetailMarque | null>(null);
  protected readonly ouvert = signal(false);
  protected readonly erreur = signal<string | null>(null);
  protected readonly erreurFiche = signal<string | null>(null);
  protected readonly confirmation = signal<string | null>(null);
  protected readonly envoi = signal(false);
  protected f: Formulaire = vide();

  ngOnInit(): void {
    void this.charger();
  }

  private async charger(): Promise<void> {
    try {
      this.marques.set(await this.api.get<LigneMarque[]>(URL));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  protected nouvelle(): void {
    this.selection.set(null);
    this.f = vide();
    this.erreurFiche.set(null);
    this.ouvert.set(true);
  }

  protected async ouvrir(id: number): Promise<void> {
    this.erreur.set(null);
    this.confirmation.set(null);
    try {
      this.afficher(await this.api.get<DetailMarque>(`${URL}/${id}`));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  private afficher(d: DetailMarque): void {
    this.selection.set(d);
    this.f = { nom: d.nom, slug: d.slug, description: d.description ?? '', metaTitre: d.metaTitre ?? '', metaDescription: d.metaDescription ?? '' };
    this.erreurFiche.set(null);
    this.ouvert.set(true);
  }

  protected fermer(): void {
    this.ouvert.set(false);
    this.selection.set(null);
  }

  protected adresseChangee(): string | null {
    const s = this.selection();
    return s && this.f.slug.trim() && this.f.slug.trim() !== s.slug ? s.slug : null;
  }

  protected async enregistrer(): Promise<void> {
    if (this.envoi()) return;
    this.envoi.set(true);
    this.erreurFiche.set(null);
    this.confirmation.set(null);
    const s = this.selection();
    const corps = {
      nom: this.f.nom.trim(), slug: this.f.slug.trim(), description: this.f.description.trim() || null,
      metaTitre: this.f.metaTitre.trim() || null, metaDescription: this.f.metaDescription.trim() || null, version: s?.version ?? null,
    };
    try {
      const d = s ? await this.api.put<DetailMarque>(`${URL}/${s.id}`, corps) : await this.api.post<DetailMarque>(URL, corps);
      this.confirmation.set(s ? 'Marque enregistrée.' : 'Marque créée.');
      await this.charger();
      this.afficher(d);
    } catch (e) {
      const lue = lireErreur(e);
      this.erreurFiche.set(lue.message);
      if (lue.code === 'MODIFICATION_CONCURRENTE') await this.charger();
    } finally {
      this.envoi.set(false);
    }
  }

  protected async supprimer(): Promise<void> {
    const s = this.selection();
    if (!s || !confirm(`Supprimer définitivement la marque « ${s.nom} » ?`)) return;
    try {
      await this.api.supprimer(`${URL}/${s.id}`);
      this.fermer();
      this.confirmation.set('Marque supprimée.');
      await this.charger();
    } catch (e) {
      this.erreurFiche.set(lireErreur(e).message);
    }
  }

  protected async envoyerLogo(evenement: Event): Promise<void> {
    const champ = evenement.target as HTMLInputElement;
    const fichier = champ.files?.[0];
    const s = this.selection();
    if (!fichier || !s) return;
    const corps = new FormData();
    corps.append('fichier', fichier);
    try {
      this.majLogo(await this.api.post<DetailMarque>(`${URL}/${s.id}/logo`, corps));
    } catch (e) {
      this.erreurFiche.set(lireErreur(e).message);
    } finally {
      champ.value = '';
    }
  }

  protected async retirerLogo(): Promise<void> {
    const s = this.selection();
    if (!s) return;
    try {
      this.majLogo(await this.api.supprimer<DetailMarque>(`${URL}/${s.id}/logo`));
    } catch (e) {
      this.erreurFiche.set(lireErreur(e).message);
    }
  }

  private majLogo(d: DetailMarque): void {
    this.selection.update((s) => (s ? { ...s, version: d.version, logoUrl: d.logoUrl } : s));
    void this.charger();
  }
}

function vide(): Formulaire {
  return { nom: '', slug: '', description: '', metaTitre: '', metaDescription: '' };
}
