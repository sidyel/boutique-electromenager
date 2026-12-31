# Guide de test — tester la boutique d’électroménager vous-même

Ce guide explique comment ouvrir le site sur votre ordinateur, vous connecter à l'administration, passer une commande et la
traiter jusqu'à la facture. Rien ici ne demande de modifier le code.

> Les identifiants du compte de démonstration ne sont **pas** écrits dans ce guide (il est versionné dans Git). Ils sont dans votre
> fichier `.env`, à la racine du projet. Pour les afficher dans PowerShell, depuis le dossier du projet :
>
> ```powershell
> Select-String -Path .env -Pattern '^DEMO_ADMIN|^DEMO_CLIENT'
> ```
>
> Vous y trouverez : `DEMO_ADMIN_EMAIL`, `DEMO_ADMIN_MOT_DE_PASSE`, `DEMO_ADMIN_TOTP_SECRET` (clé de la double authentification),
> `DEMO_CLIENT_EMAIL` et `DEMO_CLIENT_MOT_DE_PASSE`. Ne les envoyez à personne.

---

## 0. Passer d'une boutique à l'autre

Une seule boutique à la fois : **arrêtez l'autre avant de lancer celle-ci** (`down`, sans `-v` : les données sont gardées).

```powershell
# Lancer l'électroménager (arrête d'abord la boutique informatique) : http://localhost:8088
cd C:\Users\DELL\Documents\boutique-informatique
docker compose -f infra/docker-compose.yml -f infra/docker-compose.dev.yml down
cd C:\Users\DELL\Documents\boutique-electromenager
$env:DEMO = "1"
docker compose -f infra/docker-compose.yml -f infra/docker-compose.dev.yml up -d
```

```powershell
# Revenir à la boutique informatique : http://localhost
cd C:\Users\DELL\Documents\boutique-electromenager
docker compose -f infra/docker-compose.yml -f infra/docker-compose.dev.yml down
cd C:\Users\DELL\Documents\boutique-informatique
$env:DEMO = "1"
docker compose -f infra/docker-compose.yml -f infra/docker-compose.dev.yml up -d
```

Les deux boutiques ont leurs propres `.env`, données, ports et cookies : rien ne passe de l'une à l'autre.
`DEMO=1` charge le catalogue de démonstration d'électroménager ; le calculateur est sur http://localhost:8088/quelle-puissance-climatiseur.

---

## 1. Les adresses à ouvrir

| Quoi | Adresse | À quoi ça sert |
|---|---|---|
| Le site (vitrine) | <http://localhost:8088> | Ce que verra le client |
| L'administration | <http://localhost:8088/admin/connexion> | Traiter les commandes, le stock, les avis… |
| Mailpit (boîte mail de test) | <http://localhost:8035> | Tous les e-mails envoyés par la boutique arrivent **ici**, jamais chez de vrais destinataires |

Ces adresses fonctionnent **sur votre ordinateur uniquement** (voir la section 7 pour le téléphone).

