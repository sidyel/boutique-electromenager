# ADR 0011 : flux produits Google Merchant Center et Meta

Date : 2026-12-04 (phase 7d).

## À savoir avant d'ouvrir les comptes

**Le Sénégal ne figure pas dans la liste des pays cibles des annonces Shopping et des fiches gratuites** sur les deux
pages officielles de Google lues le 2026-12-04 (tableau des pays et devises, page « pays non pris en charge »), et
aucune ne cite le XOF. Le Sénégal n'apparaît que dans la liste d'un complément (disponibilité et prix régionaux), qui
ne vaut pas pays cible ; des sources tierces disent le contraire. Il faut donc **vérifier dans un compte Merchant
Center (Informations sur l'entreprise, pays)** avant de compter sur Google Shopping. Le flux Google est prêt si le
pays est proposé ; les campagnes sur le réseau de recherche et Performance Max sans flux ne sont pas concernées. Pour
Meta, la prise en charge du Sénégal et du XOF n'a pas pu être vérifiée.

## Pages officielles lues

Google :

- https://support.google.com/merchants/answer/7052112 (spécification ; lue en partie, le reste résumé)
- https://support.google.com/merchants/answer/160589 (RSS 2.0)
- https://support.google.com/merchants/answer/6324371 (price), /6324471 (sale_price), /6324350 (image_link),
  /6324478 (identifier_exists), /6324436 (google_product_category), /6324351 (brand), /6324461 (gtin),
  /6324482 (mpn), /6324507 (item_group_id), /6324406 (product_type), /6324416 (link), /6324484 (shipping)
- https://support.google.com/merchants/answer/160637 (pays et devises), /12472394 (pays non pris en charge),
  /16782229 (disponibilité et prix régionaux), /7055540 (conversion de devise)
- https://www.google.com/basepages/producttype/taxonomy-with-ids.fr-FR.txt (taxonomie, version 2021-09-21)

Meta :

- https://developers.facebook.com/docs/commerce-platform/catalog/fields (lue en partie)
- https://developers.facebook.com/docs/marketing-api/catalog/reference (lue en partie)
- https://www.facebook.com/business/help/120325381656392 et /1898524300466211 : **contenu non obtenu**.

## Décisions

| Champ | Valeur | Règle lue (Google / Meta) |
|---|---|---|
| `id` | SKU (= `item_id` et `content_ids` du suivi) | 50 / 100 caractères |
| `item_group_id` | `produit-{id}` | 50 / 100 |
| `title` | marque + nom, + libellé s'il y a plusieurs variantes actives ; 150 | 150 / 200 |
| `description` | description longue en texte brut sans liens, sinon courte ; 5000 | 5000 / 9999, texte brut |
| `link` | `{site}/produit/{slug}?variante={id}` | prix identique à la page |
| `image_link`, `additional_image_link` | photos de la variante puis communes ; Cloudinary `c_pad,b_white,w_1200,h_1200,f_jpg` ; 10 en plus | ≥ 500 × 500 ; JPEG ; 10 / 50 |
| `availability` | Google `in_stock` / `out_of_stock` ; Meta `in stock` / `out of stock` | valeurs différentes |
| `condition` | `new`, `refurbished`, `used` | idem |
| `price`, `sale_price` | prix barré puis prix de vente ; sans prix barré, `price` seul ; `389000 XOF` | `sale_price` < `price` |
| `brand`, `gtin`, `mpn` | GTIN seulement si sa clé de contrôle est juste | |
| `identifier_exists` | `no` seulement sans GTIN ni MPN | « yes » par défaut |
| `google_product_category` | celle de la catégorie, sinon héritée d'un parent | numéro ou chemin exact |
| `product_type` | chemin des catégories | 750 / 1000 |
| livraison | **absente** (décision option c : réglée dans les comptes) | pas exigée pour le Sénégal par Google |

- XML RSS 2.0, espace de noms `g` ; `title`, `description`, `link` sans préfixe (accepté par les deux).
- Exclus : produits masqués ou retirés, variantes inactives, sans prix, ou **sans image Cloudinary** (les images de
  démonstration ne sont jamais diffusées). Un produit en rupture reste, en `out_of_stock`.
- Copie en mémoire, **régénérée toutes les heures** : un changement de prix ou un retrait apparaît au plus une heure
  plus tard. Réponse gzip, ETag par représentation, `Cache-Control: public, max-age=3600`, 304 à la revalidation.
- `X-Robots-Tag: noindex` ; robots.txt de production ne bloque pas `/flux/`. Pas de jeton.
- **`FLUX_ACTIFS`** (faux par défaut) : sinon 404. À n'activer qu'en production, avec `INDEXATION_AUTORISEE=true`
  (les régies visitent les pages produits).
- Les montants restent en XOF, quel que soit le réglage de devise des conversions (ADR 0010) : le prix du flux doit
  être celui de la page.
- Données de démonstration : les catégories Google étaient des libellés absents de la taxonomie ; elles sont
  remplacées par les numéros officiels. Dans l'administration, saisir le numéro.

## GTIN et MPN par variante (V39, 2026-12-04)

- Champs facultatifs sur la variante ; renseignés, ils remplacent ceux du produit, sinon repli sur le produit : flux,
  fiche publique, données structurées, recherche par code-barres au stock. Saisie dans le formulaire de variante et par
  les colonnes CSV `variante_gtin` et `variante_mpn` (une cellule vide laisse la valeur ; on la retire dans la fiche).
- **Un GTIN n'appartient qu'à un produit**, qu'il soit saisi sur le produit ou sur une variante ; les variantes d'un
  même produit peuvent le partager. Un code à 12 chiffres et le même précédé d'un zéro sont identiques.
  Contrôle par l'application (`RegleGtin`, avec verrou), doublé en base entre variantes (contrainte d'exclusion,
  extension `btree_gist`). D'anciens doublons entre produits restent enregistrables tant que le code ne change pas.
- La clé de contrôle n'est pas exigée à la saisie ; un GTIN faux est seulement écarté des flux.

## Validation

- `infra/scripts/valider_flux.py google|meta fichier.xml` contrôle les règles du tableau. Résultat sur les flux de la
  pile locale (44 variantes, images de démonstration remplacées par des adresses de forme Cloudinary le temps de
  l'essai) : 0 erreur ; prix identiques aux données structurées de la page sur les 15 premières lignes.
- Extraits : `docs/echantillons/flux-google-merchant-extrait.xml` et `flux-meta-catalogue-extrait.xml`.
- **Ce n'est pas la validation des régies** : à refaire dans Merchant Center et le Gestionnaire des ventes.

## Limites

- Un SKU de plus de 50 caractères est absent du flux Google (avertissement dans les journaux).
- La spécification Google écrit `in_stock`, son exemple RSS « in stock » : la liste des valeurs a été suivie.
- Meta demande des titres sans majuscules intégrales : dépend de la saisie.
