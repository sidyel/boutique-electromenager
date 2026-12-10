import { httpResource } from '@angular/common/http';
import { Injectable, computed } from '@angular/core';

import { CategorieNoeud, MarqueResume } from '../api/modeles';

/**
 * Ordre alphabétique des noms de marque, sans `localeCompare(…, 'fr')` : son premier appel initialise les données de
 * langue du navigateur (mesuré : 50 à 80 ms sur un téléphone d'entrée de gamme, au démarrage de la page).
 */
function comparerNoms(a: string, b: string): number {
  const x = a.toLowerCase();
  const y = b.toLowerCase();
  return x < y ? -1 : x > y ? 1 : 0;
}

/**
 * Arbre des catégories et marques : méga-menu, tiroir mobile, pied de page, tuiles de l'accueil.
 * Une seule lecture par rendu, partagée (réponses en cache côté API, transfer cache côté navigateur).
 */
@Injectable({ providedIn: 'root' })
export class CatalogueService {
  private readonly ressourceCategories = httpResource<CategorieNoeud[]>(() => '/api/categories');
  private readonly ressourceMarques = httpResource<MarqueResume[]>(() => '/api/marques');
  private readonly ressourcePacks = httpResource<unknown[]>(() => '/api/packs');

  /** Au moins un pack est en vente : le lien « Packs » est proposé dans les menus. */
  readonly aDesPacks = computed(() => this.ressourcePacks.hasValue() && this.ressourcePacks.value().length > 0);

  /** Catégories racines ayant au moins un produit. */
  readonly categories = computed(() =>
    (this.ressourceCategories.hasValue() ? this.ressourceCategories.value() : []).filter(
      (c) => c.nombreProduits > 0,
    ),
  );

  readonly categoriesChargees = computed(
    () => this.ressourceCategories.hasValue() || this.ressourceCategories.error() !== undefined,
  );

  /** Marques ayant des produits, les plus fournies d'abord. */
  readonly marques = computed(() =>
    (this.ressourceMarques.hasValue() ? this.ressourceMarques.value() : [])
      .filter((m) => m.nombreProduits > 0)
      .sort((a, b) => b.nombreProduits - a.nombreProduits || comparerNoms(a.nom, b.nom)),
  );
}
