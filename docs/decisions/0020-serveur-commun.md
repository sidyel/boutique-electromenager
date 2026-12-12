# 0020 — Serveur commun aux deux boutiques (E8)

Statut : **décidé** (plan validé par le propriétaire). Préparation locale seulement : aucune action sur un serveur,
aucun achat, aucune inscription, **rien de modifié dans la boutique informatique** (les changements qui la touchent sont
listés plus bas et attendent l'accord du propriétaire).

Cible : un VPS (6 vCPU, 12 Go, NVMe 100 Go, Ubuntu 24.04) pour la boutique informatique et la boutique électromenager,
chacune avec sa production et sa préproduction. Complète l'ADR 0012 (serveur), 0013 (sauvegardes), 0014 (surveillance).

## Décisions
1. **Frontal nginx commun** dans un dépôt **privé distinct**, `sidyel/infra-serveur` : TLS, HTTP/2, accès par mot de
   passe des préproductions, un bloc par domaine. Il ne contient aucun secret et ne dépend d'aucune des deux boutiques ;
   chaque boutique expose seulement un port local (informatique 8081 prod / 8082 préprod, électroménager 8091 / 8092).
   CI minimale du dépôt : `nginx -t` sur la configuration produite à partir du modèle, contrôle des scripts.
2. **Deux instances PostgreSQL séparées** (une par boutique et par environnement), pas deux bases dans une instance : une
   panne, une montée de version ou une restauration d'une boutique ne touche pas l'autre.
3. **Préproductions arrêtées par défaut**, démarrées à la demande par `boutique.sh`, puis arrêtées.
4. **Resend : un seul compte**, offre gratuite au départ (3 domaines vérifiés, 100 e-mails par jour **partagés**).
   - L'alerte à 80 % nomme la boutique et dit que le quota est partagé ; le compteur de chaque boutique ne compte que
     ses envois (`EMAIL_QUOTA_PARTAGE`).
   - Un envoi refusé pour quota n'est pas retenté. Pour les messages **importants** (confirmation de commande, statut,
     lien de suivi, facture, avoir, échéancier, devis, rendez-vous, paiement à rembourser, intervention, SAV), l'abandon
     inscrit une ligne dans `message_a_appeler` (V62) : liste « Messages à appeler » du back-office, carte du tableau de
     bord et alerte. Les autres messages sont seulement journalisés.
   - Passage à l'offre Pro avant la première grosse campagne ou dès des alertes à 80 % répétées (liste de lancement).
5. **Cloudinary : un seul compte**, dossiers séparés (`dev|preprod/electromenager`, `electromenager` ; jamais
   `dev/boutique`, `boutique`). Les gardes existent des deux côtés. La supervision alerte quand les crédits du mois
   dépassent 80 % (`SEUIL_CLOUDINARY_POURCENT`).
6. **Pile informatique non mesurée sur le PC** : hypothèse « même profil que l'électroménager », à vérifier sur la
   préproduction du serveur (liste de lancement).

## Budget mémoire et processeur
Mesure sur PC (pile électroménager, données de démonstration, 20 visiteurs simultanés, 90 s) : repos ≈ 675 Mio, pointe
≈ 960 Mio (backend 535, SSR 343, PostgreSQL 55, Redis ≈ 10, nginx 9) ; ≈ 14 pages/s, limité par le SSR (p50 1,7 s,
p95 2,5 s). Les plafonds actuels (≈ 4,4 Go par environnement) ne permettent pas quatre environnements dans 12 Go.

Plafonds recommandés par environnement : backend 1,2 g, SSR 400 m, PostgreSQL 768 m, Redis 192 m × 2, nginx 128 m
(≈ 2,9 Go) ; limites de processeur : backend 2, SSR 1,5. Deux productions + frontal + système ≈ 7 Go, **marge ≈ 5 Go**
pour une ou deux préproductions démarrées à la demande. Si la mesure sur le serveur contredit l'hypothèse, on ajuste.

## Isolation
Un projet Docker et un réseau par boutique et par environnement ; aucun réseau commun avec l'autre boutique (seul le
frontal, en réseau hôte, voit les ports locaux). Préfixes distincts : projet `electromenager-…`, cookies `em_`, clés
Redis `electromenager:`, base `electromenager`. Unités systemd en modèle (`…@boutique`). Verrou de déploiement : un
seul déploiement à la fois sur le serveur.

