# ADR 0010 : conversions envoyées par le serveur (API Conversions de Meta, import Google Ads)

Date : 2026-12-04 (phase 7c). Complète l'ADR 0008 §10.

## Documentation officielle lue le 2026-12-04

Meta :

- https://developers.facebook.com/docs/marketing-api/conversions-api/using-the-api
- https://developers.facebook.com/docs/marketing-api/conversions-api/parameters/server-event
- https://developers.facebook.com/docs/marketing-api/conversions-api/parameters/customer-information-parameters
- https://developers.facebook.com/docs/marketing-api/conversions-api/parameters/custom-data
- https://developers.facebook.com/docs/marketing-api/conversions-api/deduplicate-pixel-and-server-events
- https://developers.facebook.com/docs/marketing-api/conversions-api/get-started
- https://developers.facebook.com/docs/marketing-api/conversions-api/verifying-setup
- https://developers.facebook.com/docs/marketing-api/conversions-api/support
- https://developers.facebook.com/docs/graph-api/guides/error-handling
- https://developers.facebook.com/docs/graph-api/changelog

Google :

- https://support.google.com/google-ads/answer/7014069 (import par fichier, par identifiant de clic)
- https://support.google.com/google-ads/answer/2998031 (conversions hors ligne)
- https://support.google.com/google-ads/answer/13321563 (erreurs d'import)
- https://support.google.com/google-ads-data-manager/answer/14184381 (préparation des données, Data Manager)

## Faits retenus (Meta)

- `POST https://graph.facebook.com/{version}/{pixel}/events` ; dernière version au 2026-12-04 : **v27.0**
  (réglable : `META_GRAPH_VERSION`). Jeton en champ de formulaire, comme dans l'exemple officiel, jamais dans
  l'adresse (elle finit dans des journaux). Mode test : champ `test_event_code`, à retirer en production.
- Requis : `event_name`, `event_time` (secondes), `user_data`, `action_source` ; pour `website` :
  `event_source_url` et `client_user_agent`.
- **`event_time` de plus de 7 jours : Meta refuse toute la requête.** Un événement par requête, et abandon avant
  l'envoi au-delà de 7 jours moins une heure.
- Hachage SHA-256 après normalisation : `em` (espaces retirés, minuscules) ; `ph` (chiffres seuls, indicatif
  compris : `221771234567`) ; `fn`, `ln` (minuscules, sans ponctuation, accents gardés en UTF-8) ; `ct`
  (minuscules, sans ponctuation, caractères spéciaux ni espaces) ; `country` (`sn`) ; `external_id` (conseillé :
  `client-{id}` pour un compte, rien pour un invité). **Jamais hachés** : adresse IP, agent du navigateur, `fbp`,
  `fbc`. La normalisation Google diffère (points de Gmail, « + » du téléphone) : méthodes séparées dans
  `HachageConversion`.
