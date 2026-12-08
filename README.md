# Boutique d'électroménager, climatisation et froid

Site e-commerce d'électroménager, de climatisation et de froid pour le Sénégal (prix en FCFA), avec installation.
Copie de la boutique informatique ; les deux coexistent sur un même poste (une seule pile à la fois).

- Conventions de code : [`CLAUDE.md`](CLAUDE.md)
- Cahier des charges : [`docs/CAHIER_DES_CHARGES_ELECTROMENAGER.md`](docs/CAHIER_DES_CHARGES_ELECTROMENAGER.md)
  (ce qui change ou s'ajoute), complété par [`docs/CAHIER_DES_CHARGES.md`](docs/CAHIER_DES_CHARGES.md)
- Décisions d'architecture : [`docs/decisions/`](docs/decisions/)

Mise en route du suivi publicitaire (comptes, identifiants, tests) : [docs/SUIVI.md](docs/SUIVI.md).

## Structure

| Dossier | Contenu |
|---|---|
| `backend/` | API Spring Boot (Java 21, Maven) |
| `frontend/` | Application Angular avec rendu serveur (SSR) |
| `infra/` | docker-compose, configuration nginx |
| `docs/` | Documentation fonctionnelle et technique |

## Prérequis

- Java 21
- Node.js 20.19 ou plus (Angular 21 LTS, voir `docs/decisions/0002-angular-21-node-20.md`) ; Node 24 en CI et dans Docker
- Docker et Docker Compose

## Développement : deux modes de lancement, un seul `.env`

Le fichier `.env` (copié depuis `.env.exemple`) est écrit pour le **mode 1**. En **mode 2**, le fichier
`infra/docker-compose.dev.yml` surcharge seulement ce qui change quand tout tourne dans Docker
(`URL_SITE` et `CORS_ORIGINES` = `http://localhost:8088`, `SMTP_HOTE` = `mailpit`) et ajoute Mailpit.
Il s'ajoute **toujours après** `infra/docker-compose.yml` ; sans lui, on obtient la configuration de production.

```bash
cp .env.exemple .env          # une seule fois, puis adapter (JWT_SECRET : openssl rand -base64 48)
```

### Mode 1 — backend et frontend lancés à la main (rechargement à chaud)

```bash
# Services : PostgreSQL, Redis (principal + cache), Mailpit (e-mails : http://localhost:8035)
docker compose -f infra/docker-compose.yml -f infra/docker-compose.dev.yml up -d postgres redis redis-cache mailpit

# Backend (profil dev) → http://localhost:8090/swagger-ui.html
cd backend && ./mvnw spring-boot:run

# Frontend → http://localhost:4210
cd frontend && npm install && npm start
```

### Mode 2 — tout dans Docker, derrière nginx

```bash
docker compose -f infra/docker-compose.yml -f infra/docker-compose.dev.yml up -d --build
# Site : http://localhost:8088   API : http://localhost:8088/api   E-mails : http://localhost:8035
```

Après la reconstruction d'un seul service (`... up -d --build backend`), nginx le retrouve tout seul
(résolution DNS Docker toutes les 10 s) : pas besoin de le redémarrer.

### nginx : HTTP simple en développement, HTTPS comme en production

La configuration nginx de production est en **HTTPS + HTTP/2** (redirection 80 → 443, HSTS ; voir
`docs/decisions/0006-https-http2-et-mesure-des-performances.md`). Le mode est choisi par `NGINX_MODE` :

| Mode | Quand | Adresse | Certificat |
|---|---|---|---|
| `http` | développement (défaut de `docker-compose.dev.yml`) | http://localhost:8088 | aucun |
| `https` | production (défaut de `docker-compose.yml`), workflow Lighthouse, essai local | https://localhost:8448 | `infra/certificats/fullchain.pem` et `privkey.pem` |

Essayer le mode production en local (certificat autosigné, jamais commité : `infra/certificats/` est ignoré
par Git ; le navigateur affichera un avertissement) :

```bash
mkdir -p infra/certificats
openssl req -x509 -newkey rsa:2048 -nodes -days 30 -subj "/CN=localhost" \
  -addext "subjectAltName=DNS:localhost,IP:127.0.0.1" \
  -keyout infra/certificats/privkey.pem -out infra/certificats/fullchain.pem
NGINX_MODE=https URL_SITE_DOCKER=https://localhost:8448 \
  docker compose -f infra/docker-compose.yml -f infra/docker-compose.dev.yml up -d --build
# Site : https://localhost:8448
```

Revenir en HTTP simple : relancer la même commande sans `NGINX_MODE` ni `URL_SITE_DOCKER`.
Seuls les chemins du certificat changent selon l'environnement (`NGINX_DOSSIER_CERTIFICATS`,
`NGINX_CERTIFICAT`, `NGINX_CLE_CERTIFICAT`) : Let's Encrypt en production (phase 9).

## Clé de chiffrement de l'administration (`ADMIN_CLE_CHIFFREMENT`)

