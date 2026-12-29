import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';

import { lireErreur } from '../../noyau/auth/erreurs-api';
import { SessionService } from '../../noyau/auth/session.service';
import { ParametresSiteService } from '../../noyau/donnees/parametres-site.service';
import { SeoService } from '../../noyau/seo/seo.service';
import { Bouton } from '../../partage/composants/bouton/bouton';
import { PrixFcfaPipe } from '../../partage/pipes/prix-fcfa.pipe';
import { ApiAdminService } from '../noyau/api-admin.service';
import { EditeurRiche } from './editeur-riche';
import { RetraitProduit } from './retrait-produit';
import {
  ClasseLivraison,
  DefinitionCaracteristique,
  EtatProduit,
  LIBELLES_CLASSES_LIVRAISON,
  LIBELLES_ETATS,
  LONGUEURS_GOOGLE,
  PrestationProposable,
  ProduitDetail,
  Referentiel,
  VarianteDetail,
  apercuGoogle,
  avertissementPuissance,
  corpsInstallation,
  grouper,
  slugDepuis,
  valeursInapplicables,
  valeursPourEnvoi,
  valeurInstallation,
} from './modeles-produit';

interface Formulaire {
  nom: string;
  slug: string;
  marqueId: number | null;
  categorieId: number | null;
  etat: EtatProduit;
  garantieMois: string;
  gtin: string;
  mpn: string;
  descriptionCourte: string;
  descriptionLongue: string;
  misEnAvant: boolean;
  metaTitre: string;
  metaDescription: string;
  classeLivraison: ClasseLivraison | '';
  prestationId: number | null;
  installationObligatoire: boolean;
  surDevis: boolean;
}

/** Variante en cours d'édition : les nombres restent des textes tant que la personne tape. */
interface VarianteEdition {
  id: number;
  sku: string;
  libelle: string;
  prix: string;
  prixBarre: string;
  actif: boolean;
  seuilAlerte: string;
  poidsGrammes: string;
  quantiteMax: string;
  gtin: string;
  mpn: string;
  /** Valeurs propres à la variante, par identifiant de définition ; vide = comme le produit. */
  valeurs: Record<number, string | undefined>;
  classeLivraison: ClasseLivraison | '';
  /** « PRODUIT », « AUCUNE » ou l'identifiant d'une prestation. */
  installation: string;
  surCommande: boolean;
  delaiSurCommande: string;
  origine: VarianteDetail;
}

const VIDE: Formulaire = {
  nom: '',
  slug: '',
  marqueId: null,
  categorieId: null,
  etat: 'NEUF',
  garantieMois: '12',
  gtin: '',
  mpn: '',
  descriptionCourte: '',
  descriptionLongue: '',
  misEnAvant: false,
  metaTitre: '',
  metaDescription: '',
  classeLivraison: '',
  prestationId: null,
  installationObligatoire: false,
  surDevis: false,
};

function entierOuNull(texte: string): number | null {
  const propre = texte.replace(/\s/g, '');
  return propre === '' ? null : Number(propre);
}

/**
 * Fiche produit du back-office : création (brouillon), modification, publication, retrait, suppression et duplication.
 * Aperçu Google en direct, caractéristiques selon la catégorie, éditeur de description léger, variantes avec SKU figé et
 * prix réservé à l'administration. Un produit modifié entre-temps par quelqu'un d'autre n'est jamais écrasé (409).
 */
