# ADR 0017 — Version de repli avant de créer des techniciens

- Statut : accepté (E2c, 2026-12-10). Complète l'ADR 0016 et l'ADR 0012 §8.

## Contexte
La règle 12 garantit que l'ancienne version fonctionne sur le **schéma** migré : V50 et V51 n'ajoutent que des colonnes et
des tables, et la contrainte des rôles est élargie. Elle ne garantit pas que l'ancienne version sache lire les **données**
que la nouvelle écrit. Deux données posent problème avec V50 :

1. **`utilisateur.role = 'TECHNICIEN'`.** L'ancienne énumération `Role` n'a pas cette valeur. La liste de l'équipe
   (`findByRoleNot(CLIENT)`) charge tous les comptes internes : elle échoue dès qu'un seul technicien existe.
2. **Deux lignes dans `facture` pour une même commande** (facture complémentaire, `complementaire = true`). L'ancien
   `FactureDepot.trouverParCommande` attend au plus une ligne : le téléchargement de la facture par le client, les
   documents de la commande, la régularisation des écarts et l'e-mail de facture échouent pour cette commande.

Aucune colonne n'est en cause : l'ancienne version ignore les colonnes et tables ajoutées.

La production n'a encore rien reçu (le workflow « Déploiement » construit les images sans serveur configuré).

## Décision
Même règle que l'ADR 0016 : **la version qui porte V50 doit être la version de repli avant que des techniciens soient
créés**. Une facture complémentaire ne naît que d'une intervention : bloquer les comptes technicien couvre les deux cas.

Elle est imposée, pas seulement écrite :

1. `deployer.sh` note dans l'état de l'environnement `REPLI_MIGRATION`, la dernière migration de la version de repli
   (celle qu'on vient de quitter ; au premier déploiement, la version elle-même, faute de repli).
2. Le backend refuse d'inviter un technicien, ou de donner ce rôle, tant que `REPLI_MIGRATION` est inférieure à 50
   (`VERSION_DE_REPLI_INSUFFISANTE`). Hors du serveur la variable est vide : aucun blocage.
3. `garde-repli.sh` refuse tout déploiement ou retour arrière vers une version qui ne sait pas lire les données présentes
   (V45 : lignes autres que des produits ; V50 : techniciens ou factures complémentaires). En cas de doute (base
   illisible), rien n'est fait.

Essai : `infra/serveur/essai/essai-garde-repli.sh` (CI, pull requests).

## Conséquences
- Sur un serveur qui sert une version antérieure à V50, il faut **deux déploiements** avant de créer le premier
  technicien : la version qui porte V50, puis une autre.
- Une restauration de sauvegarde reste le seul moyen de revenir plus loin, avec perte des données écrites depuis.
- Tout nouveau palier (valeur ou forme de donnée illisible par l'ancienne version) s'ajoute à `PALIERS_REPLI`.