Docker Desktop doit être ouvert (l'icône de la baleine en bas à droite). Si le site ne répond pas, passez à la section 6.

---

## 2. Se connecter à l'administration

Le compte de démonstration est un **super-administrateur**. Il est protégé par une **double authentification** : après le mot de
passe, il faut un code à 6 chiffres qui change toutes les 30 secondes et qui vient de l'application **Google Authenticator** sur
votre téléphone.

### 2.1 Ajouter le compte dans Google Authenticator (une seule fois)

Le compte de démonstration est déjà préparé avec une clé fixe : il n'affiche donc **pas** de code QR. On ajoute la clé à la main.

1. Sur votre ordinateur, affichez la clé : `Select-String -Path .env -Pattern '^DEMO_ADMIN_TOTP_SECRET'`
   (la clé est la longue suite de lettres et de chiffres après le signe `=`).
2. Sur votre téléphone, ouvrez **Google Authenticator**, touchez **+**, puis **Saisir une clé de configuration**.
3. **Nom du compte** : `Électroménager démo`. **Votre clé** : la suite copiée à l'étape 1. **Type de clé** : *Basé sur la durée*.
4. Touchez **Ajouter**. Un code à 6 chiffres s'affiche, avec un petit cercle qui se vide : c'est le temps restant avant le prochain code.

Si les codes sont refusés plus tard, vérifiez que l'heure de votre téléphone est en **automatique** (Réglages, Date et heure).

### 2.2 Se connecter

1. Ouvrez <http://localhost:8088/admin/connexion>.
2. Saisissez l'e-mail (`DEMO_ADMIN_EMAIL`) et le mot de passe (`DEMO_ADMIN_MOT_DE_PASSE`), puis **Continuer**.
3. Écran « Code de votre application » : saisissez le code à 6 chiffres de Google Authenticator, puis **Se connecter**.
4. Vous arrivez sur le **Tableau de bord** : des cases cliquables (« Commandes à confirmer », « Avis à modérer »…) et, dessous, les chiffres.

Certaines actions sensibles (supprimer un produit, exporter les clients, inviter un membre…) redemandent un code : c'est normal.
Un code ne marche qu'une fois : si on vous le refuse alors qu'il est bon, attendez le code suivant (30 secondes).

### 2.3 (Facultatif) Tester le vrai enrôlement avec un code QR

C'est ce que verra un futur membre de l'équipe. On l'essaie en invitant un deuxième compte.

1. Connecté en super-administrateur : menu **Équipe**, bloc **Inviter un membre**. Saisissez une adresse (par exemple
   `equipe@exemple.sn`), un prénom, un nom et un rôle (par exemple *Service client*), puis **Envoyer l'invitation**. Saisissez votre code à 6 chiffres si on vous le demande.
2. Ouvrez Mailpit (<http://localhost:8035>) : l'e-mail d'invitation est là. Cliquez sur son lien.
3. Choisissez un mot de passe d'au moins 12 caractères, puis **Enregistrer**.
4. Allez sur <http://localhost:8088/admin/connexion> (si vous êtes encore connecté en super-administrateur, déconnectez-vous d'abord, ou
   utilisez une fenêtre de navigation privée) et connectez-vous avec ce nouveau compte.
5. L'écran **« Scannez ce code »** apparaît. Dans Google Authenticator : **+**, **Scanner un code QR**, visez l'écran de l'ordinateur.
6. Saisissez le code à 6 chiffres, touchez **Activer**. Dix **codes de secours** s'affichent une seule fois : c'est le moment de
   vérifier qu'on peut les noter.

### 2.4 (Essais seulement) Couper les contrôles de connexion de l'équipe

Pour des essais sur **votre PC uniquement**, on peut se connecter à l'administration et à l'espace technicien avec
l'e-mail et le mot de passe seuls : pas de code à 6 chiffres, pas d'enrôlement, pas de code pour les actions
sensibles. La limitation du débit est coupée aussi. Le mot de passe, les rôles et le journal restent obligatoires.

**Couper** (PowerShell, dans le dossier `boutique-electromenager`) :

```powershell
$env:DEMO = '1'; docker compose -f infra/docker-compose.yml -f infra/docker-compose.dev.yml -f infra/docker-compose.essais-local.yml up -d --build --force-recreate
```

Ce que vous devez voir : dans les journaux du backend (`docker compose -f infra/docker-compose.yml -f
infra/docker-compose.dev.yml logs backend`), un cadre « les CONTRÔLES DE CONNEXION de l'équipe sont DÉSACTIVÉS » ;
dans l'administration, le bandeau « Contrôles de connexion désactivés : essais en local seulement ». La connexion
passe directement du mot de passe au tableau de bord. Le script d'envoi des photos ne demande plus de code.

**Remettre** : la commande habituelle, sans le fichier d'essais :

```powershell
$env:DEMO = '1'; docker compose -f infra/docker-compose.yml -f infra/docker-compose.dev.yml up -d --build --force-recreate
```

Les sessions ouvertes sans code sont refusées : reconnectez-vous, cette fois avec le code de Google Authenticator,
qui remarche tout de suite (la clé et les codes de secours n'ont pas été touchés). Le bandeau disparaît.

À savoir :
- sans `$env:DEMO = '1'`, le backend **refuse de démarrer** avec le fichier d'essais (profil `prod` sans `demo`) ;
  il refuse aussi si l'adresse du site n'est pas `localhost`, `127.0.0.1` ou `::1`, ou si l'indexation est autorisée ;
- contrôles coupés, « Réinitialiser le second facteur » d'un membre est refusé (« Remettez les contrôles de
  connexion pour faire cette action ») et « Générer de nouveaux codes de secours » demande toujours mot de passe et code ;
- jamais `down -v` : il effacerait vos données.

---

## 3. Créer un compte client et trouver les e-mails

1. Ouvrez <http://localhost:8088/inscription> et remplissez le formulaire (n'importe quelle adresse, par exemple `moi@exemple.sn`).
2. Aucun e-mail ne part vers l'extérieur : ouvrez **Mailpit** (<http://localhost:8035>). L'e-mail « vérifiez votre adresse »
   est dans la liste (actualisez la page si besoin).
3. Ouvrez-le et cliquez sur le lien de vérification. Vous pouvez ensuite vous connecter sur <http://localhost:8088/connexion>.

Un compte client de démonstration existe aussi (`DEMO_CLIENT_EMAIL` / `DEMO_CLIENT_MOT_DE_PASSE`) : il a déjà des commandes et des avis.

Dans Mailpit, tous les e-mails du test s'y trouvent : vérification d'adresse, confirmation de commande, mot de passe oublié,
invitation d'un membre de l'équipe, réponse du service après-vente, facture… Les liens contenus dans ces e-mails commencent par
`http://localhost:8088` : ils s'ouvrent donc sur l'ordinateur où tourne la boutique.

---

## 4. Passer une commande en paiement à la livraison, puis la traiter

### 4.1 Côté client (le site)

1. Sur <http://localhost:8088>, ouvrez un produit et touchez **Ajouter au panier**, puis ouvrez le **panier**.
2. Touchez **Commander**.
3. **Coordonnées** : nom complet, **téléphone** (numéro sénégalais, par exemple `77 123 45 67`), et une adresse e-mail (facultative, mais
   mettez-en une pour recevoir la confirmation et la facture dans Mailpit).
4. **Mode de livraison** : choisissez **Livraison à domicile**, puis votre zone (par exemple *Dakar Plateau et centre*), la ville, le
   quartier, l'adresse et un point de repère.
5. **Mode de paiement** : choisissez **Espèces ou mobile money** (c'est le paiement à la livraison). L'autre choix, *Mobile money*,
   est le paiement en ligne : il ne marche pas sans les clés d'un vrai prestataire.
6. Touchez **Commander**. Une page de confirmation donne le numéro de commande (de la forme `CMD-2026-…`) et un lien de suivi.

Deux règles de la boutique à connaître, sinon la commande est refusée :
- le **paiement à la livraison est limité à 500 000 FCFA** par commande ;
- un même numéro de téléphone ne peut pas avoir plus de **2 commandes non confirmées** à la fois. Si vous testez beaucoup, utilisez
  un autre numéro à chaque fois, ou confirmez les commandes précédentes dans l'administration.

### 4.2 Côté administration

La commande attend un appel de confirmation au client. Dans l'administration :

1. **Tableau de bord** : la case **Commandes à confirmer** a augmenté. Touchez-la (ou le menu **À confirmer**).
2. Ouvrez la commande. Vérifiez le numéro de téléphone et l'adresse, puis touchez **Confirmer** (c'est l'équivalent de « j'ai appelé le client et il confirme »).
3. Touchez **Mettre en préparation**.
4. Touchez **Expédier** : le client reçoit un e-mail (visible dans Mailpit).
5. Touchez **Livrer et encaisser**. Saisissez le **montant reçu** (le total de la commande) et le moyen (*Espèces*), puis **Enregistrer la livraison**.
   Si vous saisissez moins que le total, la boutique demande un motif d'écart : c'est volontaire, pour la comptabilité.
6. La commande passe à **Livrée** et la **facture** est émise automatiquement. Menu **Factures** : la facture est dans la liste, avec **Télécharger le PDF**.

Pour voir ce que le client voit : ouvrez le lien de suivi de l'e-mail dans Mailpit, ou connectez-vous au compte client, **Mes commandes**.

> Les mentions légales de la facture (raison sociale, NINEA, RCCM, adresse) sont vides en démonstration : le PDF le montre.
> C'est attendu. Elles se saisissent dans **Paramètres**, section facturation.

---

## 5. Autres choses à essayer

- **Tableau de bord** : changez la période (7 jours, 30 jours, ce mois, dates libres) et regardez les chiffres et les graphiques.
- **Avis** : trois avis sont en attente de modération. **Après-vente** : deux demandes sont ouvertes (dont une avec photos).
- **Stock** : touchez « Variantes en rupture de stock » sur le tableau de bord ; la liste s'ouvre déjà filtrée.
- **Pages** : les pages légales (CGV, mentions légales…) sont des modèles « à faire relire par un juriste ».
- **Photos d'un produit** (Administration > Produits > un produit > Photos et vidéos) :
  - une photo de **moins de 600 px** sur son plus petit côté est refusée (« au moins 600 px… 800 px conseillés ») ;
  - une photo de **600 à 799 px** est ajoutée, avec un message jaune « Photo un peu petite : le zoom sera moins net.
    800 px conseillés. » : ce n'est pas une erreur ;
  - une photo de **800 px ou plus** est ajoutée sans message.
  - Sur la fiche produit, une photo de 600 px n'a pas de loupe au survol, mais un clic (ou Entrée au clavier, ou un
    toucher sur téléphone) ouvre toujours le plein écran ; une grande photo s'agrandit au survol et en plein écran.
