# 0021 — Boutique autonome, un serveur par boutique (E8) — remplace l'ADR 0020

Statut : **décidé**. Le propriétaire abandonne le serveur commun (ADR 0020) : les deux boutiques sont des **projets
indépendants** et ne partagent **rien** : ni serveur, ni frontal, ni dépôt d'infrastructure, ni scripts, ni comptes
(e-mails, médias), ni quotas. Chacune se déploie seule sur son propre serveur ; le propriétaire peut n'en lancer qu'une.
La boutique informatique n'est pas modifiée (la liste de changements de l'ADR 0020 est abandonnée).

## Ce qui change par rapport à l'ADR 0020
- **Frontal nginx** : celui de ce dépôt (`infra/serveur/frontal`, ADR 0012) reste le seul : TLS, HTTP/2, accès protégé de la
  préproduction, routage vers le nginx de l'environnement (limites de débit, en-têtes de sécurité, micro-cache). Aucune
  dépendance à `sidyel/infra-serveur`. Rien à renommer ni à router en commun : `/srv/boutique`, `boutique.sh`, les unités
  `boutique-*`, les projets `boutique-prod` / `boutique-preprod` sont propres à cette boutique, sur son serveur.
- **Comptes** : Resend et Cloudinary sont ceux de cette boutique seule. Les alertes ne parlent plus de quota partagé
  (`EMAIL_QUOTA_PARTAGE` supprimée) ; elles nomment la boutique.
- **Sauvegardes, supervision, déploiement** : ADR 0013 et 0014 inchangées, pour cette boutique et son serveur (un seul
  compartiment B2, une seule clé d'application ; aucun verrou entre boutiques, aucun préfixe commun).
- **Dépôt `infra-serveur`** : abandonné, rien n'en dépend ici (voir plus bas ce qui en a été repris).

## Ce qui reste valable de l'ADR 0020 (déjà fusionné)
- **Messages à appeler** (V62) : un e-mail important refusé (quota ou échec) est inscrit dans `message_a_appeler`, visible dans
  `/admin/messages-a-appeler`, carte du tableau de bord et alerte.
- **Alerte Cloudinary** : la supervision prévient quand les crédits du mois dépassent 80 % (`SEUIL_CLOUDINARY_POURCENT`).
- **Micro-cache nginx de 5 s** des pages publiques (accueil, catégories, fiches, packs, marques, FAQ, installation, blog) :
  - jamais d'`Authorization` ni d'autre cookie que ceux de la **liste blanche** (consentement `em_consentement`,
    `em_attribution`, `em_identifiants`, régies `_ga`, `_ga_*`, `_gid`, `_gcl_*`, `_gac_*`, `_fbp`, `_fbc`) : panier, session,
    administration, accès protégé et cookie inconnu désactivent le cache ; jamais pour `/api`, `/compte`, `/admin`,
    `/technicien`, pages à jeton, tunnel, panier, recherche ;
  - le serveur de rendu ne lit aucun cookie : le HTML public est le même pour tous (étude du 12/12/2026) ;
  - mesure (accueil, catégorie, fiche ; 20 visiteurs ayant accepté le bandeau) : 5 → 325 pages/s, p50 4 105 → 41 ms ;
    visiteurs sans cookie : 10 → 375 pages/s ; CLS 0,0000 ; consentement et suivi publicitaire conformes ;
  - interrupteur `NGINX_MICRO_CACHE_ACTIF=0`, contrôle `verifier_micro_cache.sh` en CI.
- **Préproduction arrêtée par défaut**, démarrée à la demande par `boutique.sh`, puis arrêtée.
- **Offre Pro de Resend** avant la première grosse campagne publicitaire ou dès des alertes à 80 % répétées (liste de lancement).

## Budget mémoire et processeur : une boutique, production + préproduction à la demande
Mesure sur PC (données de démonstration, 20 visiteurs simultanés, 90 s, sans micro-cache) : repos ≈ 675 Mio, pointe
≈ 960 Mio (backend 535, SSR 343, PostgreSQL 55, Redis ≈ 10, nginx 9) ; crêtes de processeur : backend 1,3 cœur, SSR 1,4 cœur ;
≈ 14 pages/s. PostgreSQL est petit parce que la base de démonstration l'est : à vérifier avec le vrai catalogue.

Plafonds actuels (`docker-compose.environnement.yml`) : PostgreSQL 1 g, Redis 2 × 384 m, backend 1536 m, SSR 512 m, nginx 128 m
= **3 968 Mio** par environnement. Plafonds recommandés d'après la mesure : backend 1280 m (JVM à 75 % : tas ≈ 960 Mio), SSR
448 m, PostgreSQL 768 m, Redis 2 × 192 m, nginx 128 m = **3 008 Mio** par environnement.

| Poste | Plafonds (Mio) | Usage mesuré en pointe (Mio) |
|---|---|---|
| Production | 3 008 | ≈ 960 |
| Préproduction (à la demande) | 3 008 | ≈ 960 (au repos ≈ 675) |
| Frontal nginx | 128 | ≈ 10 |
| Système, Docker, sauvegarde en cours, cache disque | ≈ 1 100 | ≈ 1 100 |
| **Total production seule** | **≈ 4 250** | **≈ 2 100** |
| **Total production + préproduction** | **≈ 7 250** | **≈ 3 100** |

**VPS minimal raisonnable : 2 vCPU, 4 Go de mémoire, 40 Go NVMe**, production seule en régime normal (usage mesuré ≈ 2,1 Go :
marge ≈ 1,9 Go ; au plafond, 4,25 Go dépasserait). La préproduction n'y tient qu'à l'usage (≈ 3,1 Go), sans marge de sécurité :
démarrée brièvement, puis arrêtée. Le processeur est le point faible : 2 cœurs ≈ 7 pages/s non mises en cache.

**VPS recommandé : 4 vCPU, 8 Go, 80 Go NVMe.** Production + préproduction : plafonds 7,25 Go sur 8 (marge 0,75 Go aux
plafonds, ≈ 4,9 Go à l'usage mesuré) ; la pointe de production (≈ 2,7 cœurs sans cache) laisse un cœur au reste. Avec le
micro-cache, un afflux de visiteurs sans panier coûte très peu de processeur (375 pages/s mesurées). Disque : images
(plusieurs versions conservées), base, journaux et sauvegardes temporaires tiennent largement dans 40 Go ; 80 Go laissent de la
marge pour les essais de restauration. Ces chiffres sont des mesures **sur PC avec données de démonstration** : les confirmer
sur la préproduction du serveur (liste de lancement) avant de figer les plafonds.

## Changements de code liés
- `EMAIL_QUOTA_PARTAGE` et le texte « quota partagé » retirés (backend, alerte Cloudinary, modèles d'environnement).
- Documents d'exploitation : l'avertissement « ne pas installer les deux boutiques sur le même serveur » est remplacé par
  « boutique autonome » ; la tâche « deux boutiques sur un VPS » des engagements est barrée.
- CI : contrôle qu'aucun secret (`.env`, clé, certificat, `.htpasswd`) n'est suivi par Git.

## Dépôt `infra-serveur` (non modifié depuis l'abandon)
Contenu : frontal multi-domaines (modèles + génération par `.env` de boutique), contrôle `nginx -t` avec faux certificats,
CI. Rien n'est repris dans ce dépôt, sauf une idée : le **contrôle CI « aucun fichier secret suivi par Git »**, ajouté à `ci.yml`.
Le reste existait déjà ici sous une forme à un seul domaine (`infra/serveur/frontal/`, `verifier_nginx_serveur.sh`). Le dépôt
peut être archivé.
