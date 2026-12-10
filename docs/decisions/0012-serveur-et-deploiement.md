# ADR 0012 — Serveur unique, préproduction et production, nginx frontal

- **Statut** : accepté
- **Date** : 2026-12-04
- **Phase** : 9a

## Contexte

Un seul VPS (Ubuntu 24.04, 6 vCPU, 12 Go) héberge la préproduction puis la production. Les deux doivent être isolées,
servies en HTTPS sur `preprod.DOMAINE` et `DOMAINE`, et la préproduction protégée par mot de passe. Ni le serveur ni le
nom de domaine n'existent encore : tout est préparé et répété en local sur le domaine fictif `boutique.test`.

## Décisions

### 1. Trois projets Docker

| Projet | Contenu | Réseau |
|---|---|---|
| `boutique-frontal` | nginx frontal, certbot | réseau de l'hôte (nginx) |
| `boutique-preprod` | nginx, SSR, backend, PostgreSQL, deux Redis | réseau propre |
| `boutique-prod` | les mêmes | réseau propre |

Volumes, réseaux, `.env` et secrets sont séparés. Le nginx de chaque environnement n'est publié que sur `127.0.0.1`
(8082 préproduction, 8081 production) ; PostgreSQL et Redis ne publient aucun port. Les mémoires sont plafonnées.

### 2. Deux étages nginx

- **Frontal** (`infra/serveur/frontal/`) : TLS, HTTP/2, HSTS, redirections, accès protégé, refus des noms inconnus. Il
  change rarement.
- **Environnement** : le nginx existant, en mode `derriere-frontal` : routes, en-têtes, journaux sans jeton, limitation
  du débit. Il est déployé avec la version de l'application.

Le frontal utilise le **réseau de l'hôte** : les adresses des visiteurs, IPv6 comprises, restent réelles, et ufw filtre
ses ports (un port publié par Docker contourne ufw). Il écrase `X-Forwarded-For` avec l'adresse de la connexion ; le
nginx d'environnement ne croit cet en-tête que depuis une adresse privée.

### 3. Accès protégé : mot de passe à l'entrée, puis cookie

Une authentification HTTP sur toutes les requêtes casserait l'application : elle envoie `Authorization: Bearer` à l'API,
qui remplacerait le mot de passe. Le frontal demande donc le mot de passe, pose un cookie secret (`Secure`, `HttpOnly`,
`SameSite=Lax`, 30 jours) et l'accepte ensuite à sa place. Garde-fous, contrôlés par la répétition locale :

- le cookie n'est jamais posé sur un refus, ni sur un emplacement sans mot de passe, ni quand le site est ouvert ;
- l'en-tête `Authorization: Basic` n'est jamais transmis à l'application ;
- seule la notification de paiement de la **préproduction** passe sans mot de passe (le backend vérifie son
  authenticité) ;
- un nouveau mot de passe (`boutique.sh acces`) change aussi le jeton : les accès ouverts sont fermés.

### 4. Mode préparation de la production

Le démarrage en production exige les mentions de facture et les pages légales relues, qui se saisissent dans
l'administration, donc application démarrée. `PROD_PREPARATION=oui` (`serveur.env`) lève cette exigence **et** impose en
même temps : site entier fermé par mot de passe (sans exception), `noindex`, `INDEXATION_AUTORISEE=false`,
`FLUX_ACTIFS=false`. Repasser à `non` rétablit le garde-fou au démarrage.

### 5. Un seul point d'entrée : `infra/serveur/boutique.sh`

Il lit `DOMAINE` (seule variable à changer), impose les valeurs propres à chaque environnement (adresse du site, profils,
indexation, flux, dossier Cloudinary), génère les secrets sans jamais écraser un fichier, et pilote certificats et
frontal. La préproduction a le profil `prod,demo` ; la production, `prod`.

### 6. Certificats

