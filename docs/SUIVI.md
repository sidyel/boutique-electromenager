# Suivi publicitaire : mise en route pas à pas

Ce guide dit quoi créer, quoi renseigner et comment vérifier que tout fonctionne. Il ne demande aucune
modification du code. Rédigé le 2026-12-04.

> **Libellés des écrans.** Ceux entre guillemets viennent des pages d'aide officielles, souvent lues en anglais :
> l'interface en français peut les traduire. La mention **(non vérifié)** signale un point qu'aucune page officielle
> lue ne confirme : à contrôler à l'écran.

## 1. À savoir avant de dépenser un franc

### Google Shopping : le Sénégal n'est pas un pays cible

D'après les pages officielles de Google ([pays et devises](https://support.google.com/merchants/answer/160637),
[pays non pris en charge](https://support.google.com/merchants/answer/12472394)), le Sénégal n'est pas un pays cible de
Merchant Center pour les annonces Shopping et les fiches gratuites, et le XOF n'y figure pas.
**Vérifiez dans un compte Merchant Center avant de prévoir le moindre budget Shopping.** Le pays choisi à la création
du compte ne se change plus ([démarrage](https://support.google.com/merchants/answer/188924)) : n'en choisissez pas un
autre que le vôtre « pour essayer ». Le flux `/flux/google-merchant.xml` reste prêt pour plus tard.

### Google Ads : les annonces sur le Réseau de Recherche restent utilisables

Elles ne dépendent pas de Merchant Center. Vous pouvez les lancer avec :

- la balise de conversion posée dans Google Tag Manager (paiements en ligne) ;
- le fichier CSV des **ventes à la livraison**, exporté depuis l'administration et importé dans Google Ads.

### Meta : deux points à vérifier à la création du compte

1. **Le catalogue** est-il proposé à votre compte professionnel au Sénégal ? **(non vérifié)**
2. **La devise XOF** est-elle acceptée pour le pixel, l'API Conversions et le catalogue ? **(non vérifié)**

Si le XOF est refusé pour les **conversions** : Paramètres → Suivi publicitaire → Devise « Meta » → Euro. Les montants
envoyés sont convertis à la parité fixe (1 € = 655,957 XOF). Le **catalogue** reste en XOF (son prix doit être celui de
la page) : si Meta refusait le XOF dans le catalogue, il faudrait en reparler, ce réglage n'y change rien.

## 2. Tout ce que vous devez créer et renseigner, dans l'ordre

Dernière colonne : **Oui** = les documents de l'entreprise sont nécessaires ou peuvent être exigés ; « Non » = rien à
fournir à notre connaissance. Sauf lien vers une page officielle, ces réponses ne sont **pas vérifiées** auprès du
fournisseur : l'écran d'inscription fait foi.

| # | À créer ou faire | Ce que vous obtenez, et où le mettre | Documents de l'entreprise ? |
|---|---|---|---|
| 1 | Nom de domaine, serveur de production, HTTPS | `URL_SITE`, `NG_ALLOWED_HOSTS`, `CORS_ORIGINES` | Selon le bureau d'enregistrement **(non vérifié)** |
| 2 | Envoi d'e-mails (SMTP) et adresse de l'équipe | `SMTP_*`, `EMAIL_EXPEDITEUR`, `EMAIL_ALERTES` | Non |
| 3 | Compte Cloudinary et photos réelles des produits | `CLOUDINARY_URL` ; sans photo Cloudinary, un produit est absent des flux | Non |
| 4 | Mentions des factures et régime de TVA | Administration → Facturation et TVA. Le démarrage en production est refusé si elles manquent | **Oui** : raison sociale, NINEA, RCCM, siège ; avis du comptable |
| 5 | Paiement en ligne (PayDunya) | `PAYDUNYA_*` | **Oui** (compte en attente des documents) |
| 6 | Mise en ligne avec le catalogue réel | `INDEXATION_AUTORISEE=true` (production seulement) | Non |
| 7 | Google Search Console | Code de la balise → « Code de vérification Google » ; puis soumettre `/sitemap.xml` | Aucun mentionné ([méthodes](https://support.google.com/webmasters/answer/9008080)) |
| 8 | Google Analytics 4 (propriété et flux Web) | Identifiant `G-…` → « Google Analytics 4 », et dans GTM | Non |
| 9 | Google Tag Manager (conteneur Web) | Identifiant `GTM-…` → « Google Tag Manager » ; balises du §5 | Non |
| 10 | Compte Google Ads, moyen de paiement | `AW-…` et libellé de l'action « achat » (dans GTM, et notés dans les paramètres) | **Vérification de l'annonceur** exigée à terme par Google ; des documents peuvent être demandés ([page](https://support.google.com/adspolicy/answer/9703665)) |
| 11 | Action de conversion « importation depuis des clics » | Son nom exact → « nom de la conversion importée » | Non |
| 12 | Meta : compte professionnel, page, compte publicitaire, pixel | Numéro du pixel → « Pixel Meta » | La **vérification de l'entreprise** peut être demandée **(non vérifié** pour notre usage) |
| 13 | Meta : vérification du domaine | Code → « Code de vérification du domaine Meta » | Non **(non vérifié)** |
| 14 | Meta : jeton de l'API Conversions | `META_CAPI_JETON_ACCES` (secret, jamais dans les paramètres ni dans Git) | Non ([démarrage](https://developers.facebook.com/docs/marketing-api/conversions-api/get-started) : pas d'examen d'application) |
| 15 | Tests du §6, puis retrait de `META_CAPI_CODE_TEST` | | Non |
| 16 | Flux produits et catalogue Meta | `FLUX_ACTIFS=true`, puis déclarer `…/flux/meta-catalogue.xml` | Non |
| 17 | Merchant Center, **si** le Sénégal y est proposé | Déclarer `…/flux/google-merchant.xml` | Non vérifié |

Sans attendre les documents, vous pouvez avancer : lignes 1 à 3 et 7 à 9, balises du §5 et essais du §6.1.

## 3. Paramètres → Suivi publicitaire (administration)

| Champ | Forme | Effet |
|---|---|---|
| Google Tag Manager | `GTM-ABC1234` | **Charge GTM** sur les pages publiques |
| Google Analytics 4 | `G-…` | Mémo : le site ne charge rien avec ; à recopier dans GTM |
| Google Ads (identifiant, libellé) | `AW-123456789`, libellé | Mémos : à recopier dans GTM |
| Pixel Meta | 10 à 20 chiffres | **Charge le pixel** (après accord publicitaire) ; sert aussi à l'API Conversions |
| Code de vérification Google | | Balise `google-site-verification` dans les pages |
| Code de vérification Meta | | Balise `facebook-domain-verification` dans les pages |
| Nom de la conversion importée | texte exact | Écrit dans le fichier CSV Google Ads |
| Devise Meta, devise Google | XOF (défaut) ou EUR | Montants des événements seulement |
| Alerte après (heures) | 1 à 168, défaut 6 | E-mail à `EMAIL_ALERTES` si des conversions restent en échec |

## 4. Variables d'environnement liées au suivi (fichier `.env` du serveur)

| Variable | Valeur en production | Remarque |
|---|---|---|
| `URL_SITE` | `https://votre-domaine` | Liens des flux et des conversions |
| `INDEXATION_AUTORISEE` | `true` | Les régies doivent pouvoir visiter les pages |
| `FLUX_ACTIFS` | `true` | Sinon les flux répondent 404 |
| `EMAIL_ALERTES` | adresse de l'équipe | Sans elle, l'alerte reste dans les journaux |
| `META_CAPI_JETON_ACCES` | jeton Meta | Vide : rien n'est envoyé par le serveur |
| `META_CAPI_CODE_TEST` | **vide** | Rempli seulement le temps des essais |
| `META_GRAPH_VERSION` | `v27.0` | À monter quand Meta retire la version |
| `DEMO_ID_GTM`, `DEMO_ID_PIXEL_META` | **vides** | Identifiants factices de démonstration |

Sur le serveur, les fichiers sont `preprod.env` et `prod.env`, et la commande est `boutique.sh <environnement> up -d` puis
`restart nginx` ([guide](exploitation/installation-serveur.md) §9). En local, après une modification du `.env` :
`docker compose -f infra/docker-compose.yml up -d backend`, puis
`docker compose -f infra/docker-compose.yml restart nginx`.
Les autres variables de production sont décrites dans `.env.exemple`.

## 5. Google Tag Manager

Le site écrit les événements dans le `dataLayer` au format e-commerce de GA4. **GTM ne sert qu'à Google Analytics et
Google Ads.** N'y ajoutez **aucune balise Meta** : le site charge lui-même le pixel, une balise de plus doublerait les
événements et ignorerait le dédoublonnage. Le consentement est lui aussi posé par le site (tout refusé par défaut, puis
le choix du visiteur) : n'ajoutez ni bandeau ni modèle de consentement dans GTM.

### 5.1 Réglage obligatoire dans Google Analytics

Le site envoie lui-même `page_view` à chaque page. Pour ne pas compter deux fois :

1. Administration → Flux de données → votre flux → « Enhanced measurement » (mesure améliorée) : **désactivez**
   « Page changes based on browser history events » (pages vues sur les changements d'historique).
2. Dans la balise Google de GTM (5.4, balise 1) : paramètre de configuration `send_page_view` = `false`.
   Le paramètre est documenté ([vues](https://developers.google.com/analytics/devguides/collection/ga4/views)) ; sa
   saisie dans cet écran de GTM est **(non vérifiée)** : contrôlez en aperçu qu'il n'y a qu'**un** `page_view` par page.
3. **N'utilisez aucun déclencheur « History Change »** (modification de l'historique).

### 5.2 Variables (type « Variable de couche de données »)

| Nom à donner | Clé du `dataLayer` |
|---|---|
| `dl valeur` | `ecommerce.value` |
| `dl devise` | `ecommerce.currency` |
| `dl transaction` | `ecommerce.transaction_id` |
| `dl page adresse` | `page_location` |
| `dl page chemin` | `page_path` |
| `dl page titre` | `page_title` |
| `dl recherche` | `search_term` |
| `dl contact moyen` | `contact_method` |
| `dl contact origine` | `contact_origin` |
| `dl produit` | `item_id` |
| `dl inscription` | `method` |
| `dl utilisateur` | `user_data` |

### 5.3 Déclencheurs (type « Événement personnalisé »)

| Nom | Nom d'événement | Expression régulière ? |
|---|---|---|
| `T page vue` | `page_view` | non |
| `T e-commerce` | `^(view_item\|view_item_list\|select_item\|add_to_cart\|remove_from_cart\|view_cart\|add_to_wishlist\|begin_checkout\|add_shipping_info\|add_payment_info\|purchase\|commande_livraison\|view_promotion\|select_promotion)$` | oui |
| `T recherche` | `search` | non |
| `T inscription` | `sign_up` | non |
| `T contact` | `contact` | non |
| `T achat` | `purchase` | non |

Dans l'expression régulière, saisissez de simples barres `|` (la barre oblique inverse ne sert qu'à l'affichage de ce
tableau).

### 5.4 Balises

| # | Type | Réglages | Déclencheur |
|---|---|---|---|
| 1 | Balise Google | Identifiant `G-…` ; `send_page_view` = `false` | Initialisation, toutes les pages |
| 2 | Événement GA4 `page_view` | `page_location`, `page_path`, `page_title` = variables `dl page …` | `T page vue` |
| 3 | Événement GA4, nom `{{Event}}` | Envoyer les données d'e-commerce, source « couche de données » **(libellé non vérifié)** | `T e-commerce` |
| 4 | Événement GA4 `search` | `search_term` = `dl recherche` | `T recherche` |
| 5 | Événement GA4 `sign_up` | `method` = `dl inscription` | `T inscription` |
| 6 | Événement GA4 `contact` | `contact_method`, `contact_origin`, `item_id` | `T contact` |
| 7 | Association de conversions (« Conversion Linker ») | réglages par défaut | Toutes les pages |
| 8 | Suivi des conversions Google Ads | Identifiant et libellé ; valeur = `dl valeur` ; devise = `dl devise` ; ID de transaction = `dl transaction` | **`T achat` seulement** |

À respecter :

- **`commande_livraison` n'est pas un achat.** Ne le branchez pas sur la balise 8 et n'en faites pas une conversion :
  la commande peut être refusée à la porte. La vente est envoyée à Meta par le serveur à la livraison, et à Google Ads
  par le fichier d'import.
- **Un seul comptage dans Google Ads** : si vous importez aussi l'achat de Google Analytics dans Google Ads, ne le
  laissez pas en action principale à côté de la balise 8.
- **Conversions améliorées** (facultatif) : le site fournit, avec l'accord publicitaire et seulement à l'achat,
  `user_data` avec des empreintes SHA-256 (`sha256_email_address`, `sha256_phone_number`,
  `address.sha256_first_name`, `address.sha256_last_name`, `address.country`). Ces clés sont documentées
  ([page](https://support.google.com/google-ads/answer/13258081)) ; leur acceptation par la variable « données fournies
  par l'utilisateur » de GTM est **(non vérifiée)** : activez-les dans Google Ads, branchez `dl utilisateur`, vérifiez.
  Google exige au minimum l'e-mail, ou le téléphone accompagné de l'e-mail ou du nom et de l'adresse (avec code
  postal) : une commande sans e-mail ne sera souvent pas rapprochée.

Publiez le conteneur seulement après les essais du §6.

## 6. Procédure de test

**Précaution.** Une commande payée ou livrée pendant un essai produit une **vraie facture numérotée**, qui ne s'efface
pas. Faites les essais sur une préproduction ; en production, annulez chaque facture d'essai par un avoir.

### 6.1 Google Tag Manager et Analytics

1. Dans GTM, « Aperçu » (ou [tagassistant.google.com](https://tagassistant.google.com) → « Add domain » → l'adresse
   du site → « Connect »).
2. **Sans répondre au bandeau**, vérifiez dans l'onglet du consentement que les quatre signaux sont refusés.
3. Refusez, naviguez : aucune requête vers `connect.facebook.net` ni `facebook.com`.
4. Acceptez, puis parcourez : accueil → catégorie → fiche → ajout au panier → panier → commande. À chaque étape, un
   seul événement du bon nom, avec `item_id` = SKU et `currency` = `XOF`. **Un seul `page_view` par page.**
5. Dans Google Analytics : « Admin » → « Data display » → « DebugView », choisissez votre appareil. Rien n'apparaît si
   la mesure d'audience est refusée ([aide](https://support.google.com/analytics/answer/7201382)).
6. Faites un achat en ligne d'essai (clés de test PayDunya) : la balise 8 part **une fois**, avec le total et le numéro
   de commande. Rechargez la page de suivi : elle ne repart pas.

### 6.2 Pixel Meta

1. Installez l'extension « Meta Ads Data Advisor » (ancien « Meta Pixel Helper »), pour Chrome ou Edge, et coupez le
   bloqueur de publicités ([page](https://developers.facebook.com/documentation/meta-pixel/support/meta-ads-data-advisor)).
2. Avant l'accord : l'extension ne détecte rien. Après l'accord : `PageView`, `ViewContent`, `AddToCart`,
   `InitiateCheckout`, `AddPaymentInfo`, avec `content_ids` = SKU.

### 6.3 API Conversions et dédoublonnage

1. Dans le Gestionnaire d'événements, ouvrez le pixel puis l'outil des **événements de test** et copiez le code
   (emplacement exact **non vérifié**).
2. `.env` : `META_CAPI_JETON_ACCES=…` et `META_CAPI_CODE_TEST=le code`, puis redémarrez le backend (§4). Le numéro du
   pixel doit être dans les paramètres.
3. **Dédoublonnage (paiement en ligne)** : acceptez la publicité, payez une commande d'essai. En une à deux minutes,
   l'administration → Conversions montre l'envoi réussi. Meta doit recevoir `Purchase` deux fois (navigateur et
   serveur) avec le même identifiant `achat-CMD-…`, et n'en compter qu'un.
4. **Paiement à la livraison** : passez une commande, confirmez-la, marquez-la livrée. Aucun `Purchase` du navigateur ;
   un `Purchase` du serveur après la livraison, avec l'heure de la livraison.
5. Dans le Gestionnaire d'événements : vue d'ensemble → détail de l'événement → « Event Deduplication »
   ([règles](https://developers.facebook.com/docs/marketing-api/conversions-api/deduplicate-pixel-and-server-events) :
   même `event_id` et même nom, dans les 48 heures). Les événements peuvent mettre jusqu'à 20 minutes à apparaître.
6. Si Meta refuse la devise : passez « Devise Meta » en euros ; les ventes refusées de moins de 7 jours repartent.
7. **Videz `META_CAPI_CODE_TEST`** et redémarrez le backend. Tant qu'il est rempli, vos envois sont marqués comme des
   essais.

### 6.4 Import Google Ads des ventes à la livraison

1. Créez l'action : « Goals » → « Summary » → « + Create conversion action » → conversions hors ligne
   ([page](https://support.google.com/google-ads/answer/16563287)), source « importation depuis des clics »
   (libellé **non vérifié**). Recopiez son nom exact dans les paramètres.
2. Essai complet : arrivez sur le site avec `?gclid=test` ajouté à l'adresse, acceptez la publicité, commandez à la
   livraison, livrez, puis administration → Conversions → export (code d'authentification demandé). Le fichier doit
   contenir la ligne. Un `gclid` inventé sera refusé par Google : n'importez pas ce fichier.
3. En réel : « Goals » → « Conversions » → « Uploads » → bouton « + »
   ([page](https://support.google.com/google-ads/answer/7014069)), **« Aperçu » avant « Appliquer »**. Google qualifie
   cette méthode d'ancienne et recommande Data Manager : vérifiez qu'elle est proposée à votre compte.

### 6.5 Flux produits

1. Avec `FLUX_ACTIFS=true`, ouvrez `https://votre-domaine/flux/meta-catalogue.xml` : une ligne par variante en vente,
   avec photo Cloudinary.
2. Catalogue Meta : ajoutez une source de données par adresse, avec mise à jour programmée (libellés **non
   vérifiés**). Le flux se régénère toutes les heures.
3. Merchant Center, si le Sénégal est proposé : « Settings » → « Data sources » → « Add product source »
   ([page](https://support.google.com/merchants/answer/14990942) ; la récupération programmée par adresse n'y est pas
   décrite, **non vérifiée**). La livraison et les retours se règlent dans le compte, pas dans le flux.
4. Corrigez les avertissements des régies. Contrôle local possible :
   `python infra/scripts/valider_flux.py meta fichier.xml` (ou `google`).

## 7. Au quotidien

| Quand | Quoi |
|---|---|
| E-mail d'alerte ou compteur au tableau de bord | Administration → Conversions : lire l'erreur. Jeton expiré : en générer un autre, redémarrer |
| Chaque semaine | Exporter et importer les ventes à la livraison dans Google Ads (clic de moins de 90 jours) |
| Sous 7 jours | Régler toute panne d'envoi vers Meta : au-delà, la vente est perdue pour Meta |
| Nouveau produit | Photo Cloudinary, GTIN ou MPN (sur la variante s'il diffère), numéro de catégorie Google sur la catégorie |
| Avant de juger une campagne | Comparer avec les commandes de l'administration : les visiteurs qui refusent ne sont pas suivis |

## 8. Limites connues

- Google Analytics **ne reçoit pas** le chiffre d'affaires des commandes à la livraison (pas d'envoi serveur).
- Les visiteurs qui refusent la publicité ne produisent aucune conversion Meta ni ligne d'import Google Ads.
- Les montants dans les rapports en euros sont des conversions à parité fixe, arrondies au centime.
- Un produit masqué ou un prix modifié met jusqu'à une heure à apparaître dans les flux.

Pour le détail technique et les pages officielles lues : ADR `0008` (§10), `0010` (conversions serveur) et `0011`
(flux), dans `docs/decisions/`.