- **Supprimer une seule variante** (Administration > Produits > un produit > Variantes et prix, réservé à
  l'administration) : « Supprimer cette variante » affiche son SKU, puis demande un code (sauf contrôles de connexion
  coupés en local). « Supprimer tout le produit », en bas de la fiche, est un autre bouton.
  - Refusée, avec tous les motifs à la fois, si la variante est déjà commandée, encore en stock, a des mouvements de
    stock, figure dans un devis, un pack ou un panier utilisé ces 30 derniers jours, ou si c'est la dernière variante
    du produit. Le bouton « Désactiver cette variante » est alors proposé.
  - Refusée **sans** proposer de la désactiver si c'est la dernière variante en vente d'un produit publié : « masquez
    d'abord le produit ».
  - Acceptée : ses photos restent sur le produit, les paniers abandonnés depuis plus de 30 jours la perdent, le
    journal garde la trace (« VARIANTE_SUPPRIMEE »).
  - **Attention aux fichiers d'import** : si le SKU supprimé figure encore dans un fichier CSV, un nouvel import de ce
    fichier recrée la variante. Retirez sa ligne du fichier avant de le réimporter.
- **Marques, catégories, collections, caractéristiques** (Administration > Catalogue) :
  - après « Enregistrer » sur un nouvel élément, le formulaire se vide (message « … créée » et bouton pour l'ouvrir) :
    le nom tapé ensuite crée un autre élément, il ne renomme plus celui qu'on vient de créer ;
  - renommer un élément utilisé (marque portée par des produits, brouillons compris ; catégorie qui contient des
    produits ; collection garnie ; caractéristique renseignée) affiche ce qui va changer (« 41 produits passeront de
    « Elactron » à « Roch » ») et attend « Confirmer le renommage ». Sans cette confirmation, le serveur refuse aussi ;
  - changer le nom ne change pas l'adresse ; si vous changez l'adresse, l'ancienne redirige en 301 (marques,
    catégories) ou ne répond plus (collections : c'est annoncé) ;
  - une erreur s'affiche sous le champ concerné, en rouge, avec le curseur dessus (par exemple une adresse déjà prise).
  - **Récupérer une ancienne adresse** (marques et catégories) : si l'adresse voulue est l'ancienne adresse d'une autre
    marque ou catégorie (son ancien nom), le message la nomme et propose « Récupérer cette adresse ». Après
    confirmation, l'ancienne redirection est supprimée et l'action est inscrite au journal (« ADRESSE_RECUPEREE »).
    L'adresse **actuelle** d'une autre marque ou catégorie ne se récupère jamais.
- **Publier ou masquer plusieurs produits** (Administration > Produits, rôle administration) :
  - le filtre « Statut > Brouillons publiables » ne montre que les brouillons complets (variante en vente, photo
    principale avec texte alternatif, catégorie active, classe de livraison) ;
  - cochez des produits (ou « Sélectionner cette page », « Sélectionner les … premiers résultats » : 200 au plus) ;
    la sélection reste quand on change de page ;
  - « Publier la sélection » ouvre d'abord un aperçu : ce qui sera publié, ce qui l'est déjà, et les refus avec leur
    motif (« il manque une image principale », produit retiré…). Rien ne change avant « Publier N produit(s) » ;
  - après publication, les refusés restent cochés pour être corrigés puis republiés ; chaque produit publié a sa
    ligne au journal (« publication groupée ») ;
  - la colonne `publie` de l'import CSV reste ignorée : publier se fait toujours ici, volontairement.

- **Vente sur commande** (coupée par défaut : tant qu'elle l'est, rien ne change sur le site) :
  1. Administration > Paramètres > **Vente sur commande** : cochez « Activer la vente sur commande », enregistrez (code
     demandé, sauf contrôles coupés en local). Il faut un moyen d'encaisser l'acompte : paiement en ligne, ou un numéro
     Wave ou Orange Money (section « Interventions ») ; sinon les produits cochés proposent un devis.
  2. Administration > Produits > un produit > Variantes et prix : sur une variante **sans stock**, cochez « Vendu sur
     commande » et indiquez un délai (par exemple 21 jours). Publiez le produit s'il ne l'est pas.
  3. Sur la fiche (téléphone, 360 px) : « Sur commande, livré en 21 jours après l'acompte », bouton du panier actif.
     Avec un autre produit en stock dans le panier : message « une seule livraison, quand tout est arrivé ».
  4. Commande : seul « Acompte et solde » est proposé, avec le choix entre l'acompte (50 %) et le paiement complet ;
     aucun paiement n'est demandé. La page de suivi dit « Rien à payer pour le moment ».
  5. Administration > la commande > bloc « Vente sur commande » : « Prix et disponibilité confirmés : demander
     l'acompte ». Le client reçoit le message (Mailpit, et SMS simulé) ; « Envoyer la demande sur WhatsApp » ouvre
     WhatsApp avec le même texte. Sur la page de suivi : montant, date limite, numéros, formulaire « J'ai payé ».
  6. « J'ai payé » avec une référence : la commande n'est plus annulée automatiquement ; côté administration,
     « Paiement à vérifier » fait de même. Enregistrez ensuite le versement comme d'habitude (Versements) : la commande
     est confirmée, la date promise s'affiche.
  7. Administration > **À acheter** : la ligne apparaît (acompte reçu d'abord, retard en jours). Prix d'achat et
     fournisseur : visibles et modifiables par l'administration seulement.
  8. Mettez du stock sur la variante, puis « Appareil arrivé : réserver le stock » : la ligne sort de « À acheter », le
     client est prévenu (avec le lien pour choisir son créneau s'il a demandé l'installation).
  9. Autres cas : « Annuler (indisponible) » (le client reçoit une proposition de devis) ; report de la date de
     livraison au-delà de la date promise (le client peut demander l'annulation depuis son suivi) ; « Annuler et
     rembourser » et « Rouvrir » (administration, code demandé).
  - Les textes : une question dans la FAQ, et une section « Produits vendus sur commande » dans les CGV de
    démonstration (`backend/src/main/resources/demo/site.json`) à recopier dans Administration > Pages > CGV et à faire
    relire. Si vous changez le pourcentage de l'acompte, changez aussi ce texte.
  - Flux : le flux Google indique `backorder` avec une date ; le flux Meta, `out of stock`.

---

## 6. Arrêter, relancer, remettre à zéro

Toutes les commandes se tapent dans **PowerShell**, depuis le dossier du projet :

```powershell
cd C:\Users\DELL\Documents\boutique-electromenager
```

### Relancer (ou lancer pour la première fois)

```powershell
$env:DEMO = "1"
docker compose -f infra/docker-compose.yml -f infra/docker-compose.dev.yml up -d
```

**Ne jamais oublier `$env:DEMO = "1"`.** Sans lui, le serveur refuse de démarrer (le compte de démonstration a une clé de double
authentification fixe, interdite en mode production). La variable ne vit que dans la fenêtre PowerShell où vous l'avez saisie :
à chaque nouvelle fenêtre, retapez-la.

Attendez environ une à deux minutes, puis ouvrez <http://localhost:8088>. Pour suivre le démarrage :

```powershell
docker ps --format "table {{.Names}}\t{{.Status}}"
```

Tout est prêt quand le serveur (`electromenager-backend-1`) affiche **(healthy)**.

Si vous avez reçu une nouvelle version du code, ajoutez `--build` à la fin de la commande (la première fois, c'est long).

### Arrêter en gardant les données

```powershell
docker compose -f infra/docker-compose.yml -f infra/docker-compose.dev.yml down
```

Vos comptes, commandes et produits sont conservés. Seuls les e-mails de **Mailpit** disparaissent (il ne garde rien).
Si vous redémarrez simplement Windows **sans** avoir fait `down`, les services reviennent seuls avec Docker Desktop ; après un `down`, il faut relancer avec la commande ci-dessus.

### Tout remettre à zéro (données de démonstration d'origine)

À faire si vous avez « cassé » quelque chose, ou pour repartir propre. **Cela efface** tous les comptes créés, les commandes, les
factures et les e-mails de test ; la démonstration est ensuite recréée (produits, compte administrateur, compte client, avis, demandes d'après-vente).

```powershell
docker compose -f infra/docker-compose.yml -f infra/docker-compose.dev.yml down -v
$env:DEMO = "1"
docker compose -f infra/docker-compose.yml -f infra/docker-compose.dev.yml up -d
```

Le `-v` supprime les deux volumes de données (`electromenager_donnees-postgres` et `electromenager_donnees-redis`). Attendez le **(healthy)**
du serveur avant de vous reconnecter. Le compte administrateur et sa clé Google Authenticator restent les mêmes (ils viennent du `.env`) :
inutile de refaire la section 2.1.

### Si quelque chose ne répond pas

| Symptôme | À faire |
|---|---|
| Le site ne s'ouvre pas | Docker Desktop est-il ouvert ? Puis `docker ps` : tous les services doivent être *Up*. |
| Le serveur redémarre en boucle | Vous avez oublié `$env:DEMO = "1"` : faites `down`, retapez-le, puis `up -d`. |
| « Code refusé » à la connexion | Attendez le code suivant ; vérifiez l'heure automatique du téléphone. |
| Voir ce que dit le serveur | `docker logs electromenager-backend-1 --tail 50` |

---

## 7. Sur votre téléphone, par le Wi-Fi

Avec la configuration actuelle, **ça ne marche pas tel quel** : le site refuse d'être ouvert par une adresse réseau comme
`http://192.168.1.16`, et les cookies de connexion et de panier exigent le HTTPS. La marche à suivre proposée n'est **pas appliquée** :
elle est détaillée dans la conversation, avec la solution la plus simple, en attendant votre accord.
