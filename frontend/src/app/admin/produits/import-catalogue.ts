import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { SeoService } from '../../noyau/seo/seo.service';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { ApiAdminService } from '../noyau/api-admin.service';
import { LIBELLES_STATUTS_IMPORT, RapportImport, TAILLE_MAX_IMPORT_OCTETS, resumeImport } from './modeles-produit';

/** Contrôle fait dans le navigateur avant l'envoi ; le serveur et nginx refont le même contrôle (5 Mo). */
export function verifierFichierImport(fichier: Pick<File, 'name' | 'size'>): string | null {
  if (!/\.(csv|txt)$/i.test(fichier.name)) return 'Choisissez un fichier .csv (exportez-le depuis Excel en « CSV UTF-8 »).';
  if (fichier.size === 0) return 'Le fichier est vide.';
  if (fichier.size > TAILLE_MAX_IMPORT_OCTETS) {
    return `Le fichier pèse ${Math.ceil(fichier.size / 1024)} Ko : l'import accepte 5 Mo au plus. Découpez-le en plusieurs fichiers.`;
  }
  return null;
}

/**
 * Import et export CSV du catalogue. L'import se fait en deux temps : un aperçu ligne par ligne (rien n'est écrit), puis
 * l'application du même fichier. Le fichier est identifié par une empreinte : un autre fichier est refusé à l'application.
 */