@Component({
  selector: 'bi-fiche-produit-admin',
  imports: [FormsModule, RouterLink, Bouton, EditeurRiche, PrixFcfaPipe, RetraitProduit],
  changeDetection: ChangeDetectionStrategy.OnPush,
  styleUrl: '../admin.scss',
  styles: `
    .grille { display: grid; grid-template-columns: minmax(0, 1fr); gap: var(--espace-3); }
    .bloc { display: flex; flex-direction: column; gap: var(--espace-3); margin-block: var(--espace-4); }
    .bloc > h2 { margin: 0; }
    .compteur { font-size: var(--taille-petite, 0.875rem); color: var(--couleur-texte-secondaire); }
    .compteur--long { color: var(--couleur-alerte); font-weight: 600; }
    .compteur--trop { color: var(--couleur-promo); font-weight: 700; }
    .google { border: 1px solid var(--couleur-bordure); border-radius: var(--rayon-sm); padding: var(--espace-3); background: var(--couleur-surface); }
    .google__titre { color: var(--couleur-apercu-google); font-size: 1.125rem; margin: 0; overflow-wrap: anywhere; }
    .google__url { color: var(--couleur-succes); font-size: var(--taille-petite, 0.875rem); margin: 0; overflow-wrap: anywhere; }
    .google__desc { color: var(--couleur-texte-secondaire); margin: var(--espace-1) 0 0; overflow-wrap: anywhere; }
    .case { display: flex; gap: var(--espace-2); align-items: center; min-height: 2.75rem; }
    .case input { width: 1.5rem; height: 1.5rem; }
    .variante { display: flex; flex-direction: column; gap: var(--espace-3); }
    .variante__grille { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--espace-3); }
    .variante__grille .large { grid-column: 1 / -1; }
    .variante__actions { display: flex; flex-wrap: wrap; gap: var(--espace-3); justify-content: space-between; }
    .propres summary { display: flex; align-items: center; min-height: 2.75rem; cursor: pointer; font-weight: 600; }
    .fige { color: var(--couleur-texte-secondaire); font-size: var(--taille-petite, 0.875rem); }
    .mono { font-family: var(--police-mono); }
    .barre-actions { position: sticky; bottom: 0; z-index: 5; display: flex; flex-wrap: wrap; gap: var(--espace-2); padding: var(--espace-3); background: var(--couleur-surface); border-top: 1px solid var(--couleur-bordure); margin-inline: calc(var(--espace-3) * -1); }
    .modale { position: fixed; inset: 0; z-index: var(--z-modale, 100); display: grid; place-items: center; padding: var(--espace-4); background: rgb(0 0 0 / 0.5); }
    .modale__boite { width: min(32rem, 100%); max-height: 90dvh; overflow: auto; }
    .modale__boite h2 { overflow-wrap: anywhere; }
    .liste-manques { margin: 0; padding-inline-start: var(--espace-5); }
    @media (min-width: 48rem) {
      .grille--2 { grid-template-columns: repeat(2, minmax(0, 1fr)); }
      .variante__grille { grid-template-columns: repeat(4, minmax(0, 1fr)); }
      .barre-actions { margin-inline: 0; }
    }
  `,
  template: `
    <section class="conteneur adm-page">
      <p><a routerLink="/admin/produits">← Tous les produits</a></p>
      <h1 class="adm-titre">{{ produit() ? produit()!.nom : 'Nouveau produit' }}</h1>

      @if (message()) { <p class="adm-info" role="status">{{ message() }}</p> }
      @if (erreur()) {
        <p class="adm-erreur" role="alert">{{ erreur() }}
          @if (conflit()) { <button biBouton type="button" variante="secondaire" (click)="recharger()">Recharger la fiche</button> }
        </p>
      }

      @if (produit(); as p) {
        <p>
          <strong>{{ p.retire ? 'Retiré' : p.actif ? 'Publié' : 'Masqué' }}</strong>
          · {{ p.variantes.length }} variante(s) · {{ p.nombreImages }} image(s)
          @if (p.prixMinimum !== null) { · dès {{ p.prixMinimum | prixFcfa }} }
          · <a [routerLink]="['/admin/produits', p.id, 'medias']">Photos et vidéos</a>
        </p>
        @if (!p.actif && !p.retire) {
          @if (p.manques.length) {
            <div class="adm-alerte" role="status">
              <strong>Pour publier ce produit, il manque :</strong>
              <ul class="liste-manques">@for (m of p.manques; track m) { <li>{{ m }}</li> }</ul>
            </div>
          }
        }
      }

      <form (ngSubmit)="enregistrer()" class="adm-formulaire">
        <div class="bloc adm-carte">
          <h2>Identité</h2>
          <label class="adm-etiquette">Nom du produit
            <input class="adm-saisie" name="nom" required maxlength="200" autocomplete="off" [ngModel]="f().nom" (ngModelChange)="changerNom($event)" />
          </label>
          <label class="adm-etiquette">Adresse de la page (slug)
            <input class="adm-saisie mono" name="slug" maxlength="220" autocomplete="off" autocapitalize="none" [ngModel]="f().slug" (ngModelChange)="changerSlug($event)" />
            @if (produit() && f().slug !== produit()!.slug) {
              <span class="compteur">L'ancienne adresse redirigera vers la nouvelle (redirection 301) si le produit a déjà été publié.</span>
            }
          </label>
          <div class="grille grille--2">
            <label class="adm-etiquette">Marque
              <select class="adm-saisie" name="marque" required [ngModel]="f().marqueId" (ngModelChange)="maj('marqueId', $event)">
                <option [ngValue]="null" disabled>Choisir…</option>
                @for (m of referentiel()?.marques ?? []; track m.id) { <option [ngValue]="m.id">{{ m.nom }}</option> }
              </select>
            </label>
            <label class="adm-etiquette">Catégorie
              <select class="adm-saisie" name="categorie" required [ngModel]="f().categorieId" (ngModelChange)="changerCategorie($event)">
                <option [ngValue]="null" disabled>Choisir…</option>
                @for (c of referentiel()?.categories ?? []; track c.id) { <option [ngValue]="c.id">{{ c.chemin }}</option> }
              </select>
            </label>
          </div>
          @if (perimees().length) {
            <div class="adm-alerte" role="alert">
              <strong>Ces caractéristiques ne s'appliquent pas à la nouvelle catégorie :</strong> {{ perimees().join(', ') }}.
              Elles seront retirées à l'enregistrement.
            </div>
          }
          <div class="grille grille--2">
            <label class="adm-etiquette">État
              <select class="adm-saisie" name="etat" [ngModel]="f().etat" (ngModelChange)="maj('etat', $event)">
                @for (e of etats; track e[0]) { <option [value]="e[0]">{{ e[1] }}</option> }
              </select>
            </label>
            <label class="adm-etiquette">Classe de livraison (exigée pour publier)
              <select class="adm-saisie" name="classeLivraison" [ngModel]="f().classeLivraison" (ngModelChange)="maj('classeLivraison', $event)">
                <option value="">À choisir</option>
                @for (c of classes; track c.code) { <option [value]="c.code">{{ c.libelle }}</option> }
              </select>
            </label>
            <label class="adm-etiquette">Installation proposée
              <select class="adm-saisie" name="prestationId" [ngModel]="f().prestationId" (ngModelChange)="maj('prestationId', $event)">
                <option [ngValue]="null">Aucune installation</option>
                @for (pr of prestations(); track pr.id) { <option [ngValue]="pr.id">{{ pr.nom }} ({{ pr.prix }} F)</option> }
              </select>
            </label>
            @if (f().prestationId !== null) {
              <label class="adm-etiquette">
                <span><input type="checkbox" name="installationObligatoire" [ngModel]="f().installationObligatoire" (ngModelChange)="maj('installationObligatoire', $event)" /> Installation obligatoire pour ce produit</span>
              </label>
            }
            <label class="adm-etiquette">
              <span><input type="checkbox" name="surDevis" [ngModel]="f().surDevis" (ngModelChange)="maj('surDevis', $event)" /> Vendu sur devis (ni prix ni panier)</span>
            </label>
            <label class="adm-etiquette">Garantie (mois)
              <input class="adm-saisie" name="garantie" inputmode="numeric" autocomplete="off" [ngModel]="f().garantieMois" (ngModelChange)="maj('garantieMois', $event)" />
            </label>
            <label class="adm-etiquette">GTIN / code-barres (8 à 14 chiffres)
              <input class="adm-saisie mono" name="gtin" inputmode="numeric" maxlength="14" autocomplete="off" [ngModel]="f().gtin" (ngModelChange)="maj('gtin', $event)" />
            </label>
            <label class="adm-etiquette">Référence fabricant (MPN)
              <input class="adm-saisie mono" name="mpn" maxlength="70" autocomplete="off" [ngModel]="f().mpn" (ngModelChange)="maj('mpn', $event)" />
            </label>
          </div>
          <label class="case"><input type="checkbox" name="avant" [ngModel]="f().misEnAvant" (ngModelChange)="maj('misEnAvant', $event)" /> Mettre en avant sur l'accueil</label>
        </div>

        <div class="bloc adm-carte">
          <h2>Descriptions</h2>
          <label class="adm-etiquette">Description courte (cartes et résultats)
            <textarea class="adm-saisie" name="courte" rows="3" maxlength="500" [ngModel]="f().descriptionCourte" (ngModelChange)="maj('descriptionCourte', $event)"></textarea>
            <span class="compteur">{{ f().descriptionCourte.length }} / 500</span>
          </label>
          <div class="adm-etiquette">Description détaillée
            <bi-editeur-riche etiquette="Description détaillée" [valeur]="f().descriptionLongue" (valeurChange)="maj('descriptionLongue', $event)" />
            <span class="compteur">Le texte est nettoyé à l'enregistrement : seuls gras, listes, intertitres, liens et tableaux simples sont conservés.</span>
          </div>
        </div>

        <div class="bloc adm-carte">
          <h2>Référencement Google</h2>
          <label class="adm-etiquette">Titre pour Google (facultatif : sinon le nom du produit)
            <input class="adm-saisie" name="metaTitre" maxlength="70" autocomplete="off" [ngModel]="f().metaTitre" (ngModelChange)="maj('metaTitre', $event)" />
            <span class="compteur" [class.compteur--long]="google().etatTitre === 'long'" [class.compteur--trop]="google().etatTitre === 'trop'">
              Titre affiché : {{ google().longueurTitre }} caractères (conseillé : {{ limites.titre.conseille }} au plus)
              @if (google().etatTitre !== 'ok') { — Google risque de couper la fin du titre. }
            </span>
          </label>
          <label class="adm-etiquette">Description pour Google (facultatif : sinon la description courte)
            <textarea class="adm-saisie" name="metaDescription" rows="3" maxlength="170" [ngModel]="f().metaDescription" (ngModelChange)="maj('metaDescription', $event)"></textarea>
            <span class="compteur" [class.compteur--long]="google().etatDescription === 'long'" [class.compteur--trop]="google().etatDescription === 'trop'">
              {{ google().longueurDescription }} caractères (conseillé : {{ limites.description.conseille }} au plus)
              @if (google().etatDescription !== 'ok') { — le texte sera coupé dans les résultats. }
              @if (google().descriptionDeSecours) { — repris de la description courte. }
              @if (!google().description) { — vide : Google choisira un extrait au hasard. }
            </span>
          </label>
          <div class="google" aria-label="Aperçu du résultat Google">
            <p class="google__titre">{{ google().titre }}</p>
            <p class="google__url">{{ google().adresse }}</p>
            <p class="google__desc">{{ google().description || 'Aucune description.' }}</p>
          </div>
        </div>

        @if (groupes().length) {
          <div class="bloc adm-carte">
            <h2>Caractéristiques techniques</h2>
            @for (g of groupes(); track g.groupe) {
              <fieldset class="adm-carte">
                <legend>{{ g.groupe }}</legend>
                <div class="grille grille--2">
                  @for (d of g.definitions; track d.id) {
                    <label class="adm-etiquette">{{ d.libelle }}@if (d.unite) { ({{ d.unite }}) }
                      @switch (d.type) {
                        @case ('BOOLEEN') {
                          <select class="adm-saisie" [name]="'car' + d.id" [ngModel]="valeurs()[d.id] ?? ''" (ngModelChange)="majValeur(d.id, $event)">
                            <option value="">Non renseigné</option>
                            <option value="true">Oui</option>
                            <option value="false">Non</option>
                          </select>
                        }
                        @case ('LISTE') {
                          @if (d.options?.length) {
                            <select class="adm-saisie" [name]="'car' + d.id" [ngModel]="valeurs()[d.id] ?? ''" (ngModelChange)="majValeur(d.id, $event)">
                              <option value="">Non renseigné</option>
                              @for (o of d.options; track o) { <option [value]="o">{{ o }}</option> }
                            </select>
                          } @else {
                            <input class="adm-saisie" [name]="'car' + d.id" maxlength="255" autocomplete="off" [attr.list]="'sug' + d.id" [ngModel]="valeurs()[d.id] ?? ''" (ngModelChange)="majValeur(d.id, $event)" />
                            <datalist [id]="'sug' + d.id">@for (s of d.suggestions; track s) { <option [value]="s"></option> }</datalist>
                          }
                        }
                        @case ('NOMBRE') {
                          <input class="adm-saisie mono" [name]="'car' + d.id" inputmode="decimal" autocomplete="off" [ngModel]="valeurs()[d.id] ?? ''" (ngModelChange)="majValeur(d.id, $event)" />
                        }
                        @default {
                          <input class="adm-saisie" [name]="'car' + d.id" maxlength="255" autocomplete="off" [attr.list]="'sug' + d.id" [ngModel]="valeurs()[d.id] ?? ''" (ngModelChange)="majValeur(d.id, $event)" />
                          <datalist [id]="'sug' + d.id">@for (s of d.suggestions; track s) { <option [value]="s"></option> }</datalist>
                        }
                      }
                    </label>
                  }
                </div>
              </fieldset>
            }
          </div>
        }

        <div class="barre-actions">
          <button biBouton type="submit" [chargement]="envoi()">{{ produit() ? 'Enregistrer les modifications' : 'Créer le brouillon' }}</button>
          @if (produit(); as p) {
            @if (!p.retire) {
              @if (p.actif) {
                <button biBouton type="button" variante="contour" (click)="action('masquer')">Masquer</button>
              } @else {
                <button biBouton type="button" variante="secondaire" [disabled]="p.manques.length > 0" (click)="action('publier')">Publier</button>
              }
            }
            <button biBouton type="button" variante="contour" (click)="ouvrirDuplication()">Dupliquer</button>
            @if (administration()) {
              @if (!p.retire) { <button biBouton type="button" variante="contour" (click)="confirmation.set('retirer')">Retirer du catalogue</button> }
              @if (!p.dejaCommande) { <button biBouton type="button" variante="danger" (click)="confirmation.set('supprimer')">Supprimer tout le produit</button> }
            }
          }
        </div>
      </form>

      @if (produit(); as p) {
        <h2>Variantes et prix</h2>
        @if (!administration()) {
          <p class="adm-alerte">Les prix et la publication des variantes sont réservés à l'administration. Le stock se règle dans les mouvements de stock.</p>
        }
        @for (v of variantes(); track v.id) {
          <article class="adm-carte variante">
            <div class="variante__grille">
              <label class="adm-etiquette large">SKU
                @if (v.origine.skuFige) {
                  <input class="adm-saisie mono" [name]="'sku' + v.id" [value]="v.sku" disabled />
                  <span class="fige">Figé : la variante est {{ v.origine.raisonSkuFige }}. Ce code sert d'identifiant dans les flux Google et Meta, le suivi publicitaire et les factures.</span>
                } @else {
                  <input class="adm-saisie mono" [name]="'sku' + v.id" maxlength="64" autocomplete="off" autocapitalize="characters" [(ngModel)]="v.sku" />
                }
              </label>
              <label class="adm-etiquette large">Libellé
                <input class="adm-saisie" [name]="'lib' + v.id" maxlength="150" autocomplete="off" [(ngModel)]="v.libelle" />
              </label>
              <label class="adm-etiquette">Prix (FCFA)
                <input class="adm-saisie mono" [name]="'prix' + v.id" inputmode="numeric" autocomplete="off" [disabled]="!administration()" [(ngModel)]="v.prix" />
              </label>
              <label class="adm-etiquette">Prix barré (FCFA)
                <input class="adm-saisie mono" [name]="'barre' + v.id" inputmode="numeric" autocomplete="off" [disabled]="!administration()" [(ngModel)]="v.prixBarre" />
              </label>
              <label class="adm-etiquette">Stock (lecture seule)
                <input class="adm-saisie mono" [name]="'stock' + v.id" [value]="v.origine.stock" disabled />
              </label>
              <label class="adm-etiquette">Seuil d'alerte
                <input class="adm-saisie mono" [name]="'seuil' + v.id" inputmode="numeric" autocomplete="off" [(ngModel)]="v.seuilAlerte" />
              </label>
              <label class="adm-etiquette">Poids (g)
                <input class="adm-saisie mono" [name]="'poids' + v.id" inputmode="numeric" autocomplete="off" [(ngModel)]="v.poidsGrammes" />
              </label>
              <label class="adm-etiquette">Quantité max par commande
                <input class="adm-saisie mono" [name]="'qmax' + v.id" inputmode="numeric" autocomplete="off" [(ngModel)]="v.quantiteMax" />
              </label>
              <label class="adm-etiquette large">GTIN de cette variante (facultatif)
                <input class="adm-saisie mono" [name]="'gtin' + v.id" inputmode="numeric" maxlength="14" autocomplete="off" [placeholder]="p.gtin ? 'Celui du produit : ' + p.gtin : '8 à 14 chiffres'" [(ngModel)]="v.gtin" />
              </label>
              <label class="adm-etiquette large">MPN de cette variante (facultatif)
                <input class="adm-saisie mono" [name]="'mpn' + v.id" maxlength="70" autocomplete="off" [placeholder]="p.mpn ? 'Celui du produit : ' + p.mpn : 'Référence fabricant'" [(ngModel)]="v.mpn" />
              </label>
              <label class="adm-etiquette large">Classe de livraison de cette variante
                <select class="adm-saisie" [name]="'classe' + v.id" [(ngModel)]="v.classeLivraison">
                  <option value="">Celle du produit</option>
                  @for (c of classes; track c.code) { <option [value]="c.code">{{ c.libelle }}</option> }
                </select>
              </label>
              <label class="adm-etiquette large">Installation de cette variante
                @if (administration()) {
                  <select class="adm-saisie" [name]="'installation' + v.id" [(ngModel)]="v.installation">
                    <option value="PRODUIT">Celle du produit</option>
                    @for (pr of prestations(); track pr.id) { <option [value]="'' + pr.id">{{ pr.nom }} ({{ pr.prix }} F)</option> }
                    @if (prestationPropreInactive(v); as inactive) {
                      <option [value]="'' + inactive.id">{{ inactive.nom }} (désactivée : plus proposée)</option>
                    }
                    <option value="AUCUNE">Sans installation (pas proposée en ligne)</option>
                  </select>
                } @else {
                  <input class="adm-saisie" [name]="'installation' + v.id" [value]="libelleInstallation(v)" disabled />
                }
                @if (avertissementInstallation(v); as avertissement) {
                  <span class="adm-alerte" role="status">{{ avertissement }}</span>
                }
                @if (v.origine.installation && !v.origine.installation.active && v.origine.installation.mode !== 'AUCUNE') {
                  <span class="fige">Aucune installation active : elle n'est pas proposée en ligne pour cette variante.</span>
                }
              </label>
              <label class="case"><input type="checkbox" [name]="'actif' + v.id" [disabled]="!administration()" [(ngModel)]="v.actif" /> Variante en vente</label>
              <label class="case large"><input type="checkbox" [name]="'surcommande' + v.id" [disabled]="!administration()" [(ngModel)]="v.surCommande" />
                Vendre sur commande quand le stock manque</label>
              @if (v.surCommande) {
                <label class="adm-etiquette">Délai après l'acompte (jours, 1 à 90)
                  <input class="adm-saisie mono" [name]="'delaisc' + v.id" inputmode="numeric" autocomplete="off" [disabled]="!administration()"
                    [attr.aria-describedby]="'aide-sc' + v.id" [(ngModel)]="v.delaiSurCommande" />
                </label>
                <p class="adm-aide large" [id]="'aide-sc' + v.id">En stock, la variante se vend normalement. Sans stock, elle se commande
                  sans payer, l'équipe vérifie chez le fournisseur, puis le client verse l'acompte. Rien ne change tant que la vente sur
                  commande n'est pas activée dans les paramètres du site.</p>
              }
            </div>
            @if (definitions().length) {
              <details class="propres">
                <summary>Caractéristiques propres à cette variante ({{ nombrePropres(v) }})</summary>
                <p class="fige">Remplissez seulement ce qui change d'une variante à l'autre (puissance, capacité…). Le reste vient de la fiche du produit.</p>
                <div class="grille grille--2">
                  @for (d of definitions(); track d.id) {
                    <label class="adm-etiquette">{{ d.libelle }}@if (d.unite) { ({{ d.unite }}) }
                      @if (d.type === 'BOOLEEN') {
                        <select class="adm-saisie" [name]="'var' + v.id + '-' + d.id" [(ngModel)]="v.valeurs[d.id]">
                          <option [ngValue]="undefined">Comme le produit</option>
                          <option value="true">Oui</option>
                          <option value="false">Non</option>
                        </select>
                      } @else if (d.type === 'LISTE' && d.options?.length) {
                        <select class="adm-saisie" [name]="'var' + v.id + '-' + d.id" [(ngModel)]="v.valeurs[d.id]">
                          <option [ngValue]="undefined">Comme le produit</option>
                          @for (o of d.options; track o) { <option [value]="o">{{ o }}</option> }
                        </select>
                      } @else {
                        <input class="adm-saisie" [class.mono]="d.type === 'NOMBRE'" [name]="'var' + v.id + '-' + d.id" maxlength="255" autocomplete="off" [attr.inputmode]="d.type === 'NOMBRE' ? 'decimal' : null" placeholder="Comme le produit" [(ngModel)]="v.valeurs[d.id]" />
                      }
                    </label>
                  }
                </div>
              </details>
            }
            @if (refusVariante(); as r) {
              @if (r.varianteId === v.id) {
                <div class="adm-alerte" role="alert">
                  <p>{{ r.message }}</p>
                  @if (r.desactivable) {
                    <button biBouton type="button" variante="contour" [chargement]="enregistrementVariante() === v.id" (click)="desactiverVariante(v)">Désactiver cette variante</button>
                  }
                </div>
              }
            }
            <div class="variante__actions">
              <button biBouton type="button" variante="secondaire" [chargement]="enregistrementVariante() === v.id" (click)="enregistrerVariante(v)">Enregistrer cette variante</button>
              @if (administration()) {
                <button biBouton type="button" variante="danger" (click)="demanderSuppressionVariante(v)">Supprimer cette variante</button>
              }
            </div>
          </article>
        }
        @if (administration()) {
          <form class="adm-carte adm-formulaire" (ngSubmit)="ajouterVariante()">
            <h3>Ajouter une variante</h3>
            <p class="fige">Elle est créée masquée, avec un stock de 0 : le stock arrive par les mouvements de stock.</p>
            <label class="adm-etiquette">SKU (ne pourra plus changer une fois commandé ou publié)
              <input class="adm-saisie mono" name="nouveauSku" maxlength="64" autocomplete="off" autocapitalize="characters" required [(ngModel)]="nouvelle.sku" />
            </label>
            <label class="adm-etiquette">Libellé (par exemple « 1,5 CV (12 000 BTU) »)
              <input class="adm-saisie" name="nouveauLibelle" maxlength="150" autocomplete="off" required [(ngModel)]="nouvelle.libelle" />
            </label>
            <label class="adm-etiquette">Prix (FCFA)
              <input class="adm-saisie mono" name="nouveauPrix" inputmode="numeric" autocomplete="off" required [(ngModel)]="nouvelle.prix" />
            </label>
            <div><button biBouton type="submit" variante="secondaire">Ajouter la variante</button></div>
          </form>
        }
      }

      @if (confirmation() === 'supprimer') {
        <div class="modale" role="dialog" aria-modal="true" aria-labelledby="titre-confirmation">
          <div class="adm-carte modale__boite">
            <h2 id="titre-confirmation">Supprimer définitivement ?</h2>
            <p>Le produit, ses variantes, ses caractéristiques et ses photos (y compris sur Cloudinary) seront effacés. Un code d'authentification vous sera demandé. Cette action est irréversible.</p>
            <div class="adm-actions">
              <button biBouton type="button" variante="danger" [chargement]="envoi()" (click)="confirmer('supprimer')">Confirmer</button>
              <button biBouton type="button" variante="fantome" (click)="confirmation.set(null)">Annuler</button>
            </div>
          </div>
        </div>
      }

      @if (suppressionVariante(); as v) {
        <div class="modale" role="dialog" aria-modal="true" aria-labelledby="titre-suppression-variante">
          <div class="adm-carte modale__boite">
            <h2 id="titre-suppression-variante">Supprimer la variante <span class="mono">{{ v.origine.sku }}</span> ?</h2>
            <p>Seule cette variante (« {{ v.origine.libelle }} ») est effacée ; le produit et ses autres variantes restent. Ses photos restent sur le produit. Un code d'authentification vous sera demandé. Cette action est irréversible.</p>
            <p class="fige">Elle est refusée si la variante a déjà servi (commande, stock, devis, pack, panier récent) : vous pourrez alors la désactiver.</p>
            <div class="adm-actions">
              <button biBouton type="button" variante="danger" [chargement]="envoi()" (click)="supprimerVariante(v)">Supprimer {{ v.origine.sku }}</button>
              <button biBouton type="button" variante="fantome" (click)="suppressionVariante.set(null)">Annuler</button>
            </div>
          </div>
        </div>
      }

      @if (confirmation() === 'retirer') {
        <bi-retrait-produit [produitId]="produit()!.id" [nom]="produit()!.nom" (retire)="apresRetrait($event)" (annule)="confirmation.set(null)" />
      }

      @if (duplication(); as d) {
        <div class="modale" role="dialog" aria-modal="true" aria-labelledby="titre-duplication">
          <form class="adm-carte adm-formulaire modale__boite" (ngSubmit)="dupliquer()">
            <h2 id="titre-duplication">Dupliquer ce produit</h2>
            <p class="fige">La copie est un brouillon : mêmes descriptions et caractéristiques, sans photos ni avis. Chaque variante demande un nouveau SKU.</p>
            <label class="adm-etiquette">Nom de la copie
              <input class="adm-saisie" name="dupNom" required maxlength="200" autocomplete="off" [(ngModel)]="d.nom" />
            </label>
            @for (s of d.skus; track s.varianteId) {
              <label class="adm-etiquette">Nouveau SKU pour « {{ s.libelle }} »
                <input class="adm-saisie mono" [name]="'dupSku' + s.varianteId" required maxlength="64" autocomplete="off" autocapitalize="characters" [(ngModel)]="s.sku" />
              </label>
            }
            <div class="adm-actions">
              <button biBouton type="submit" [chargement]="envoi()">Créer la copie</button>
              <button biBouton type="button" variante="fantome" (click)="duplication.set(null)">Annuler</button>
            </div>
          </form>
        </div>
      }
    </section>
  `,
})
export class FicheProduitAdmin {
  /** Identifiant dans l'adresse ; absent pour « Nouveau produit ». */
  readonly id = input<string | undefined>(undefined);