Deux certificats (`site` : domaine et `www` ; `preprod`), défi HTTP-01 servi par le frontal. Au premier démarrage, des
certificats provisoires autosignés permettent à nginx de démarrer. Une tâche systemd lance le renouvellement deux fois
par jour puis recharge nginx. `certbot` suit la durée annoncée par Let's Encrypt (certificats raccourcis à partir de
2027).

### 7. Répétition locale

`infra/serveur/essai/essai-serveur.sh` démarre les deux environnements et le frontal sur `boutique.test`, obtient et
renouvelle les certificats auprès de **Pebble** (serveur ACME de test), puis contrôle accès, indexation, isolation,
journaux et garde-fou. Elle construit les images : à lancer après toute modification de `infra/` ou des Dockerfiles.
La CI vérifie seulement la syntaxe (minutes limitées).

### 8. Déploiement (9c)

- **Une construction, deux environnements.** Le workflow « Déploiement » construit les images au déploiement en
  préproduction (lancé à la main), les étiquette par le commit et les publie sur le registre privé de GitHub. L'étiquette
  Git `prod-…` déploie en production **les mêmes images** ; le serveur le vérifie (identifiants relevés en préproduction).
- **Seul un commit de `main` à la CI réussie** est déployable.
- **Anciennes images supprimées** après chaque publication (`infra/scripts/purger_images.py`). Restent : les versions
  `en-preprod` et `en-prod` (étiquettes posées après un déploiement réussi), les commits des 3 dernières étiquettes
  `prod-…` et les 3 plus récentes (variable `IMAGES_A_GARDER`). Une version supprimée est restaurable 30 jours depuis la page du paquet.
- **Un dossier par version** (`/srv/boutique/versions/<commit>`) : une préproduction plus récente ne change ni les
  fichiers nginx ni le compose de la production. `boutique.sh` utilise toujours la version en service.
- **Avant toute bascule, sauvegarde de la base** (`/srv/boutique/sauvegardes`, 10 dernières, relue aussitôt). La
  sauvegarde chiffrée et distante est l'objet de la 9d.
- **Contrôle puis retour arrière automatique** : conteneurs sains, puis `/`, `/api/parametres` et `/api/categories` à
  travers le nginx de l'environnement ; sinon la version précédente est relancée.
- **La base n'est jamais restaurée automatiquement** : des commandes ont pu arriver depuis la sauvegarde. Le retour
  arrière suppose donc des **migrations compatibles avec la version précédente** : ajouter d'abord, supprimer ou renommer
  seulement à la version suivante.
- **Accès de GitHub au serveur** : utilisateur `deploiement`, clé SSH limitée à `deployer preprod|prod <commit>`, sans
  sudo général ni groupe docker. Aucun jeton GitHub n'est conservé sur le serveur : celui du workflow, en lecture seule
  et valable le temps du job, arrive sur l'entrée standard.
- **Interruption** : le backend est recréé à chaque déploiement, le site est indisponible quelques dizaines de secondes.
  Pas de bascule sans coupure sur un seul VPS pour l'instant.

### 9. Ordre de déploiement des migrations de lignes de commande (E2)
La version qui porte V45 (lignes de commande de plusieurs natures, ADR 0016) se déploie **avant** toute version qui crée des
lignes non `PRODUIT`, ou au moins devient la version de repli : le retour arrière ne restaure pas la base, et une version
antérieure à V45 ne sait pas lire une ligne sans variante. Depuis E2c, `garde-repli.sh` l'impose, pour V45 comme pour
V50 (techniciens, ADR 0017).

## Limites

- Non répété en local : réseau de l'hôte, pare-feu et fail2ban actifs, IPv6 public, Let's Encrypt réel.
- Le mot de passe d'accès protège d'un curieux et des robots, pas d'une attaque ciblée : il est long et aléatoire, et
  les refus sont journalisés.
- Un seul serveur : une panne ou un redémarrage coupe les deux environnements.