## Sauvegardes, supervision, déploiement
- Sauvegardes : un compartiment B2 **par boutique** et une clé d'application dédiée (la clé d'une boutique ne voit pas
  l'autre) ; Object Lock comme à l'ADR 0013.
- Supervision : les contrôles propres au serveur (disque, mémoire, certificats) tournent **une seule fois** ; les sujets
  d'alerte portent le nom de la boutique. Healthchecks.io et UptimeRobot : une sonde par boutique et par environnement.
- Déploiement : `boutique.sh` paramétré par racine, préfixe de projet et ports (une seule variante pour les deux
  boutiques).

## Micro-cache nginx des pages publiques (étude, mesure, décision : **recommandé**)
- **Principe** : `proxy_cache` de 5 s sur une liste blanche de pages publiques (accueil, catégories, fiches produit,
  packs, marques, FAQ, installation, blog), clé = adresse sans les paramètres de suivi publicitaire (`utm_*`, `fbclid`,
  `gclid`…), `proxy_cache_lock` (un seul rendu par entrée expirée) et `proxy_cache_use_stale updating`.
- **Règles de sécurité** : jamais de cache dès qu'il y a **un cookie quelconque** ou un en-tête `Authorization` (ni
  lecture, ni écriture) ; jamais pour `/api`, `/compte`, `/admin`, `/technicien`, pages à jeton (`/suivi`, `/commande/
  retour`, `/rendez-vous`, `/mes-versements`, `/mon-devis`), `/commande`, `/panier`, recherche, sitemap, flux ; seules
  les réponses 200 sont gardées, jamais une réponse qui pose un cookie. Interrupteur `NGINX_MICRO_CACHE_ACTIF=0`.
- **Contrôle** : `infra/scripts/verifier_micro_cache.sh` (CI) ; `suivi-evenements.mjs` et `tunnel-installation.mjs`
  passent avec le cache actif (chaque événement part une seule fois, consentement respecté).
- **Mesure** (20 visiteurs, 6 pages publiques, 20 s, même poste) :

  | | pages/s | p50 | p95 |
  |---|---|---|---|
  | Sans micro-cache | 10 | 2 015 ms | 2 895 ms |
  | Avec micro-cache | 375 | 29 ms | 125 ms |
  | Visiteurs avec cookie (cache actif, non servis du cache) | 9 | 2 263 ms | 2 989 ms |

- **Limite à connaître** : un visiteur qui a répondu à la bannière de consentement porte le cookie `em_consentement` et
  n'est plus servi du cache. Le gain concerne donc surtout la **première page** d'un visiteur venu d'une publicité,
  c'est-à-dire l'afflux visé ; les pages suivantes retombent à la capacité du SSR (≈ 14 pages/s). Pour absorber aussi la
  navigation, il faudrait autoriser certains cookies de consentement dans la clé de cache (non fait : risque de servir
  une page d'un autre état de consentement). Les prix et le stock peuvent avoir jusqu'à 5 s de retard sur une page vue
  sans cookie ; le panier et la commande revérifient toujours côté serveur.

## Changements à faire plus tard dans la boutique informatique (LISTE, non appliquée)
1. `boutique.sh` : racine (`BOUTIQUE_RACINE`), préfixe de projet et ports configurables ; ports 8081/8082.
2. `docker-compose` : plafonds de mémoire et de processeur ci-dessus.
3. Retirer le frontal du dépôt de cette boutique (il passe dans `infra-serveur`).
4. Unités systemd en modèle `…@boutique`.
5. Surveillance : préfixe et nom de la boutique dans les sujets ; contrôles du serveur exécutés une seule fois.
6. `preparer-serveur` : ne plus installer le frontal ni les unités communes.
7. Workflows de déploiement : clés et verrou de déploiement.
8. `serveur.env.modele`, documentation et ADR : adapter ; `EMAIL_QUOTA_PARTAGE=la boutique électromenager`.
9. Alerte de quota Resend, liste « à appeler » et alerte Cloudinary à 80 % : reprendre le mécanisme (V62, `EmailAbandonne`).
10. Micro-cache et son contrôle, si le propriétaire le souhaite aussi pour cette boutique.

## Ordre de lancement
Voir `docs/exploitation/liste-de-lancement.md` (de l'achat du domaine à la première commande réelle, avec ce qui dépend
du propriétaire) ; section « Serveur commun » pour les vérifications propres à ce partage.