  private readonly api = inject(ApiAdminService);
  private readonly routeur = inject(Router);
  private readonly session = inject(SessionService);
  private readonly site = inject(ParametresSiteService);
  private readonly seo = inject(SeoService);

  protected readonly etats = Object.entries(LIBELLES_ETATS);
  protected readonly limites = LONGUEURS_GOOGLE;

  protected readonly f = signal<Formulaire>({ ...VIDE });
  protected readonly valeurs = signal<Record<number, string | undefined>>({});
  protected readonly produit = signal<ProduitDetail | null>(null);
  protected readonly referentiel = signal<Referentiel | null>(null);
  /** Prestations actives proposables ; vide pour qui n'administre pas le catalogue (la valeur actuelle est conservée). */
  protected readonly prestations = signal<PrestationProposable[]>([]);
  /** Toutes les prestations, actives ou non : nom d'une prestation propre désactivée, plages de puissance. */
  private readonly toutesPrestations = signal<PrestationProposable[]>([]);
  protected readonly definitions = signal<DefinitionCaracteristique[]>([]);
  protected readonly variantes = signal<VarianteEdition[]>([]);
  protected readonly perimees = signal<string[]>([]);
  protected readonly erreur = signal<string | null>(null);
  protected readonly message = signal<string | null>(null);
  protected readonly conflit = signal(false);
  protected readonly envoi = signal(false);
  protected readonly enregistrementVariante = signal<number | null>(null);
  protected readonly confirmation = signal<'retirer' | 'supprimer' | null>(null);
  /** Variante dont la suppression attend confirmation. */
  protected readonly suppressionVariante = signal<VarianteEdition | null>(null);
  /** Suppression refusée : motifs du serveur, et désactivation proposée sauf pour la dernière variante en vente. */
  protected readonly refusVariante = signal<{ varianteId: number; message: string; desactivable: boolean } | null>(null);
  protected readonly duplication = signal<{ nom: string; skus: { varianteId: number; libelle: string; sku: string }[] } | null>(null);
  protected nouvelle = { sku: '', libelle: '', prix: '' };
  protected readonly classes = (Object.keys(LIBELLES_CLASSES_LIVRAISON) as ClasseLivraison[]).map((code) => ({
    code,
    libelle: LIBELLES_CLASSES_LIVRAISON[code],
  }));