- Dédoublonnage : même `event_id` **et** même `event_name` que le pixel, dans les 48 heures.
- Erreurs temporaires (codes 1, 2, 4, 17, 341, 368 de l'API Graph), 5xx, délais dépassés : réessai.

## Décisions

1. **Deux temps par une tâche périodique** (chaque minute), sans accroche sur les changements de statut :
   inscription dans `journal_conversion` des ventes dues (historique des statuts), puis envoi. La contrainte unique
   `(plateforme, id_evenement)` rend l'inscription idempotente ; une ligne est réservée avant l'envoi. Un arrêt de
   l'application ne perd rien (les 7 derniers jours sont rattrapés).
2. **Paiement en ligne** : `Purchase` à la confirmation du paiement (passage à `PAYEE`), `event_id =
   achat-{numero}`, le même que le pixel. **Paiement à la livraison** : `Purchase` au passage à `LIVREE`,
   `event_time` = heure de la livraison. Le navigateur n'envoie rien dans ce cas.
3. `action_source = website` (la commande vient du site), `event_source_url = {site}/commande` (jamais l'adresse de
   suivi, qui porte un jeton). Sans agent de navigateur enregistré : `system_generated`.
4. **Consentement** : seulement si la commande porte `consentement_publicitaire` (choix au moment de la commande).
   Un retrait ultérieur dans le navigateur n'annule pas l'envoi d'une commande déjà passée.
5. **Réessais** : 1 min, 5 min, 15 min, 1 h, 3 h, 6 h, 12 h puis chaque jour ; 12 essais au plus. Erreurs d'accès
   (jeton, droits) réessayées elles aussi : corriger le jeton suffit. Refus définitif (paramètre invalide) :
   `ABANDONNEE`.
6. **Aucune donnée personnelle** dans le journal d'administration ni dans les journaux applicatifs : la charge est
   reconstruite à chaque essai et jamais enregistrée ; la réponse de Meta est réduite au statut, aux codes et à
   l'identifiant de trace, avec masquage.
7. **Activation** : jeton `META_CAPI_JETON_ACCES` **et** pixel des paramètres du site (le même que le navigateur).

## Devise de secours (complément à la validation de la 7c)

- `XOF` reste la devise par défaut. Un réglage par régie (Paramètres, Suivi publicitaire) permet d'envoyer en
  **euros** si Meta ou Google refusait le XOF. Un réglage par régie : refuser l'une ne dégrade pas les rapports de
  l'autre. Parité fixe **1 € = 655,957 XOF**.
- Conversion de chaque montant (total, livraison, prix unitaires), arrondie au centime le plus proche : même
  formule en Java (`DevisePublicite`) et dans le navigateur (`convertirMontant`), mêmes valeurs testées. La somme des
  articles arrondis peut différer du total de quelques centimes ; le total est converti directement depuis les FCFA.
- Meta : pixel **et** API Conversions suivent le même réglage (dédoublonnage cohérent). Google : `dataLayer`
  (Analytics, Ads) et fichier d'import.
- **Les flux produits, la boutique, le JSON-LD et les factures restent en XOF** : le prix d'un flux doit être celui
  de la page produit.
- Au changement de la devise de Meta, les conversions abandonnées après un refus (moins de 7 jours) sont remises en
  file.
- Une valeur de conversion en euros suppose, dans Google Ads, une action de conversion qui accepte la devise de
  l'événement (réglage « utiliser des valeurs différentes pour chaque conversion »).

## Alerte sur les échecs

- Toutes les 15 minutes : des conversions Meta inscrites depuis plus de N heures (réglable, 6 par défaut, 1 à 168)
  et toujours pas parties, ou abandonnées après essai, déclenchent un e-mail à `EMAIL_ALERTES` (sans adresse : ligne
  `ALERTE_ADMIN` dans les journaux) avec les nombres et le plus ancien envoi (numéro de commande, date).
- **Au plus un e-mail par période de N heures** (heure du dernier envoi dans la table `etat_alerte`). Une ligne
  abandonnée n'est signalée qu'une fois.
- Compteur « Conversions publicitaires en échec » au tableau de bord (administration).

## Import Google Ads (manuel)

- Fichier CSV : ligne `Parameters:TimeZone=Africa/Dakar`, puis `Google Click ID,Conversion Name,Conversion
  Time,Conversion Value,Conversion Currency,Order ID,Ad User Data,Ad Personalization` ; dates
  `yyyy-MM-dd HH:mm:ss` ; consentement `Granted`.
- Seulement les ventes **à la livraison** livrées sur la période (les paiements en ligne sont déjà comptés par la
  balise Google), avec `gclid`, consentement, commande de moins de 90 jours (Google ne garde pas le clic au-delà).
- Nom de la conversion réglable (Paramètres, Suivi publicitaire), à écrire exactement comme dans Google Ads
  (action de source « importation depuis des clics »). Export réservé à l'administration, code TOTP, journalisé.

## Non vérifié (à contrôler à la création des comptes)

- Corps de la réponse de succès de l'API Conversions (`events_received`, `fbtrace_id`) : non décrit sur les pages
  lues ; le code ne dépend que du statut HTTP. La forme des erreurs est celle, générale, de l'API Graph.
- `XOF` n'est cité nommément ni par Meta ni par Google (code ISO 4217 valide).
- **Google qualifie l'import par fichier d'« hérité » (legacy)** et recommande Data Manager ; la migration annoncée
  au 15 juin 2026 vise l'API Google Ads. Vérifier dans le compte que l'import par fichier est proposé, et utiliser
  le bouton « Aperçu » avant « Appliquer ».
- Aucun modèle CSV public par identifiant de clic n'a été trouvé en téléchargement : comparer l'en-tête au modèle
  proposé dans le compte. Place exacte de la ligne `Parameters` : d'après les exemples, avant l'en-tête.