> **À sauvegarder HORS du serveur** (gestionnaire de mots de passe). Cette clé chiffre les secrets de double authentification de
> l'équipe. **Si elle est perdue, tous les secrets TOTP deviennent illisibles : toute l'équipe doit se réinscrire** (procédure
> SQL du runbook, qui exige un accès direct à la base). Sans clé, le backend refuse de démarrer.
> Génération : `openssl rand -base64 32`. Rotation : ADR 0009 §3 (`ADMIN_CLE_CHIFFREMENT_PRECEDENTE`).

## Tests

```bash
cd backend && ./mvnw verify     # nécessite Docker (Testcontainers)
cd frontend && npm test
```

## Polices et licences

- **Site (frontend)** : Space Grotesk, Inter et JetBrains Mono, hébergées sur le site (`frontend/public/polices/`), licence
  SIL OFL 1.1 (textes dans `frontend/public/polices/licences/`).
- **Factures et avoirs PDF (backend)** : **DejaVu Sans** (normale et grasse), incorporée en sous-ensemble dans chaque PDF
  pour écrire les noms de clients (ŋ, Ɓ, Ɗ, ñ, accents…). Fichiers et licence (Bitstream Vera / DejaVu, libre de
  redistribution) dans `backend/src/main/resources/polices/pdf/` : `LICENSE_DEJAVU` doit rester à côté des polices.

## Ports déjà utilisés sur la machine

Les ports par défaut (5442, 6389, 8090, 4210) peuvent être pris par d'autres projets. Ils sont tous configurables :

| Service | Variable | Défaut |
|---|---|---|
| PostgreSQL exposé par docker-compose | `POSTGRES_PORT_HOTE` (shell) + `BASE_DONNEES_PORT` (`.env`) | 5442 |
| Redis exposé par docker-compose | `REDIS_PORT_HOTE` (shell) + `REDIS_PORT` (`.env`) | 6389 |
| Redis du cache exposé par docker-compose | `REDIS_CACHE_PORT_HOTE` (shell) + `REDIS_CACHE_PORT` (`.env`) | 6390 |
| Backend en dev | `PORT_BACKEND` (`.env`) | 8090 |
| Frontend en dev | `npm start -- --port 4300` | 4210 |
| nginx (docker-compose) | `NGINX_PORT_HOTE`, `NGINX_PORT_HTTPS_HOTE` + `URL_SITE_DOCKER` (shell) | 8088, 8448 |
| nginx en HTTPS (`NGINX_MODE=https`) | `NGINX_PORT_HTTPS_HOTE` (shell) | 443 |
| Mailpit (mode dev) | `MAILPIT_PORT_WEB_HOTE`, `MAILPIT_PORT_SMTP_HOTE` (shell) | 8035, 1035 |

## Serveur (préproduction et production)

Architecture : [ADR 0012](docs/decisions/0012-serveur-et-deploiement.md). Installation :
[docs/exploitation/installation-serveur.md](docs/exploitation/installation-serveur.md). Répétition locale sur le domaine
fictif `boutique.test` : `bash infra/serveur/essai/essai-serveur.sh`.

## À traiter avant la mise en production (phase 9)

- **Indexation** : mettre `INDEXATION_AUTORISEE=true` dans le `.env` de production, et **uniquement** là
  (false par défaut : `robots.txt` interdit tout le site et toutes les pages sont en `noindex`, ADR 0007).
  Vérifier ensuite `/robots.txt` et soumettre `/sitemap.xml` dans la Search Console.
- **Paiements** : vérifier la réception d'une vraie notification PayDunya (IPN) sur le premier serveur
  public (en local, elle n'est testée qu'avec des notifications simulées).
- **Images de démonstration** : `frontend/public/demo/` est écarté de l'image Docker (`frontend/.dockerignore`,
  contrôle : `infra/scripts/verifier_image_sans_demo.sh`) ; le développement local et la préproduction le montent en
  volume. Le backend refuse de démarrer une vraie production dont la base pointe vers `/demo/images/`.
- **HTTPS** : certificat Let's Encrypt et renouvellement automatique ; mesurer les performances sur de
  vrais visiteurs (PageSpeed Insights, données de terrain) et ne réduire le nombre de fichiers JS du
  démarrage que si ces mesures le justifient (ADR 0006).
- **Sécurité (relecture)** : clé de limitation par préfixe /64 pour IPv6, puis CSP complète et
  `Cross-Origin-Opener-Policy: same-origin` dans nginx (ADR 0003, « À traiter dans les phases
  suivantes »). Brancher sur la supervision les journaux `ALERTE_REDIS_PLEIN`, `ALERTE_REDIS_INDISPONIBLE`
  et `ALERTE_CONNEXION_CIBLEE`. Tâche de nettoyage de Cloudinary (ADR 0005).

## Redis : deux instances

- **`redis`** (principale) : compteurs de limitation du débit, qui ont tous une expiration. `maxmemory 256mb`,
  `volatile-ttl` : pleine, elle supprime les compteurs les plus proches de leur fin au lieu de refuser les
  écritures. Si Redis est malgré tout en erreur (arrêté, injoignable, plein), les routes d'authentification
  restent limitées par un **limiteur de secours en mémoire locale** (10 000 compteurs au plus) et la panne
  est journalisée au niveau ERROR avec le marqueur `ALERTE_REDIS_PLEIN` ou `ALERTE_REDIS_INDISPONIBLE`, à
  brancher sur une alerte (testé dans `LimiteurRedisPleinTest`).
