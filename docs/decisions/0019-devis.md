# 0019 — Devis (E4)

Statut : en cours (phase E4). Décisions du propriétaire : 9 points ; ci-dessous la façon de les appliquer et les choix
qu'ils ne tranchaient pas.

## Demande
- `demande_devis` : projet, dimensions ou volume, usage, température, zone et adresse, délai, coordonnées (téléphone
  obligatoire, e-mail facultatif : sans e-mail, pas d'accusé de réception). Champ piège et limite par IP et par téléphone.
- Photos : la demande est enregistrée d'abord, puis chaque photo part par un envoi signé, **non public**
  (`…/electromenager/devis`). Une photo qui échoue ne fait pas perdre la demande.
- Un produit `sur_devis` n'a pas de prix affiché, ne va ni au panier, ni dans un pack, ni dans les flux publicitaires ;
  sa fiche et la catégorie des chambres froides mènent au formulaire.

## Devis
- Tables `devis` et `ligne_devis`, distinctes des commandes : tout (libellé, prix, TVA) est copié à la saisie.
- Numéro `DEV-2026-000001` (même compteur annuel que les factures), version à part : `-v2`, `-v3`. Modifier un devis
  envoyé crée la version suivante en brouillon et **retire tout de suite** la précédente de l'acceptation.
- Statuts : `BROUILLON`, `ENVOYE`, `ACCEPTE`, `REFUSE`, `EXPIRE` ; une version remplacée garde son statut et porte
  `remplace_le`. Valide jusqu'à la fin du dernier jour (heure de Dakar), expiration par tâche planifiée.
- Lien client `/mon-devis/{jeton}` : signé (HMAC, comme les rendez-vous), non devinable, masqué dans les journaux. Après
  la fin de validité, il ne montre plus le devis (sauf s'il a été accepté). Une ancienne version reste lisible, marquée
  « remplacée ».
- `Lead` : envoyé par le pixel (avec consentement, via `SuiviService`), comme les autres événements hors achat.

## Commande issue d'un devis
- Mode de paiement `SUR_DEVIS`. La commande naît `EN_ATTENTE_CONFIRMATION`, **sans expiration**. Elle est confirmée à
  l'enregistrement de l'acompte (ou à la main) : c'est à ce moment que part le `Purchase`, jamais à l'acceptation.
- Stock : réservé ligne par ligne à l'acceptation. Une ligne sans stock suffisant reste « à réserver » (alerte), ne bloque
  pas l'acceptation, mais bloque l'expédition et la livraison tant qu'elle n'est pas réservée.
- Règlements (`reglement_commande`) : acompte et solde saisis par l'administrateur (second facteur, journal d'audit). À
  l'installation, le technicien encaisse le **reste dû** (même caisse qu'en E2c).

## Installation et visite technique
- La durée de pose est saisie sur le devis, en demi-journées (1 à 20). Au-delà de 2, le rendez-vous couvre des jours
  ouvrés consécutifs (`date_fin_rdv`) et occupe chaque jour en entier.
- La visite technique a sa propre table (`visite_technique`) : elle n'a pas de commande. Elle compte dans la capacité de
  la zone et dans l'agenda du technicien, et apparaît dans son espace.
- Visite payante et déductible : le montant réglé est repris en règlement de la commande, sans ligne négative.

## À valider
- **Comptable** : pièce à émettre pour une visite payante non déductible (ou un devis refusé) ; traitement de l'acompte
  (facture d'acompte ou non). Aujourd'hui seule la facture à la livraison est émise.
- Retour arrière : une version précédente de l'application ne sait pas lire une commande `SUR_DEVIS`.

## Conversions publicitaires (V55)

- **Lead** : envoyé par le pixel et par l'API Conversions, avec le même `event_id` (`devis-{référence}`) pour que Meta n'en
  compte qu'un ; seulement avec le consentement publicitaire, lu par le serveur dans le cookie du bandeau.
- La demande garde son origine publicitaire (`demande_devis.origine`) ; la commande issue du devis la reprend. Le
  consentement donné à la demande ou à l'acceptation suffit, sauf refus exprimé à l'acceptation.
- **Google** : les commandes sur devis confirmées (acompte reçu) sont dans le fichier d'import des conversions hors ligne,
  avec le total de la commande ; le navigateur n'émet plus d'achat pour elles (double compte). L'âge du clic (90 jours) est
  compté depuis la demande.
- `gbraid` et `wbraid` : une ligne sans `gclid` ajoute les colonnes `GBRAID` et `WBRAID` au fichier. Google ne documente pas
  le nom de ces colonnes pour l'import par fichier : **à vérifier au premier import réel**.
