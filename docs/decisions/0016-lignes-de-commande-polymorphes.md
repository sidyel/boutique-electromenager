# ADR 0016 — Lignes de commande de plusieurs natures

- Statut : accepté (E2, base posée par la migration V45). Valable pour E2 (installation), E3 (packs) et E4 (devis).

## Contexte
L'installation, le supplément de déplacement (une fois par visite, rattaché à aucun produit), les packs mêlant produits et
prestations (E3) et les lignes libres des devis (E4) ne sont pas des produits. Une table dédiée rattachée à une ligne de
produit n'en couvre aucun, et obligerait factures, avoirs, PDF, e-mails, tableau de bord et exports à additionner
plusieurs sources.

## Décision
`ligne_commande` reçoit un **type** : `PRODUIT`, `PRESTATION`, `SUPPLEMENT`, `FRAIS` (déplacement du technicien : la
livraison n'en fait pas partie, elle garde son traitement) et `LIBRE`.

1. **Variante** obligatoire si et seulement si le type est `PRODUIT` (CHECK en base).
2. **Ligne liée** (`ligne_liee_id`) : une prestation ou un supplément peut désigner la ligne de produit qu'il concerne.
   Même commande, imposé en base (`UNIQUE (commande_id, id)` et clé étrangère composite) ; de type `PRODUIT`, vérifié
   dans le modèle (`LigneCommande`) et testé.
3. **Un seul filtre par usage** : stock, réservations, flux publicitaires, retours de produits, statistiques de ventes
   par produit ne prennent que les lignes `PRODUIT` (`Commande.lignesProduit()`, ou `type = 'PRODUIT'` en SQL).
   Factures, avoirs, PDF, e-mails, totaux, chiffre d'affaires et exports traitent tous les types. Chaque lecture le
   déclare par un commentaire `type-ligne: produit|tous` ; `CouvertureTypeLigneTest` fait échouer la suite si une
   lecture (SQL natif, JPQL, méthode dérivée, Specification, parcours de `getLignes()`) ne le fait pas.
4. **Valeurs figées** : chaque ligne porte son libellé, son prix unitaire, sa quantité et son taux de TVA (`taux_tva_bp`)
   au moment de la commande. Un changement de tarif dans l'admin ne touche ni les commandes ni les factures. Une facture
   reprend le taux figé sur les lignes, sauf si le vendeur n'est plus assujetti : elle ne porte alors aucune TVA.
   La référence au catalogue de prestations (`prestation_id`, facultative, pour les statistiques) arrive en E2a.
5. **Factures** : `PRODUIT` devient `ARTICLE` (nom inchangé pour les factures déjà émises) ; `PRESTATION`, `SUPPLEMENT`,
   `FRAIS`, `LIBRE` portent leur nom. Aucune ligne de facture existante n'est modifiée. Une prestation se rembourse par
   un avoir ordinaire.
6. **Remises** : codes promo et remises ne s'appliquent qu'aux lignes `PRODUIT`, sauf mention explicite sur le code.
   Le plafond du paiement à la livraison et les contrôles de montant portent sur le total de la commande, tous types.
7. **Suivi publicitaire** : seules les lignes `PRODUIT` sont envoyées comme articles (`item_id` = SKU des flux) ; les
   prestations comptent dans la valeur de l'achat.

## Déploiement (règle 12)
La migration n'ajoute que des colonnes à valeur par défaut ; l'ancienne version continue d'écrire des lignes `PRODUIT`.
En revanche, **une version qui crée des lignes d'un autre type ne se lit correctement que par une version qui les
comprend** : la version portant V45 doit donc être **déployée en production avant** toute version qui crée des lignes non
`PRODUIT`, ou au moins être la version de repli. Sinon un retour arrière tomberait sur un code qui suppose une variante
sur chaque ligne et échouerait sur les commandes contenant une prestation.