- **`redis-cache`** : cache des lectures publiques (10 min, vidé après chaque modification du catalogue).
  `maxmemory 256mb`, `allkeys-lru`, sans persistance. Une seule instance ne suffirait pas : `maxmemory` et la
  politique d'éviction valent pour toute l'instance, toutes bases confondues. Si le cache tombe, le site lit
  la base (erreur journalisée, testé dans `CacheCatalogueTest`).

  **Format des valeurs en cache** : les clés commencent par `electromenager:v{N}:`, où `N` est
  `CachesPublics.VERSION_FORMAT`. Dès qu'un DTO mis en cache change de forme, `FormatCachesTest` échoue :
  incrémenter `VERSION_FORMAT` et y ajouter la nouvelle empreinte. Pendant un déploiement, l'ancienne et la
  nouvelle version du backend partagent Redis sans jamais lire les entrées de l'autre ; les entrées de
  l'ancien format expirent seules (10 min). Les caches publics sont aussi vidés à chaque démarrage.

## Médias (Cloudinary)

Règles complètes : [ADR 0005](docs/decisions/0005-medias-cloudinary.md).

- **Clé** : `CLOUDINARY_URL` dans `.env` (jamais dans Git). Sans clé, l'application démarre et les envois
  répondent `503`. Les tests n'appellent jamais Cloudinary (faux stockage en mémoire).
- **Dossiers** : `dev/electromenager` en développement, `electromenager` en production (`boutique.medias.dossier-racine`).
- **Photos produit** : JPEG, PNG ou WebP, 5 Mo, 800 px au moins sur le plus petit côté, 8 000 px au plus,
  15 par produit, texte alternatif descriptif obligatoire.
- **Vidéo produit** : une par produit, MP4 ou WebM, 100 Mo au plus, envoyée directement du navigateur à
  Cloudinary (signature valable 50 min, pour les connexions mobiles lentes). **Conseillé : 20 à 40 secondes
  et moins de 30 Mo** — la fiche se charge plus vite sur mobile et la vidéo est regardée jusqu'au bout. Ou un
  lien YouTube public dont l'intégration est autorisée.
- **Identité du site** : logo et logo sombre (SVG accepté, nettoyé), favicon carré de 512 px au moins
  (décliné en 32, 180, 192 et 512 px), image de partage de 600 × 315 px au moins (1200 × 630 conseillé).
- **Bannières** : ordinateur 1920 × 600 px, mobile 800 × 1000 px conseillés (avertissement si l'image s'en
  éloigne, sans blocage).
- **Fichiers à nettoyer** (tâche planifiée en phase 9) : table `media_orphelin` (suppressions en échec) et
  signatures `signature_envoi_video` expirées jamais utilisées (vidéos envoyées mais jamais déclarées).

## Limitation du débit (nginx)

nginx limite les requêtes par IP (réponse `429`), en plus des limites de l'authentification dans le backend.
Valeurs généreuses à cause du CGNAT des opérateurs mobiles (beaucoup d'abonnés derrière une même IP),
réglables par variables d'environnement du service `nginx` (`infra/docker-compose.yml`) :

| Zone | Routes | Débit / rafale par défaut |
|---|---|---|
| `api` | `/api/`, `/flux/` | `NGINX_DEBIT_API=20r/s`, `NGINX_RAFALE_API=100` |
| `recherche` | `/api/recherche` (dont l'autocomplétion) | `NGINX_DEBIT_RECHERCHE=5r/s`, `NGINX_RAFALE_RECHERCHE=40` |
| `pages` | pages HTML rendues par le SSR (les fichiers statiques ne sont pas comptés) | `NGINX_DEBIT_PAGES=10r/s`, `NGINX_RAFALE_PAGES=80` |

La zone `pages` existe parce que le SSR appelle le backend directement, sans repasser par nginx : sans
elle, des pages de liste aux filtres aléatoires feraient travailler le backend sans limite. Si un CDN est
placé devant nginx, la clé doit devenir l'IP réelle du visiteur (module `real_ip`).

**À revoir avant le lancement : les valeurs de la zone `pages`.** `5r/s` et une rafale de `40` sont une
estimation : derrière le CGNAT d'un opérateur mobile, beaucoup de clients partagent une même IP publique.
Avant l'ouverture, puis après les premières campagnes publicitaires, relever les `429` réels dans les
journaux nginx (`limiting requests` au niveau `warn`) et ajuster `NGINX_DEBIT_PAGES` / `NGINX_RAFALE_PAGES`
en conséquence. Les fichiers statiques (JS, CSS, polices, images) ne sont pas concernés : la `map
$cle_pages` leur donne une clé vide, que nginx ne compte pas (vérifié : 80 requêtes d'affilée, aucune `429`).
