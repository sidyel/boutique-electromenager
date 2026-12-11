# ADR 0018 — Packs : composition, ventilation du prix, stock et suivi

- Statut : accepté (E3, décisions du propriétaire). Complète l'ADR 0016 (lignes de commande de plusieurs natures).

## Contexte
Un pack réunit des variantes (avec quantités) et des prestations d'installation, à prix fixe. Il doit se vendre comme un
seul article, mais la facture, le stock, les retours et les statistiques travaillent ligne par ligne.

## Décisions

### 1. Modèle
| Table | Rôle |
|---|---|
| `pack`, `element_pack`, `photo_pack` | le catalogue : composition, prix, dates facultatives, durée de visite (1 ou 2 créneaux) |
| `ligne_panier_pack` | un pack dans le panier (un seul article, composition non modifiable) |
| `pack_commande` | le pack commandé : nom, SKU, prix et quantité **figés** |
| `ligne_commande.pack_commande_id` | les lignes PRODUIT et PRESTATION issues du pack (même commande, imposé en base) |
| `ligne_facture.groupe` | en-tête de groupe figé sur la facture et l'avoir |

Les composants sont des lignes ordinaires : réservation, remise en stock, retours, avoirs et statistiques par produit
fonctionnent sans nouveau chemin.

### 2. Ventilation du prix
Pour **un** pack de prix `P`, d'éléments de prix unitaire courant `u` et de quantité `q`, avec `W = Σ u×q` :

1. les éléments sont ordonnés : les produits dans l'ordre de la composition, puis les prestations ;
2. chaque élément sauf le dernier reçoit le prix unitaire `⌊P × u / W⌋` ;
3. le dernier reçoit le reste `R = P − Σ(prix ventilés)`. Si `R` ne se divise pas par sa quantité, **une unité** porte
   la différence : l'élément donne alors deux lignes ;
4. pour `n` packs, les quantités sont multipliées par `n`, les prix unitaires ne changent pas.

La somme des lignes est exactement `n × P` (test sur des compositions tirées au hasard). Les prix unitaires restent des
entiers et la contrainte `total_ligne = prix_unitaire × quantite` reste vraie.

### 3. Disponibilité et stock
Un pack est en vente s'il est actif, dans ses dates, si chaque variante et chaque prestation est active, et si son stock
est positif. Son stock est `min(⌊stock de la variante / quantité dans le pack⌋)`. Il n'est jamais enregistré. Au panier,
la demande d'une même variante est additionnée (article seul et packs) avant de dire la commande possible ; la
réservation à la commande reste la garantie.

### 4. Installation et rendez-vous
Les prestations d'un pack font partie de la composition : elles ne se décochent pas. Une zone sans installation bloque la
commande comme en E2a. Une visite par commande : sa durée est la plus longue entre la durée réglée sur chaque pack avec
installation et celle des prestations achetées hors pack. Un produit à installation obligatoire n'entre dans un pack
qu'avec sa prestation.

### 5. Économie
`Σ(prix courants) − prix du pack`, affichée seulement si elle est positive. Aucun prix barré. Un pack en vente sans
économie est signalé au tableau de bord.

### 6. Codes promo
Un code ne s'applique pas aux packs, sauf s'il porte « autorise les packs ». Un code ciblant des catégories ne
s'applique à un pack que si **tous** ses produits sont dans ces catégories. Le montant minimum se compare au sous-total
entier. L'autorisation est figée sur `pack_commande` : la facture ne répartit la remise que sur les lignes qui y ont droit.

### 7. Suivi et flux
Le pack a son propre SKU, jamais celui d'une variante. Il figure dans les flux actifs, avec son prix, sans prix barré.
Dans les événements (navigateur et API Conversions), un pack est **un seul article** (SKU du pack, quantité) ; la valeur
reste le total de la commande. `CouvertureTypeLigneTest` oblige chaque lecture des lignes de produit à dire si elle
prend les composants ou les packs regroupés.

### 8. Cycle de vie
La désactivation est tracée au journal d'audit. La suppression est refusée dès qu'une commande cite le pack. Un pack
masqué ou hors de ses dates répond 404 ; un ancien slug répond 301.

## Version précédente (règle 12)
V53 n'ajoute que des tables, des colonnes facultatives ou à valeur par défaut, et élargit la contrainte des types de
slug. Aucun palier de repli n'est nécessaire (ADR 0017) : l'ancienne version lit les commandes avec packs (types de ligne
connus). Après un retour arrière, elle ignore les packs des paniers, imprime les factures sans en-tête de groupe,
répartirait la remise d'une commande avec pack sur toutes ses lignes de produit (total inchangé) et enverrait les
composants dans l'événement d'achat.