  protected readonly administration = computed(() => ['ADMIN', 'SUPER_ADMIN'].includes(this.session.utilisateur()?.role ?? ''));
  protected readonly groupes = computed(() => grouper(this.definitions()));
  protected readonly google = computed(() => {
    const f = this.f();
    return apercuGoogle(f, this.site.nomSite(), this.seo.urlSite());
  });

  private slugModifie = false;
  /** Libellés de toutes les définitions déjà vues : pour nommer les valeurs qui ne s'appliquent plus. */
  private readonly libelles = new Map<number, string>();

  constructor() {
    this.seo.definirPage({ titre: 'Fiche produit', indexable: false });
    effect(() => {
      const id = this.id();
      void this.initialiser(id ? Number(id) : null);
    });
  }

  /** Hors du chemin critique : la fiche s'ouvre sans attendre la liste des prestations. */
  private async chargerPrestations(): Promise<void> {
    try {
      const toutes = await this.api.get<PrestationProposable[]>('/api/admin/prestations');
      this.toutesPrestations.set(toutes);
      this.prestations.set(toutes.filter((x) => x.actif));
    } catch {
      this.prestations.set([]);
    }
  }

  private async initialiser(id: number | null): Promise<void> {
    this.erreur.set(null);
    try {
      this.referentiel.set(await this.api.get<Referentiel>('/api/admin/produits/referentiel'));
      void this.chargerPrestations();
      if (id === null) {
        this.produit.set(null);
        this.f.set({ ...VIDE });
        this.valeurs.set({});
        this.definitions.set([]);
        this.variantes.set([]);
        this.slugModifie = false;
        return;
      }
      await this.charger(id);
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  private async charger(id: number): Promise<void> {
    const p = await this.api.get<ProduitDetail>(`/api/admin/produits/${id}`);
    await this.definirCategorie(p.categorieId);
    this.appliquer(p);
  }

  private appliquer(p: ProduitDetail): void {
    this.produit.set(p);
    this.slugModifie = true;
    this.f.set({
      nom: p.nom,
      slug: p.slug,
      marqueId: p.marqueId,
      categorieId: p.categorieId,
      etat: p.etat,
      garantieMois: String(p.garantieMois),
      gtin: p.gtin ?? '',
      mpn: p.mpn ?? '',
      descriptionCourte: p.descriptionCourte ?? '',
      descriptionLongue: p.descriptionLongue ?? '',
      misEnAvant: p.misEnAvant,
      metaTitre: p.metaTitre ?? '',
      metaDescription: p.metaDescription ?? '',
      classeLivraison: p.classeLivraison ?? '',
      prestationId: p.prestationId ?? null,
      installationObligatoire: p.installationObligatoire ?? false,
      surDevis: p.surDevis ?? false,
    });
    const valeurs: Record<number, string | undefined> = {};
    for (const v of p.caracteristiques) valeurs[v.definitionId] = v.valeur;
    this.valeurs.set(valeurs);
    this.perimees.set([]);
    this.variantes.set(p.variantes.map((v) => this.enEdition(v)));
    this.seo.definirPage({ titre: p.nom, indexable: false });
  }

  private enEdition(v: VarianteDetail): VarianteEdition {
    return {
      id: v.id,
      sku: v.sku,
      libelle: v.libelle,
      prix: String(v.prix),
      prixBarre: v.prixBarre === null ? '' : String(v.prixBarre),
      actif: v.actif,
      seuilAlerte: String(v.seuilAlerte),
      poidsGrammes: v.poidsGrammes === null ? '' : String(v.poidsGrammes),
      quantiteMax: v.quantiteMax === null ? '' : String(v.quantiteMax),
      gtin: v.gtin ?? '',
      mpn: v.mpn ?? '',
      valeurs: Object.fromEntries(v.caracteristiques.map((c) => [c.definitionId, c.valeur])),
      classeLivraison: v.classeLivraison ?? '',
      installation: valeurInstallation(v.installation),
      surCommande: v.surCommande ?? false,
      delaiSurCommande: v.delaiSurCommandeJours == null ? '' : String(v.delaiSurCommandeJours),
      origine: v,
    };
  }

  private async definirCategorie(categorieId: number): Promise<void> {
    const defs = await this.api.get<DefinitionCaracteristique[]>('/api/admin/produits/definitions', { categorieId: String(categorieId) });
    for (const d of defs) this.libelles.set(d.id, d.libelle);
    this.definitions.set(defs);
  }

  // ------------------------------------------------------------------------------------------ saisie

  protected maj<K extends keyof Formulaire>(champ: K, valeur: Formulaire[K]): void {
    this.f.update((f) => ({ ...f, [champ]: valeur }));
  }

  protected changerNom(nom: string): void {
    this.maj('nom', nom);
    if (!this.slugModifie) this.maj('slug', slugDepuis(nom));
  }

  protected changerSlug(slug: string): void {
    this.slugModifie = true;
    this.maj('slug', slug);
  }

  protected majValeur(id: number, valeur: string): void {
    this.valeurs.update((v) => ({ ...v, [id]: valeur }));
  }

  protected async changerCategorie(categorieId: number | null): Promise<void> {
    this.maj('categorieId', categorieId);
    if (categorieId === null) return;
    try {
      await this.definirCategorie(categorieId);
      const inapplicables = valeursInapplicables(this.valeurs(), this.definitions());
      this.perimees.set(inapplicables.map((id) => this.libelles.get(id) ?? `n° ${id}`));
    } catch (e) {
      this.erreur.set(lireErreur(e).message);
    }
  }

  // ------------------------------------------------------------------------------------------ enregistrement

  private corps(): Record<string, unknown> {
    const f = this.f();
    const p = this.produit();
    const garantie = entierOuNull(f.garantieMois);
    return {
      nom: f.nom.trim(),
      slug: f.slug.trim() || null,
      marqueId: f.marqueId,
      categorieId: f.categorieId,
      descriptionCourte: f.descriptionCourte.trim() || null,
      descriptionLongue: f.descriptionLongue.trim() || null,
      etat: f.etat,
      garantieMois: garantie ?? 0,
      gtin: f.gtin.trim() || null,
      mpn: f.mpn.trim() || null,
      misEnAvant: f.misEnAvant,
      metaTitre: f.metaTitre.trim() || null,
      metaDescription: f.metaDescription.trim() || null,
      classeLivraison: f.classeLivraison || null,
      prestationId: f.prestationId,
      installationObligatoire: f.prestationId !== null && f.installationObligatoire,
      surDevis: f.surDevis,
      caracteristiques: valeursPourEnvoi(this.valeurs(), this.definitions()),
      version: p ? p.version : null,
    };
  }

  protected async enregistrer(): Promise<void> {
    if (this.envoi()) return;
    const f = this.f();
    if (!f.nom.trim() || f.marqueId === null || f.categorieId === null) {
      this.erreur.set('Le nom, la marque et la catégorie sont obligatoires.');
      return;
    }
    this.envoi.set(true);
    this.erreur.set(null);
    this.message.set(null);
    this.conflit.set(false);
    try {
      const p = this.produit();
      if (p) {
        this.appliquer(await this.api.put<ProduitDetail>(`/api/admin/produits/${p.id}`, this.corps()));
        this.message.set('Modifications enregistrées.');
      } else {
        const cree = await this.api.post<ProduitDetail>('/api/admin/produits', this.corps());
        this.message.set('Brouillon créé : ajoutez les variantes et les photos, puis publiez.');
        await this.routeur.navigate(['/admin/produits', cree.id]);
      }
    } catch (e) {
      this.signalerErreur(e);
    } finally {
      this.envoi.set(false);
    }
  }

  private signalerErreur(e: unknown): void {
    const err = lireErreur(e);
    this.erreur.set(err.message);
    this.conflit.set(err.code === 'MODIFICATION_CONCURRENTE');
  }

  protected async recharger(): Promise<void> {
    const p = this.produit();
    if (!p) return;
    this.erreur.set(null);
    this.conflit.set(false);
    try {
      await this.charger(p.id);
      this.message.set('Fiche rechargée avec la dernière version.');
    } catch (e) {
      this.signalerErreur(e);
    }
  }

  protected async action(nom: 'publier' | 'masquer'): Promise<void> {
    const p = this.produit();
    if (!p || this.envoi()) return;
    this.envoi.set(true);
    this.erreur.set(null);
    try {
      this.appliquer(await this.api.post<ProduitDetail>(`/api/admin/produits/${p.id}/${nom}`));
      this.message.set(nom === 'publier' ? 'Produit publié.' : 'Produit masqué.');
    } catch (e) {
      this.signalerErreur(e);
    } finally {
      this.envoi.set(false);
    }
  }

  protected async confirmer(_action: 'supprimer'): Promise<void> {
    const p = this.produit();
    if (!p || this.envoi()) return;
    this.envoi.set(true);
    this.erreur.set(null);
    try {
      await this.api.supprimer(`/api/admin/produits/${p.id}`);
      this.confirmation.set(null);
      await this.routeur.navigate(['/admin/produits']);
    } catch (e) {
      this.confirmation.set(null);
      this.signalerErreur(e);
    } finally {
      this.envoi.set(false);
    }
  }

  /** Le produit vient d'être retiré depuis la fenêtre de retrait (avec ou sans remplaçant). */
  protected apresRetrait(detail: ProduitDetail): void {
    this.appliquer(detail);
    this.message.set(detail.remplacantId === null
      ? 'Produit retiré du catalogue.'
      : 'Produit retiré du catalogue : ses adresses redirigent vers son remplaçant.');
    this.confirmation.set(null);
  }

  // ------------------------------------------------------------------------------------------ variantes

  /** Prestation propre désactivée : affichée pour ne pas perdre la valeur actuelle, mais plus proposable. */
  protected prestationPropreInactive(v: VarianteEdition): PrestationProposable | null {
    const id = v.origine.installation?.mode === 'PRESTATION' ? v.origine.installation.prestationId : null;
    if (id === null) return null;
    if (this.prestations().some((p) => p.id === id)) return null;
    return this.toutesPrestations().find((p) => p.id === id) ?? { id, nom: `Prestation n° ${id}`, prix: 0, actif: false, puissanceCvMin: null, puissanceCvMax: null };
  }

  /** Libellé du réglage actuel, pour qui ne peut pas le changer. */
  protected libelleInstallation(v: VarianteEdition): string {
    const i = v.origine.installation;
    if (!i || i.mode === 'PRODUIT') return 'Celle du produit';
    if (i.mode === 'AUCUNE') return 'Sans installation (pas proposée en ligne)';
    return this.toutesPrestations().find((p) => p.id === i.prestationId)?.nom ?? `Prestation n° ${i.prestationId}`;
  }

  /** La puissance de la variante (caractéristique « puissance_cv ») sort-elle de la plage de la prestation choisie ? */
  protected avertissementInstallation(v: VarianteEdition): string | null {
    if (v.installation === 'AUCUNE') return null;
    const id = v.installation === 'PRODUIT' ? this.f().prestationId : Number(v.installation);
    const prestation = this.toutesPrestations().find((p) => p.id === id);
    const definition = this.definitions().find((d) => d.cle === 'puissance_cv');
    const puissance = definition ? (v.valeurs[definition.id] || this.valeurs()[definition.id]) : undefined;
    return avertissementPuissance(puissance, prestation);
  }

  protected nombrePropres(v: VarianteEdition): number {
    return Object.values(v.valeurs).filter((valeur) => (valeur ?? '').trim() !== '').length;
  }

  protected async enregistrerVariante(v: VarianteEdition): Promise<void> {
    const p = this.produit();
    if (!p || this.enregistrementVariante() !== null) return;
    const corps: Record<string, unknown> = {
      libelle: v.libelle.trim(),
      seuilAlerte: entierOuNull(v.seuilAlerte),
      poidsGrammes: entierOuNull(v.poidsGrammes),
      quantiteMax: entierOuNull(v.quantiteMax),
      gtin: v.gtin.trim() || null,
      mpn: v.mpn.trim() || null,
      classeLivraison: v.classeLivraison || null,
    };
    // Sans définitions chargées, ne rien envoyer : une liste vide effacerait les valeurs
    if (this.definitions().length) corps['caracteristiques'] = valeursPourEnvoi(v.valeurs, this.definitions());
    if (!v.origine.skuFige && v.sku.trim() !== v.origine.sku) corps['sku'] = v.sku.trim();
    if (this.administration()) {
      corps['prix'] = entierOuNull(v.prix);
      corps['prixBarre'] = entierOuNull(v.prixBarre);
      corps['actif'] = v.actif;
      // Envoyée seulement si elle change : ce que paie le client, journalisé avec l'ancienne valeur
      if (v.installation !== valeurInstallation(v.origine.installation)) corps['installation'] = corpsInstallation(v.installation);
      const delai = entierOuNull(v.delaiSurCommande);
      if (v.surCommande !== (v.origine.surCommande ?? false) || delai !== (v.origine.delaiSurCommandeJours ?? null)) {
        corps['surCommande'] = v.surCommande;
        if (v.surCommande || delai !== null) corps['delaiSurCommandeJours'] = delai;
      }
    }
    this.enregistrementVariante.set(v.id);
    this.erreur.set(null);
    this.message.set(null);
    try {
      await this.api.patch(`/api/admin/produits/${p.id}/variantes/${v.id}`, corps);
      await this.charger(p.id);
      this.message.set(`Variante « ${v.libelle} » enregistrée.`);
    } catch (e) {
      this.signalerErreur(e);
    } finally {
      this.enregistrementVariante.set(null);
    }
  }

  protected demanderSuppressionVariante(v: VarianteEdition): void {
    this.refusVariante.set(null);
    this.suppressionVariante.set(v);
  }

  protected async supprimerVariante(v: VarianteEdition): Promise<void> {
    const p = this.produit();
    if (!p || this.envoi()) return;
    this.envoi.set(true);
    this.erreur.set(null);
    this.message.set(null);
    try {
      await this.api.supprimer(`/api/admin/variantes/${v.id}`);
      this.suppressionVariante.set(null);
      await this.charger(p.id);
      this.message.set(`Variante « ${v.origine.sku} » supprimée.`);
    } catch (e) {
      this.suppressionVariante.set(null);
      const err = lireErreur(e);
      if (err.code === 'VARIANTE_NON_SUPPRIMABLE') {
        const corps = (e instanceof HttpErrorResponse ? e.error : null) as { desactivable?: unknown } | null;
        this.refusVariante.set({ varianteId: v.id, message: err.message, desactivable: corps?.desactivable === true });
      } else {
        this.signalerErreur(e);
      }
    } finally {
      this.envoi.set(false);
    }
  }

  /** Proposée après un refus de suppression : la variante n'est plus vendue, son historique reste. */
  protected async desactiverVariante(v: VarianteEdition): Promise<void> {
    const p = this.produit();
    if (!p || this.enregistrementVariante() !== null) return;
    this.enregistrementVariante.set(v.id);
    this.erreur.set(null);
    try {
      await this.api.patch(`/api/admin/variantes/${v.id}`, { actif: false });
      this.refusVariante.set(null);
      await this.charger(p.id);
      this.message.set(`Variante « ${v.origine.sku} » désactivée : elle n'est plus vendue.`);
    } catch (e) {
      this.signalerErreur(e);
    } finally {
      this.enregistrementVariante.set(null);
    }
  }

  protected async ajouterVariante(): Promise<void> {
    const p = this.produit();
    if (!p) return;
    this.erreur.set(null);
    try {
      await this.api.post(`/api/admin/produits/${p.id}/variantes`, {
        sku: this.nouvelle.sku.trim(),
        libelle: this.nouvelle.libelle.trim(),
        prix: entierOuNull(this.nouvelle.prix),
      });
      this.nouvelle = { sku: '', libelle: '', prix: '' };
      await this.charger(p.id);
      this.message.set('Variante ajoutée (masquée, stock à 0).');
    } catch (e) {
      this.signalerErreur(e);
    }
  }

  // ------------------------------------------------------------------------------------------ duplication

  protected ouvrirDuplication(): void {
    const p = this.produit();
    if (!p) return;
    this.duplication.set({
      nom: `Copie de ${p.nom}`.slice(0, 200),
      skus: p.variantes.map((v) => ({ varianteId: v.id, libelle: v.libelle, sku: '' })),
    });
  }

  protected async dupliquer(): Promise<void> {
    const p = this.produit();
    const d = this.duplication();
    if (!p || !d || this.envoi()) return;
    this.envoi.set(true);
    this.erreur.set(null);
    try {
      const copie = await this.api.post<ProduitDetail>(`/api/admin/produits/${p.id}/dupliquer`, {
        nom: d.nom.trim(),
        slug: slugDepuis(d.nom),
        variantes: d.skus.map((s) => ({ varianteId: s.varianteId, sku: s.sku.trim() })),
      });
      this.duplication.set(null);
      await this.routeur.navigate(['/admin/produits', copie.id]);
    } catch (e) {
      this.duplication.set(null);
      this.signalerErreur(e);
    } finally {
      this.envoi.set(false);
    }
  }
}