@Component({
  selector: 'bi-import-catalogue',
  imports: [RouterLink, Bouton],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .ligne { display: flex; flex-direction: column; gap: var(--espace-2); }
    .ligne__tete { display: flex; flex-wrap: wrap; gap: var(--espace-2); align-items: baseline; justify-content: space-between; }
    .etat { font-weight: 700; }
    .etat--ERREUR { color: var(--couleur-promo); }
    .etat--CREE, .etat--MODIFIE { color: var(--couleur-succes); }
    .etat--INCHANGE { color: var(--couleur-texte-secondaire); }
    .changements { margin: 0; padding-inline-start: var(--espace-5); overflow-wrap: anywhere; }
    .avant { text-decoration: line-through; color: var(--couleur-texte-secondaire); }
    .colonnes { font-family: var(--police-mono); overflow-wrap: anywhere; }
  `,
  template: `
    <section class="conteneur adm-page">
      <p><a routerLink="/admin/produits">← Tous les produits</a></p>
      <h1 class="adm-titre">Import et export CSV</h1>
      @if (message()) { <p class="adm-info" role="status">{{ message() }}</p> }
      @if (erreur()) { <p class="adm-erreur" role="alert">{{ erreur() }}</p> }

      <div class="adm-carte">
        <h2>Exporter le catalogue</h2>
        <p>Une ligne par variante. Le fichier s'ouvre dans Excel ; corrigez-le puis réimportez-le ci-dessous.</p>
        <button biBouton type="button" variante="secondaire" [chargement]="exportEnCours()" (click)="exporter()">Télécharger catalogue.csv</button>
      </div>

      <div class="adm-carte adm-formulaire">
        <h2>Importer un fichier</h2>
        <p>Chaque ligne désigne une variante par son <strong>SKU</strong>. Une cellule vide laisse la valeur actuelle. Les nouveaux
          produits sont créés en brouillon. <strong>Ni images ni stock</strong> : les photos se gèrent produit par produit,
          le stock par les mouvements de stock. Un SKU déjà commandé ou publié ne peut plus changer.</p>
        <p class="colonnes">sku ; produit_slug ; nom ; marque ; categorie ; etat ; garantie_mois ; gtin ; mpn ;
          description_courte ; description_longue ; meta_titre ; meta_description ; libelle_variante ; attributs ; prix ;
          prix_barre ; poids_grammes ; quantite_max ; seuil_alerte ; variante_active ; variante_gtin ; variante_mpn ; classe_livraison ;
          variante_classe_livraison ; prestation ; variante_prestation ; car_&lt;clé de caractéristique&gt; ;
          var_&lt;clé de caractéristique&gt;</p>
        <p>Les colonnes <strong>car_</strong> valent pour le produit ; les colonnes <strong>var_</strong>, facultatives, les
          remplacent pour la variante de la ligne (puissance, capacité…). La <strong>classe_livraison</strong> (PETIT, MOYEN, VOLUMINEUX, TRES_VOLUMINEUX) est
          exigée pour publier.</p>
        <p>Les colonnes <strong>gtin</strong> et <strong>mpn</strong> valent pour le produit ; <strong>variante_gtin</strong> et
          <strong>variante_mpn</strong>, facultatives, les remplacent pour la variante de la ligne.</p>
        <p>Installation : <strong>prestation</strong> (le produit) prend le code d'une prestation ou AUCUNE ;
          <strong>variante_prestation</strong> (la puissance de la ligne) prend PRODUIT (celle du produit), AUCUNE (pas
          d'installation en ligne) ou le code d'une prestation. Vide : inchangé. Réservé à l'administration.</p>
        <p>Taille maximale : 5 Mo, 2 000 lignes par fichier. L'aperçu est libre ; <strong>appliquer un import qui change un prix, un prix barré, la mise en vente d'une variante ou une installation demande votre code d'authentification</strong> (pas les textes, caractéristiques, GTIN ou MPN).</p>
        <label class="adm-etiquette">Fichier CSV
          <input class="adm-saisie" type="file" name="fichier" accept=".csv,.txt,text/csv" (change)="choisir($event)" />
        </label>
        <div class="adm-actions">
          <button biBouton type="button" [chargement]="envoi()" [disabled]="!fichier()" (click)="apercu()">Voir l'aperçu</button>
        </div>
      </div>

      @if (rapport(); as r) {
        <div class="adm-carte" aria-live="polite">
          <h2>{{ r.applique ? 'Import appliqué' : 'Aperçu (rien n’est encore enregistré)' }}</h2>
          <p><strong>{{ resume() }}</strong> — {{ r.lignes }} ligne(s)</p>
          @for (a of r.avertissements; track a) { <p class="adm-alerte">{{ a }}</p> }
          @if (!r.applique) {
            <div class="adm-actions">
              <button biBouton type="button" [chargement]="envoi()" [disabled]="r.creees + r.modifiees === 0" (click)="appliquer()">
                Appliquer ({{ r.creees + r.modifiees }} ligne(s))
              </button>
              <span>Les {{ r.erreurs }} ligne(s) en erreur seront ignorées.</span>
            </div>
          }
        </div>

        <div class="adm-tableau-conteneur">
          @for (l of r.details; track l.ligne) {
            <article class="adm-carte ligne">
              <div class="ligne__tete">
                <span>Ligne {{ l.ligne }} · <span class="adm-mono">{{ l.sku }}</span> · {{ l.produit }}</span>
                <span class="etat etat--{{ l.statut }}">{{ libelles[l.statut] }}</span>
              </div>
              @if (l.erreur) { <p class="adm-erreur" role="alert">{{ l.erreur }}</p> }
              @if (l.changements.length) {
                <ul class="changements">
                  @for (c of l.changements; track c.champ) {
                    <li><strong>{{ c.champ }}</strong> :
                      @if (c.avant !== null) { <span class="avant">{{ c.avant }}</span> → }
                      {{ c.apres }}
                    </li>
                  }
                </ul>
              }
            </article>
          }
        </div>
      }
    </section>
  `,
})
export class ImportCatalogue {
  private readonly api = inject(ApiAdminService);

  protected readonly libelles = LIBELLES_STATUTS_IMPORT;
  protected readonly fichier = signal<File | null>(null);
  protected readonly rapport = signal<RapportImport | null>(null);
  protected readonly resume = computed(() => (this.rapport() ? resumeImport(this.rapport()!) : ''));
  protected readonly erreur = signal<string | null>(null);
  protected readonly message = signal<string | null>(null);
  protected readonly envoi = signal(false);
  protected readonly exportEnCours = signal(false);

  constructor() {
    inject(SeoService).definirPage({ titre: 'Import et export CSV', indexable: false });
  }

  protected choisir(evenement: Event): void {
    const choisi = (evenement.target as HTMLInputElement).files?.[0] ?? null;
    this.rapport.set(null);
    this.message.set(null);
    const probleme = choisi ? verifierFichierImport(choisi) : null;
    this.erreur.set(probleme);
    this.fichier.set(probleme ? null : choisi);
  }

  protected async exporter(): Promise<void> {
    this.exportEnCours.set(true);
    this.erreur.set(null);
    try {
      await this.api.telecharger('/api/admin/produits/export.csv', undefined, 'catalogue.csv');
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.exportEnCours.set(false);
    }
  }

  private corps(empreinte?: string): FormData {
    const corps = new FormData();
    corps.append('fichier', this.fichier()!);
    if (empreinte) corps.append('empreinte', empreinte);
    return corps;
  }

  protected async apercu(): Promise<void> {
    if (!this.fichier() || this.envoi()) return;
    this.envoi.set(true);
    this.erreur.set(null);
    this.message.set(null);
    try {
      this.rapport.set(await this.api.post<RapportImport>('/api/admin/produits/import/apercu', this.corps()));
    } catch (e) {
      this.rapport.set(null);
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.envoi.set(false);
    }
  }

  protected async appliquer(): Promise<void> {
    const vu = this.rapport();
    if (!this.fichier() || !vu || this.envoi()) return;
    this.envoi.set(true);
    this.erreur.set(null);
    try {
      const fait = await this.api.post<RapportImport>('/api/admin/produits/import/appliquer', this.corps(vu.empreinte));
      this.rapport.set(fait);
      this.message.set(`Import terminé : ${resumeImport(fait)}.`);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    } finally {
      this.envoi.set(false);
    }
  }
}
