# Engagements pour les phases suivantes

> **Règle (CLAUDE.md)** : au début de chaque phase, lire ce fichier ; à la fin, cocher ce qui est fait (avec
> le commit) et ajouter les nouveaux engagements, avec leur source.

Sources : **ADR** = `docs/decisions/` ; **bilan N** = bilan de fin de phase validé ; **décision** = choix
exprimé lors d'une validation ; **README** = section « À traiter avant la mise en production ».

Mis à jour à la fin de la phase E1 (2026-12-09).

Les points à traiter avant l'ouverture sont regroupés, avec leur responsable, dans
[exploitation/liste-de-lancement.md](exploitation/liste-de-lancement.md) : la cocher, puis reporter ici.

## Liste de contrôle avant chaque push

- Tests serveur ciblés, **et toujours `FormatCachesTest` dès qu'un DTO mis en cache change** (produits, catégories,
  paramètres publics) : sinon incrémenter `CachesPublics.VERSION_FORMAT`. — *CI d'E4 en échec, 2026-12-11*
- Frontend : `npx ng test --watch=false` **et** `npm run build` (les tests ne vérifient pas tous les gabarits).
- Migrations : `python -I infra/scripts/verifier_migrations.py --base main`.

## Seconde boutique : électroménager, climatisation et froid (E0, 2026-12-08)

Ce dépôt est une copie de la boutique informatique. Les phases 0 à 9 ci-dessous ont été réalisées là-bas : leurs
engagements restent valables ici, sauf ceux marqués **« Sans objet »**. Les cases cochées décrivent du code présent
dans ce dépôt.

- [x] E0 — Dépôt copié avec son historique, secrets neufs, noms distincts (projet Docker, ports, bases, cookies, clés
  Redis, dossiers Cloudinary), identité bleue, `CLAUDE.md`, guides. — *cahier §12*
- [x] E0 — Mot de passe du client de démo retiré des scripts de capture (lu dans le `.env`). L'ancien reste lisible dans
  l'historique Git : il ne sert plus à rien ici.
- [x] E0 — Lighthouse seulement quand le frontend change, et à la main ; **pas de passage hebdomadaire** pour
  l'instant. — *décision (validation du plan E0)*
- [ ] **Le quota de minutes GitHub Actions est partagé** avec le dépôt `boutique-informatique` (et tout autre dépôt
  privé du compte) ; `consommation.yml` et son alerte à 70 % **ne voient qu'un seul dépôt** : additionner les deux, ou
  consulter la page de facturation du compte.
- [ ] **Boutique informatique, à la reprise : changer `DEMO_CLIENT_MOT_DE_PASSE` et le mot de passe du compte de démo**
  (l'ancienne valeur est lisible dans l'historique des deux dépôts, qui vont devenir publics). — *audit du 2026-12-11*
- [x] Audit avant passage en dépôt public (2026-12-11) : aucun secret réel dans l'historique, les journaux ni les
  artefacts ; mots de passe de capture remplacés par des variables (`MOT_DE_PASSE_ESSAI`, sinon tirés au hasard) ;
  artefacts d'Actions supprimés ; production qui refuse les mots de passe d'exemple. Adresse des commits : noreply
  GitHub à partir de cette date, l'historique antérieur est conservé tel quel (décision du propriétaire).
- [ ] **Dépôts publics** (le propriétaire les rend publics) : puis réglages `gh` — approbation des workflows pour tous les
  contributeurs externes, ruleset sur `main` (pull request sans approbation, CI obligatoire, ni push forcé ni suppression)
  et sur `prod-*` (ni suppression ni modification), détection de secrets, protection des push, Dependabot ; recalibrer
  les seuils Lighthouse d'après les premières mesures (machines publiques plus puissantes) ; vérifier que les images
  GHCR restent privées ; `consommation.yml` n'a alors plus d'objet.
- [x] **Seuils Lighthouse selon la machine** (2026-12-11, premières mesures sur exécuteurs publics, indice ≈ 2 900 contre
  ≈ 1 900 en dépôt privé) : avertissement à 95 de score et 200 ms de TBT au-dessus de l'indice 2 500, 90 et 300 ms en
  dessous ; LCP, CLS et poids inchangés. À reprendre après quelques passages de plus : l'indice des exécuteurs varie.
- [x] **Suivi de commande : LCP et CLS** (2026-12-12). Le LCP de 2,74 s n'était pas une régression d'E4 (2,26 s sur `main`
  à machine comparable) mais le message n'arrivait qu'après le JavaScript puis l'appel à l'API. La commande et le bloc
  rendez-vous sont maintenant lus au rendu serveur et transmis par `TransferState` (le transfer cache d'Angular refuse les
  réponses `no-store`, `private`, `no-cache` ou avec `Set-Cookie` : `noyau/api/transfert-rendu-serveur.ts`). Résultat sur
  exécuteur public : LCP 0,92 s. Le CLS (0,164 sur machine rapide) venait d'un paragraphe de 3 lignes avec Inter et de 4 avec
  n'importe quel repli à 412 px (texte sur la limite d'un retour à la ligne, qui dépend de la date affichée) : 24 px de
  décalage quand Inter arrive. Aucun repli ne peut l'empêcher (mesuré en CI : sous Linux le repli est DejaVu Sans, car
  `local('Arial')` n'y existe pas ; même avec Liberation Sans l'écart reste). `blocking="render"` sur le préchargement
  n'est pas honoré par Chrome, `font-display: optional` priverait d'Inter la première visite sur réseau lent. Réponse
  retenue : réserver la hauteur du message d'appel (4 lignes, mobile). **À surveiller** : tout autre texte SSR placé sur
  la limite d'un retour à la ligne peut faire pareil ; le CLS de Lighthouse le montre page par page.
  **Règle** : toute page publique ou privée rendue par le serveur dont les données viennent d'une réponse
  `no-store` doit passer par `transmettre()`, sinon le navigateur refait l'appel et redessine la page.
- [x] **Alertes Dependabot** (2026-12-12) : 27 ouvertes (dont 1 critique) toutes dans l'outillage `@angular/cli` /
  `@angular/build`, aucune dans le code livré. `npm audit fix` (cross-spawn, tar, glob) puis des `overrides` dans
  `frontend/package.json` (tar ^8, glob ^15, minimatch ^11, css-what ^8) : 0 vulnérabilité. **À reprendre à chaque mise à
  jour d'Angular** : retirer les `overrides` devenus inutiles (`npm audit` sans eux). `tar` 8 demande Node 22 ou plus (Docker
  et CI en 24) ; il ne sert qu'à `ng add` / `ng update`, qu'on ne lance pas sur un poste en Node 20.
- [x] Test `LecturesCatalogueTest` instable sur `main` (2026-12-12, « 3 requêtes SQL au lieu de 1 ») : `CompteurRequetesSql`
  était global à la JVM, et les tâches planifiées (expirations, rappels, flux…) qui tournent pendant les tests lui ajoutaient
  leurs requêtes selon l'heure. Il ne compte plus que le fil du test (règle 11). Un test qui compte quelque chose de
  partagé (requêtes, e-mails, appels) doit le filtrer par fil ou par identifiant, jamais supposer un compteur global.
- [x] Test `page-mon-devis.spec.ts` instable : un cookie d'attribution posé par un autre fichier de tests restait dans le
  navigateur de test (règle 11). Les cookies sont effacés avant chaque test de ce fichier.
- [ ] Les contrôles obligatoires de `main` ne se lancent pas pour un push de documentation seule (`paths-ignore`) : une
  pull request de documentation ne pourrait pas être fusionnée. Retirer l'exclusion sur `pull_request` (gratuit en public).
- [ ] Remettre un passage Lighthouse hebdomadaire quand la boutique sera proche de l'ouverture, si le quota le permet.

- [x] E0 — Contrastes sous 4,5 relevés dans le navigateur, antérieurs au changement de couleur : pastille « Publié » de la
  liste des produits (4,46 → 4,60), « Aucune image envoyée » sur l'aperçu sombre des paramètres (1,17 → texte gris clair).
  Les éléments inactifs grisés (variante inexistante, étape à venir) sont volontaires. — **fait en E1**. Les deux défauts
  existent aussi dans la boutique informatique (voir « À reporter »).
- [x] E1 — Des variables CSS utilisées ne sont définies nulle part : `--couleur-succes-leger`, `--couleur-succes-fonce`,
  `--couleur-danger-leger`, `--couleur-danger-fonce`, `--rayon-sm`, `--rayon-md`, `--taille-md`, `--taille-petite`. Les
  styles qui les citent ne s'appliquent pas (messages de l'admin sans fond de couleur, par exemple). Les définir ou les
  remplacer, en relisant les écrans. — **fait en E1** : définies dans `styles/_jetons.scss` (messages de réussite et
  d'erreur lisibles, rayons, tailles).
- [x] E2 (base) — Lignes de commande de plusieurs natures (V45, ADR 0016) : type, ligne liée de la même commande, TVA
  figée, factures et avoirs de tous les types, garde `CouvertureTypeLigneTest`. **À faire en E2a** : test du plafond du
  paiement à la livraison sur un total mixte (impossible avant que le panier contienne des services), `prestation_id`.
  **À reporter dans la boutique informatique** : la garde de couverture « chaque lecture déclare son type » vaut pour
  tout futur type de ligne ; le contrôle d'ordre de déploiement (version V45 avant toute version qui crée des lignes
  non produit) aussi.
- [x] E2 — Retour arrière : la position de défilement est contrôlée à chaque passage de la CI Lighthouse
  (`infra/scripts/captures/retour-arriere.mjs`, accueil et catégorie, 360 px, CPU ×1 et ×4, écart ≤ 40 px). Le
  « défaut » de la catégorie signalé plus tôt était une erreur de mesure : Playwright refait défiler pour rendre le lien
  cliquable, et la référence était prise avant. La référence est désormais la position au clic. Le bisect désignait
  `4270567` (calculateur) parce que la page y devient plus longue, pas à cause d'une régression de restauration.
  **Boutique informatique** : même méthode applicable ; ne pas conclure à un défaut sans la position réelle au clic.
- [ ] E0 — En mode `https` sur le poste, la redirection de HTTP vers HTTPS vise le port 443 et non 8448 (`$host` sans
  port) : sans effet en production ni en CI ; ouvrir directement `https://localhost:8448`.

## À reporter dans la boutique informatique (constaté ici, rien n'a été modifié là-bas)

- [ ] Contraste de la pastille « Publié » (4,46) et « Aucune image envoyée » illisible sur l'aperçu sombre. — *E0, E1*
- [ ] Les caractéristiques propres à une variante ne sont modifiables ni dans l'admin ni par l'import CSV (seul l'import
  de démonstration les écrit), alors que les filtres et les cartes les utilisent. — *constat E1, point 1*
- [ ] Caractéristiques de type liste : l'unité n'est pas ajoutée dans les filtres et les valeurs sont triées comme du
  texte (« 10 » avant « 2 »). — *constat E1, point 2*
- [ ] Temps de blocage (TBT) de l'accueil et de la catégorie, enquête E2 (rapports Lighthouse de la CI + profil CPU ×4).
  **Applicable à la boutique informatique** (même code) :
  1. `CatalogueService.marques` triait avec `localeCompare(…, 'fr')` : le premier appel initialise les données de langue
     du navigateur, **50 à 80 ms** sur un processeur ralenti 4 fois, au démarrage. Remplacé par une comparaison simple.
  2. `content-visibility: auto` sur le pied de page et sur les cartes de la grille au-delà de la première rangée
     (`:nth-child(n + 7)`). La catégorie y gagne le plus.
  3. **À ne pas faire** : précharger Space Grotesk et JetBrains Mono. En local (réseau non limité) la mise en page de
     l'accueil baissait de 40 %, mais en CI (réseau simulé) le LCP de l'accueil passait de 1,40 s à 1,66 s sans gain de TBT
     (62 Ko sur le chemin critique). Retiré.
  4. Le chargement de GTM et du pixel est déjà reporté à l'inactivité ; le reste du temps est l'amorçage d'Angular
     (`chunk` principal, environ 550 ms de script en CI) et trois à quatre mises en page complètes provoquées par l'arrivée
     des polices : pistes pour plus tard (polices à métriques ajustées, ou `font-display: optional` pour la police mono).
  Outils : `infra/scripts/captures/mesure-fil-principal.mjs` (comparaison locale sur une même machine) et
  `retour-arriere.mjs`. Lighthouse : `workflow_dispatch` accepte `pages=principales` (accueil, catégorie, fiche).
- [ ] Rapport Lighthouse : le SEO plafonne à 69 en CI (noindex de la pile de mesure, volontaire et protégé par un
  garde-fou au démarrage) ; le rapport affiche désormais aussi le score hors cet audit (100 sur les pages publiques) et
  avertit sinon. Les pages privées n'avaient pas de `meta description` : phrase neutre dans `SeoService`. Applicable là-bas.
- [ ] Des tests d'envoi de photo échouaient au hasard avec 503 : `AdminMediaTest` programme des échecs sur le faux
  stockage (`provoquerEchecs(1_000)`), bean partagé par toute la suite, et ne les retirait pas ; le test suivant qui
  envoyait une image les subissait selon l'ordre aléatoire. Corrigé ici par l'extension `RestaurationStockageFaux`
  (compteurs remis à zéro avant et après chaque test) et `RestaurationStockageFauxTest`. Le même défaut existe dans la
  boutique informatique (mêmes classes). — *constat E2, point préalable 2*
- [ ] Huit variables CSS sont utilisées sans être déclarées : `--couleur-succes-leger`, `--couleur-succes-fonce`,
  `--couleur-danger-leger`, `--couleur-danger-fonce`, `--rayon-sm`, `--rayon-md`, `--taille-md`, `--taille-petite`. Les
  messages de réussite et d'erreur (admin, connexion, espace client) n'ont donc pas de fond de couleur et les coins ne
  sont pas arrondis. Corrigé ici dans `styles/_jetons.scss` (commit `1c09261`) : le fond des messages et la couleur du
  texte doivent y rester lisibles (vert foncé `#166534`, rouge `--couleur-promo-fonce`). — *constat E1*
- [ ] Une liste de caractéristiques de type booléen s'affichait comme un champ texte dans le formulaire de variante, et la
  valeur d'une variante n'écrasait pas celle du produit sur la fiche publique. Corrigé ici en E1 (commit `9a648e0`).
- [ ] Un renouvellement de session qui échoue faute de réseau (ou sur une erreur 5xx ou 429) déconnecte l'utilisateur
  (`session.service.ts`). Corrigé ici en E2c. — *constat E2c*
- [ ] `TableauDeBordTest` : la fenêtre de dates tirée au hasard peut tomber sur le jour courant et compter les données des
  autres tests (échec aléatoire en CI). Corrigé ici en partant de 1901. — *constat E2c*
- [ ] **CI** : sur push, tests backend et frontend seulement, comparés au dernier push vert ; parcours, images, contrôles
  d'infra et Lighthouse sur pull request vers `main` et à la demande. Les deux dépôts partagent le quota : ses Lighthouse
  sur `main` en sont le premier poste (489 min sur 961 en décembre 2026). — *retour E2c*
- [x] Dossier Cloudinary : le sien est bien `boutique` et son nettoyage reste sous son préfixe (lu le 2026-12-10, rien
  modifié). Ici, un autre dossier que `…electromenager` empêche le démarrage (`PerimetreNettoyageTest`).
- [x] **Fusion d'E2 dans `main`** : faite avec l'accord du propriétaire (PR #1, 71 min de CI), sans déploiement.

## Phases E1 à E8 (cahier `CAHIER_DES_CHARGES_ELECTROMENAGER.md`)

### E1 — catalogue, classe de livraison, démo, calculateur (fait le 2026-12-09)
- [x] Catégories et caractéristiques électroménager, classe de livraison (`PETIT`, `MOYEN`, `VOLUMINEUX`,
  `TRES_VOLUMINEUX`) obligatoire pour publier (produit ou chaque variante), nouvelles données de démo (42 produits,
  69 variantes) et images neutres. — *cahier §3*
- [x] Calculateur de puissance de climatisation : page `/quelle-puissance-climatiseur` indexable, formule et paliers
  réglables dans l'admin (ADR 0015). — *§3.3*
- [ ] **Les coefficients et les paliers CV / BTU doivent être validés par un technicien** avant l'ouverture (marqués
  « à valider » dans l'ADR et dans l'admin), puis remplacer le guide de démonstration par le texte de la boutique.
- [ ] Le guide sous le calculateur est un article : son texte est aussi lisible sous `/blog/…` (contenu dupliqué) ; choisir
  entre une redirection ou un `canonical` vers le calculateur. — *ADR 0015*
- [x] Contenus propres à l'informatique retirés (accueil, recherche, panier vide, guide de style, admin, données et images
  de démo, exemples des tests, `docs/echantillons/`, PDF d'exemple, scripts). Vérifié par recherche dans tout le dépôt :
  il ne reste que les documents d'historique, les migrations publiées et les mentions de l'autre boutique.
- [ ] Les six avis de la démo sont fictifs (étiquetés « Avis de démonstration », non vérifiés) : ils ne doivent jamais
  partir en production (le profil `demo` n'y est pas actif).
- [ ] Logo et favicon définitifs (provisoires : carré bleu, initiale « B ») et nom de la boutique. — *cahier §2*
- [ ] Classe de livraison dans le calcul des frais : **E6** (aujourd'hui elle est seulement saisie).

### E2 — installation, rendez-vous, techniciens
- [x] **E2a** (V46) : prestations à prix fixe par type d'appareil, suppléments sur place, installation obligatoire par
  produit, garantie d'installation, case « Ajouter l'installation » (fiche, panier), lignes PRESTATION liées au produit
  (quantité identique), déplacement facturé une fois par visite (ligne FRAIS), zones avec installation / délai / capacité /
  supplément, blocage clair avec lien WhatsApp, écran admin « Installation ». Test du plafond du paiement à la livraison
  sur total mixte fait (`InstallationTest`).
- [ ] **Comptable** : valider la facture complémentaire pour les suppléments facturés sur place (E2c : pièce distincte,
  même numérotation, facture principale intacte) et le régime de TVA des prestations.
- [x] E2c : la suppression d'un supplément utilisé en intervention est refusée (la ligne de commande le référence, V47).
- [x] **E2b** (V48) : rendez-vous par demi-journée (une visite par commande), capacité par zone et exceptions par date,
  jours fermés, choix dans le tunnel ou plus tard (lien signé `/rendez-vous/{jeton}`, masqué dans les journaux), report
  et annulation par le client (24 h, deux fois), rappel la veille, relance trois jours après la livraison, listes « à
  fixer » et « à appeler », planning admin, journal d'audit. Le déplacement reste facturé une fois par commande, donc une
  fois par visite.
- [x] **E2c** (V50) : rôle `TECHNICIEN` (second facteur obligatoire, matrice des droits), espace `/technicien` (veille à
  J+7, compte désactivé coupé immédiatement), affectation minimale sans double créneau, « En route » / « Arrivé » /
  « Terminé », photos privées (`…/electromenager/interventions`), suppléments au prix du catalogue avec facture
  complémentaire, attestation du client et récapitulatif, file d'attente IndexedDB avec clés d'idempotence, caisse des
  techniciens (écart, TOTP, journal, compteur « argent non remis »). Captures : `infra/scripts/captures/lancer-technicien.sh`.
- [x] **Retour arrière** (ADR 0017) : la version portant V50 est la version de repli avant le premier technicien
  (`REPLI_MIGRATION`, `garde-repli.sh`, aussi pour V45). Au premier serveur : deux déploiements avant d'inviter un
  technicien.
- [x] **Retours E2c** (V51) : « Terminé » sur une commande déjà livrée ne refait ni facture ni Purchase ; seules les
  espèces vont dans la caisse ; Wave et Orange Money sur le numéro marchand de la boutique seulement, « à vérifier »
  jusqu'au rapprochement ; photos supprimées après 24 mois (réglable).
- [ ] **Avocat** : confirmer la durée de conservation des photos d'intervention (24 mois par défaut).
- [ ] **Avant l'ouverture** : saisir les numéros marchands (Paramètres, Interventions) ; sans eux, espèces seulement.
- [ ] Un paiement mobile introuvable sur le compte marchand reste « à vérifier » : pas de rejet ni d'écart automatique.
- [x] **E2d** : facture complémentaire visible dans le compte client et sur le suivi, citée dans les e-mails ; avoir sur
  elle depuis l'admin (seul l'argent réellement encaissé est à remettre).
- [ ] Serveur : le dossier `/srv/boutique`, les projets `boutique-preprod` / `boutique-prod` et la base `boutique` sont
  hérités de l'autre boutique : sans conséquence, chaque boutique a son propre serveur (ADR 0021). Le dossier
  Cloudinary de production, lui, est corrigé (`electromenager`).
- [ ] Supplément non encaissé : alerte à l'administrateur seulement, aucune ligne dans « Écarts ».
- [ ] Hors réseau : la page doit avoir été ouverte avec du réseau (pas de service worker) ; la liste des interventions
  n'est pas conservée sur le téléphone (aucune coordonnée de client enregistrée).
- [ ] Photos d'intervention : elles partent directement vers Cloudinary, qui contrôle le format (le serveur ne relit pas le
  contenu avec Tika).
- [ ] Liste de contrôle de l'intervention (cahier §4.4) : non faite, à décider.
- [x] **E2d** (V52) : planning jour / semaine par technicien ou par zone (`/admin/planning`), compétences, zones et
  absences (`/admin/techniciens`), suggestion à l'affectation, compétence forçable avec confirmation et journal, liste
  « à réaffecter » et alerte de surcharge (calculées à la lecture), e-mail au technicien, feuille de route imprimable.
  Captures : `infra/scripts/captures/lancer-planning.sh`.
- [ ] **Avant d'affecter** : cocher les compétences de chaque technicien (aucune cochée = jamais proposé).
- [x] **Décidé (2026-12-10)** : pas d'automatisation des frais de déplacement par créneau ni de « visite groupée ».
  Deux commandes d'un même client, à la même adresse et au même créneau, restent deux interventions et deux
  déplacements : le planning les signale (« même client et même adresse ») et un avoir rembourse les frais si besoin.
- [ ] La capacité ouverte aux clients (par zone) n'est pas liée au nombre de techniciens présents : la surcharge est
  signalée à l'équipe, qui déplace ou ferme le créneau.
- [x] **Décidé (2026-12-10)** : pas de supplément « prévu » sur les installations courantes (constatés sur place, la
  feuille de route imprime leur tarif). Les quantités prévues viendront avec les devis (**E4**).
- [x] Technicien de démonstration (`DEMO_TECHNICIEN_*` dans `.env`, profil `demo` seulement) ; son secret TOTP fixe
  est refusé en production comme celui de l'administrateur.
- [ ] **Avocat** : absences des techniciens (dates et motif « congé / maladie / autre », sans détail médical) et leur
  durée de conservation, aujourd'hui illimitée.
- [ ] Rendez-vous : pas de SMS ni de WhatsApp automatique (e-mail ou appel). À revoir si un prestataire est branché.
- [x] **Retours E2b** (V49) : livraison estimée en jours ouvrés (ni jours fermés de la semaine ni jours de l'admin) ;
  date de livraison fixée par l'équipe, qui borne le créneau (rendez-vous antérieur : liste « à appeler ») ; créneau
  complet ou trop proche forçable par l'équipe après confirmation (`RENDEZ_VOUS_FORCE` au journal), jamais par le client.
- [x] Parcours d'achat avec installation dans la CI (`infra/scripts/captures/tunnel-installation.mjs`, job `parcours`) :
  échoue si le total du tunnel diffère de celui du serveur (défaut d'E2a). **À étendre aux packs (E3) et devis (E4).**
- [ ] La date de livraison ne se saisit que sur les commandes avec installation et n'est pas annoncée au client : à
  reprendre avec la livraison (E6).
- [ ] Le délai d'installation d'une zone (distinct du délai de livraison) reste compté en jours calendaires.
- [ ] **Juriste** : conditions de report et d'annulation d'un rendez-vous à écrire dans les CGV.
- [ ] Liens du téléphone et de WhatsApp en haut de page à 1280 px : 32 px de haut (au-dessus du minimum de 24 px, souris
  seulement) ; à agrandir au prochain passage sur l'en-tête.
- [x] Suppression d'une prestation ou d'un supplément déjà vendu : refusée avec proposition de désactivation (V47 :
  `ligne_commande.supplement_id`) ; permise seulement s'il n'a jamais été vendu.
- [x] Captures admin : `infra/scripts/captures/parcours-installation.mjs` se connecte une seule fois (storageState,
  `ETAT_ADMIN`) pour ne pas consommer le limiteur de connexion ; **à garder pour les scripts des phases suivantes**.
- [ ] Catégories d'une prestation : réglées à la création des données ; pas encore modifiables depuis l'écran admin.
- [x] Import et export CSV du catalogue : colonnes `prestation` (produit) et `variante_prestation` (variante : vide =
  inchangé, `PRODUIT`, `AUCUNE` ou un code ; code inconnu = erreur de ligne), réservées à l'administration quand elles
  changent, code TOTP à l'application comme pour un prix, journalisées. L'installation obligatoire reste réglée dans la
  fiche produit. — *anomalie installation par variante, 2026-12-25*
- **À reporter dans la boutique informatique** : sans objet (installation propre à l'électroménager).
- [x] Planning complet des techniciens (**E2d**) : le cahier §4 est fait (E2a à E2d), hors liste de contrôle.
- [x] Photos d'intervention réduites dans le navigateur (`reduirePhoto`). — *§4.4*

### Anomalie corrigée : installation par variante (V63, 2026-12-25)
- [x] La prestation d'installation suit la **variante** (puissance) et non plus seulement le produit : un split 2,5 CV
  s'installait au prix d'un 1,5 CV (fiche, panier, commande, packs, duplication). Trois états par variante : celle du
  produit (par défaut), une prestation propre, ou sans installation (contrainte en base : jamais les deux). Une prestation
  propre désactivée ne retombe **jamais** sur celle du produit. Fiche : « L'installation n'est pas proposée en ligne pour
  cette puissance » avec lien WhatsApp.
- [x] Installation obligatoire : refusée (admin, CSV) si une variante n'a pas d'installation active ; la désactivation
  d'une prestation dont dépend une variante d'un tel produit est refusée ; la suppression compte aussi les variantes.
- [x] Panier : prix d'installation vu enregistré (`ligne_panier.prix_installation_vu`, rempli par V63 avec la prestation
  du produit ; à défaut, comparé à elle). Prix changé ou installation plus proposée : le client est prévenu et doit
  accepter avant de commander. Une commande passée garde son prix (`ligne_commande`).
- [x] Prestations : plage de puissance facultative (`puissance_cv_min`, `puissance_cv_max`), avertissement dans la fiche
  produit admin si une variante en sort. Choix de l'installation d'une variante réservé à ADMIN et SUPER_ADMIN, journalisé
  (`VARIANTE_INSTALLATION_MODIFIEE`, ancienne et nouvelle valeur).
- [x] Démonstration : splits 2 et 2,5 CV sur `INST-SPLIT-25`, Gree 1 CV sur `INST-SPLIT-15`, Gree 3 CV sans
  installation. Correction d'une base déjà chargée : une seule fois (table `correction_demo`, même transaction), seulement
  sur les variantes jamais réglées au journal ; un choix de l'administration n'est jamais écrasé.
- [ ] **Anomalie à traiter à part — une ancienne commande ne doit pas changer de garantie** : `GarantieService` lit la
  garantie d'installation en direct sur la prestation (`prestation.garantie_mois`) au lieu d'une valeur figée à la
  commande ; modifier la prestation change la garantie des installations déjà vendues.
- [ ] **Constat, non corrigé** : la prestation **du produit** se règle par `/api/admin/produits/**`, ouvert à
  GESTIONNAIRE_STOCK (fiche produit), alors que celle d'une variante est réservée à l'administration. À aligner (le CSV
  exige déjà l'administration pour les deux colonnes quand la valeur change).

### E3 — packs (fait le 2026-12-10, sur `phase-e3`)
- [x] Packs à prix fixe (V53, ADR 0018) : composition de variantes et de prestations, ventilation au prorata sur les lignes
  de commande et de facture, stock par composant, panier, un seul rendez-vous, économie réelle seulement, codes promo
  exclus par défaut, retour au prix ventilé, flux et achat sous la référence du pack, statistiques, administration.
- [x] **Fusion d'E3 dans `main`** : faite avec l'accord du propriétaire (PR #2, 77 min de CI), sans déploiement.
- [ ] **Comptable** : valider la ventilation du prix d'un pack entre appareil et prestation (elle fixe le montant de chaque
  avoir et, plus tard, la TVA par ligne).
- [ ] Une installation de pack déjà faite n'est pas remboursée automatiquement : l'avoir est une décision de l'équipe.
- [ ] Photos propres aux packs à ajouter avant les campagnes (à défaut : celles des produits). Le flux Google ne contient
  un pack que si sa photo est hébergée sur Cloudinary, comme pour les produits.
- [ ] **Quota CI** : un autre dépôt privé du compte consomme aussi le quota partagé et `consommation.yml` ne voit qu'un dépôt.

### E4 — devis (fait le 2026-12-11, sur `phase-e4`)
- [x] Demande publique (photos privées, anti-spam), visite technique sur les créneaux d'E2, devis `DEV-2026-000001`
  versionnés avec PDF, lien signé, acceptation et refus, commande « sur devis » avec réservation du stock, versements saisis
  à la main (TOTP, journal), encaissement du solde par le technicien, poses sur plusieurs jours, expiration et relance à J-5,
  produits « sur devis », événement Lead (V54, ADR 0019).
- [x] Quantités de suppléments **prévues** saisies dans le devis, reprises sur la feuille de route et signalées à la fin de
  l'intervention (« déjà comptées »). — *décision du 2026-12-10*
- [ ] **Fusion d'E4 dans `main`** : sur accord du propriétaire (prévue en janvier, après la remise à zéro du quota CI).
- [ ] **Comptable** : facture d'une visite technique payante **non déductible** (aujourd'hui : encaissement journalisé, sans
  facture) et facture d'**acompte** (la facture est émise à la livraison, pour le total).
- [ ] **Juriste** : conditions imprimées sur le devis, valeur de l'acceptation en ligne, remboursement de l'acompte.
- [x] Lead envoyé aussi par l'API Conversions (même `event_id` que le pixel) ; commandes sur devis dans le fichier Google
  des conversions hors ligne, sans dépendre de la page de suivi (V55). — *décision du 2026-12-11*
- [ ] **Premier import Google réel** : vérifier les colonnes `GBRAID`/`WBRAID` (non documentées pour l'import par fichier ;
  Google pousse vers Data Manager). Le nom de conversion « hors ligne » couvre aussi les devis.
- [x] Date de pose choisie par le client seulement après l'acompte (sauf devis sans acompte) ; l'équipe peut la fixer
  avant. — *décision du 2026-12-11*
- [ ] Aucun e-mail au client quand son acompte confirme la commande : il n'est donc pas prévenu qu'il peut choisir sa date
  (seule la page de suivi le montre).
- [ ] Sur la base de démonstration existante, cocher « Vendu sur devis » sur les chambres froides (le chargeur de démo ne
  réécrit pas les produits déjà créés).

### E5 — paiement en plusieurs fois
- [x] Acompte + solde et échéancier avant livraison ; crédit après livraison : interface seulement (réglage `credit_prevu`,
  option grisée « bientôt disponible », aucune logique). — *cahier §7*
- [x] Un seul mécanisme d'acompte : les acomptes/soldes de devis (`reglement_commande`) sont recopiés dans `echeance_commande`
  par V57 (idempotent). Les lignes ACOMPTE/SOLDE de l'ancienne table restent lues en doublon de sécurité.
- [ ] **Retrait en deuxième temps** (règle 12) : une version ultérieure cessera d'écrire dans `reglement_commande` (sauf
  VISITE) puis retirera ses lignes ACOMPTE/SOLDE.
- [ ] **Juriste** : section CGV « Paiement en plusieurs fois » (site de démonstration), annulation et remboursement après
  retard, **frais de dossier (0 FCFA par défaut, à valider avant toute valeur non nulle)**, crédit après livraison. — *§7*
- [ ] **Comptable** : pas de facture par acompte, un reçu numéroté non fiscal par versement (`REC-AAAA-NNNNNN`), facture
  finale à la livraison pour le total ; traitement des sommes encaissées avant livraison. — *§7*
- [x] Retard : sans somme versée, annulation automatique après le délai de grâce ; avec somme versée, liste « retards à
  traiter » (rappel téléphonique) et décision de l'admin avec TOTP et journal. — *décision du 2026-12-12*
- [ ] Remboursements d'un échéancier annulé : à effectuer à la main par l'équipe (liste « remboursements à faire »), aucun
  remboursement automatique vers PayDunya.
- [ ] Aucun SMS de rappel (e-mail seulement), pas de rappel par WhatsApp.
- [ ] Facture finale : la mention des sommes déjà versées par versement reste à ajouter au PDF (le total y figure).
- [ ] Piège corrigé : un compteur global (requêtes SQL) comptait les fils d'autres tests ; il est désormais limité au fil du
  test. Toute nouvelle mesure globale doit l'être aussi.

### E6 — supprimée (décision du 2026-12-12)
- [x] Livraison par zone inchangée : un tarif par zone, pas de grille zone × classe, pas de supplément multi-articles. La
  classe de livraison saisie sur les produits reste **inutilisée** dans le calcul. Les zones des régions restent telles quelles.
- [x] Date de livraison prévue pour toutes les commandes : reprise en **E7**.

### E7 — date de livraison, facture, après-vente, SEO, suivi
- [x] Date de livraison prévue pour **toutes** les commandes (délai de zone à la confirmation, affichage, e-mail, modifiable).
- [x] Facture finale : sommes déjà versées, reste dû, numéros de reçus.
- [x] SAV depuis le compte (V60) : commande, appareil, description, photos privées (envoi signé, dossier `sav` non public),
  garantie calculée avant l'envoi (couvert / payant), intervention SAV dans le circuit E2 (rendez-vous de type `SAV`,
  affectation, technicien, photos, attestation, caisse si payant), statuts reçue / planifiée / en cours / résolue / refusée
  (motif obligatoire), e-mail à chaque changement, liste d'administration filtrable.
  - **Garantie fabricant** : le champ existant `produit.garantie_mois` est réutilisé (pas de nouveau champ). Garantie
    d'installation : `prestation.garantie_mois` (12 par défaut) à partir de la fin de l'intervention. Un entretien est
    toujours payant ; le montant estimé d'une visite payante est le supplément de déplacement de la zone.
- [x] SEO : pages d'installation par service et par zone (`/installation`, `/installation/{service}/{zone}`), page FAQ,
  JSON-LD (LocalBusiness, Service, FAQPage sur questions visibles), sitemap (packs, services, zones, FAQ), `noindex` +
  `Referrer-Policy: no-referrer` des pages à jeton et de `/technicien` (nginx, test `PagesAJetonNonIndexeesTest`).
  - [ ] **Contenus à relire par le propriétaire** : textes et questions des pages d'installation (`questions-installation.ts`,
    description de service et de zone) et de la FAQ (`questions-faq.ts`) ; délais, prix et garanties annoncés.
  - **Adresses** : enregistrées en base (V61, colonnes `slug` des prestations et des zones, attribuées par un déclencheur
    à la création). Renommer un service ou une zone donne une nouvelle adresse ; l'ancienne reste dans `historique_slug`
    et répond par une 301 vers la page actuelle (une seule redirection, même si les deux ont changé). Seules les zones où
    l'installation est proposée ont une page.
- [x] Suivi publicitaire contrôlé de bout en bout (`suivi-evenements.mjs`, ajouté au job `parcours`) : après consentement,
  `view_item`, `add_to_cart` (produit avec installation et pack, référence du flux), `begin_checkout`, `commande_livraison`
  et `generate_lead` partent **une seule fois** ; aucun `purchase` du navigateur (livraison, acompte, échéances, devis : le
  vrai achat part du serveur, API Conversions et fichier Google) ; rien sans consentement. Les packs sont dans les flux
  Meta et Google (`FluxProduitsTest`). Même `event_id` pixel / dataLayer : contrôlé avec `PIXEL=1` (pixel configuré) ; le
  contrôle sans pixel porte sur le dataLayer.
- [x] Cibles tactiles : champs mesurés par leur zone bordée (44 px), fichiers de devis, fil d'Ariane, page 404 et liens de
  la FAQ corrigés ; plus aucune cible < 44 px à 360 px sur les pages publiques (`cibles-publiques.mjs`). Reste, à 1280 px
  seulement, des boutons de 32 px (≥ 24 px, toléré).
- [x] Captures du tunnel « Payer en plusieurs fois » à 360 et 1280 px : `captures-e7-plusieurs-fois.mjs`.
- [ ] **Idée pour plus tard** : contrats d'entretien (nettoyage annuel des climatiseurs) comme prestation récurrente.

### E8 — recette et mise en ligne
- [x] ~~**Prévoir que les deux boutiques partagent un même VPS**~~ — **abandonné** (ADR 0021 : projets indépendants, un serveur chacun, rien à renommer ni à router en commun). Texte d'origine : chemins `/srv` distincts (aujourd'hui `/srv/boutique`,
  `boutique.sh` et les unités `boutique-*` sont identiques dans les deux dépôts), minuteries distinctes, ports internes
  distincts et **frontal nginx commun avec routage par domaine**, sauvegardes (compartiments, clés, rétention) et
  surveillance (contrôles, alertes) séparées. **Ne pas installer cette boutique sur le serveur de l'autre avant cela.**
- [ ] Revoir la mémoire et le disque nécessaires pour deux boutiques sur la même machine, et les guides de
  `docs/exploitation/`. — *décision (validation du plan E0)*

## Règles permanentes (toutes les phases)

- [ ] Un service qui modifie des variantes puis renvoie le produit le **relit** (`saveAndFlush` puis
  `entityManager.refresh`) : `prixMinimum` et `stockTotal` viennent d'un trigger. Un test de service le
  vérifie dans chaque service concerné. — *ADR 0004 §2, bilan 1*
- [ ] Un DTO mis en cache qui change de forme → incrémenter `CachesPublics.VERSION_FORMAT` et ajouter
  l'empreinte dans `FormatCachesTest`. — *bilan 3, décision (validation du bilan 3)*
- [ ] Aucune réponse personnalisée (compte, admin, panier, commande) n'est marquée `public` ni mise en cache :
  `no-store`. — *décision (validation 3a)*
- [ ] Toute image diffusée (pages, JSON-LD, Open Graph, flux) passe par une URL Cloudinary transformée, jamais
  l'original. — *ADR 0005 §4*

## Phase 4 — panier et commande

- [x] Factures `FAC-2026-000001` : numérotation chronologique continue **sans trou**, attribuée au paiement
  confirmé, via une table `compteur_facture` verrouillée (pas une séquence) ; tests de concurrence et
  d'annulation. Les numéros de commande peuvent avoir des trous. — *ADR 0004 §4, bilan 1*
- [ ] Décrément du stock à la commande : relire le produit si on le renvoie (règle permanente ci-dessus).
  — *ADR 0004 §2*
- [x] Panier et commande en `no-store` (règle permanente ci-dessus). — *décision (validation 3a)* (4a, 4b)
- [ ] Modèle de facture et d'avoir (mentions légales, HT / TVA / TTC ou « TVA non applicable ») **validé par le
  comptable** : modèle Thymeleaf isolé, facile à modifier. — *décision (validation du plan de la phase 4)*
- [x] 4c — `PaydunyaFournisseur`, notification (webhook) et tests de contrat (`MockRestServiceServer`), d'après la
  documentation HTTP/JSON résumée par le propriétaire. Mobile money masqué sans les trois clés ; paiement à la
  livraison inchangé. Points supposés listés dans l'ADR 0008 §7. — *ADR 0008 §7*
- [ ] 4c — **Option carte bancaire** : non proposée. Seul l'identifiant `card` est documenté ; on ne sait pas
  savoir si le compte l'a activée. À reprendre après le premier test réel. — *décision (plan, point 3)*
- [ ] Wave Business direct : ajouter un `FournisseurPaiement` quand le compte est ouvert. — *ADR 0008 §7*
- [x] 4c — Vérification serveur à serveur (`ConfirmationPaiementService`), avant toute écriture, hors transaction ;
  avant d'annuler une commande échue, la tâche d'expiration interroge le prestataire (injoignable : annulation
  reportée jusqu'à `grace-verification-paiement`). Paiement tardif : commande réactivée si le stock le permet,
  sinon « à rembourser » avec alerte, e-mail et message au client et mention sur la page de suivi.
  — *validation du plan, points 3 et 15, ADR 0008 §7*
- [x] 4c — Page de retour `/commande/retour/:jeton` (noindex, no-referrer) : le statut vient du serveur, jamais de
  l'adresse. — *ADR 0008 §7*
- [ ] 4c — Le webhook PayDunya appellera `ConfirmationPaiementService.confirmer` (qui vérifie auprès du
  prestataire puis appelle `ReceptionPaiementService`, seul chemin vers `PAYEE`), y compris pour une facture déjà
  `ANNULE` (remplacée) : l'argent est là. Le webhook répond vite et ne fait aucun appel réseau avant d'avoir
  répondu si le prestataire l'exige. — *corrections de la 4b, ADR 0008 §7*
- [x] 4c — Client HTTP du prestataire : délais courts (connexion 3 s, lecture 10 s), aucun réessai à la création,
  2 réessais sur la lecture seulement. À régler à la réception de la documentation : `validite-facture` sur la
  validité réelle d'une facture PayDunya (au moins `delai_paiement_mobile_minutes`). — *validation 4b, ADR 0008 §7*
- [x] 4c — Adresse de retour du prestataire indépendante du jeton de suivi (jeton de retour dédié, empreinte
  stockée, masqué dans les journaux). — *validation 4b, ADR 0008 §7* 
- [x] 4d — Version texte des e-mails de commande (`commande-recue.html` n'a que le HTML) : même règle que
  l'engagement « Sans phase fixée ». — *bilan 1*
- [ ] Statut `PAYEE` fixé **uniquement** par la vérification serveur à serveur du prestataire (jamais par la page
  de retour du navigateur ni par le seul corps d'une notification). — *décision (plan de la phase 4)*
- [ ] Phase 4d — **Comptable** : valider le régime de TVA (défaut « TVA non applicable »), la méthode d'arrondi (ADR 0008 §11), les mentions et le gabarit PDF ; passer le régime à « assujetti » le cas échéant (le « TTC » du site apparaît alors). — *décision 2 de la 4d*
- [ ] Phase 4d — Renseigner raison sociale, NINEA, RCCM et siège (`PUT /api/admin/parametres/facturation`) avant le lancement : le démarrage en production est refusé sinon. — *décision 1 de la 4d*
- [x] Phase 5 — Écran « Mes factures » du compte client : facture et avoirs depuis le détail de commande. — *4d, 5c*
- [x] Phase 6 — Écrans admin : mentions de facturation (**6e**, section « Facturation et TVA » des paramètres, avec aperçu « APERÇU » et réauthentification TOTP). Faits en 6b : liste des factures et avoirs, bouton « Livrer et encaisser », émission d'un avoir (par le retour client ou la régularisation). — *4d*
- [x] Phase 6 — Geste « **retour client** » : crée l'avoir ET la remise en stock en une seule action (aujourd'hui l'avoir est une pièce comptable seule). — *décision 3 de la 4d* — **fait en 6b (suite)**
- [x] Phase 6 — Écran de régularisation des **écarts d'encaissement** (`commande.ecart_encaissement`) : encaissement complémentaire ou avoir, puis `ecart_regularise_le`. — *décision 4 de la 4d* — **fait en 6b (suite)**
- [x] Fin de la phase 4 — Captures mobile (360/390/768/1440) du panier, du tunnel, de la confirmation, du suivi avec facture et du retour de paiement (`docs/captures/phase-4/`, hors Git) ; accueil mobile 364 Ko ; Lighthouse lu. — *CLAUDE.md* (bilan 4)
- [x] Phase 4 (bilan) — Pied de page : les pastilles Wave, Orange Money, Free Money et Carte bancaire s'affichent
  même quand le mode n'est pas activé. Corrigé : `modesPaiement` dans les paramètres publics (mobile money seulement
  avec les clés, carte jamais tant qu'elle n'est pas activée), pied de page et bandeau de confiance dynamiques.
  — *captures de recette*
- [x] Phase 4 (bilan) — Le bouton WhatsApp flottant recouvre le lien de suivi (page de suivi, 360 px) : le décaler
  ou le masquer sur cette page. Corrigé : le bouton reste visible sur mobile (canal de vente majeur) avec espace réservé
  sous le pied de page (`--reserve-whatsapp`), absent des pages à barre fixe (fiche, panier, commande), effacé quand un
  champ a le focus et pendant le défilement vers le bas. Critère : chaque élément reste atteignable (audit Playwright
  à 360/390/768/1440 px, 0 inatteignable). — *captures de recette, validation des correctifs*
- [x] Phase 4 (bilan) — Ajouter `/suivi/:jeton` et `/commande/retour/:jeton` au workflow Lighthouse (fait ; avant :
  accueil, catégorie, fiche, panier, commande). Le SEO à 69 (accueil) et 54 (panier, commande) vient de
  `noindex` en CI (`INDEXATION_AUTORISEE=false`) : à re-mesurer en production. — *Lighthouse, bilan 4*
- [ ] Phase 4 (bilan) — Noms en arabe (et autres écritures à mise en forme complexe) : écrits « ? » sur le PDF. Si la
  clientèle en demande, ajouter un moteur de mise en forme (HarfBuzz) et une police arabe en sous-ensemble. Le nom
  exact reste dans la facture archivée. — *test de la police, bilan 4*
- [ ] Rappel de méthode — Tout champ ajouté à un DTO mis en cache impose de monter `CachesPublics.VERSION_FORMAT`
  et d'ajouter l'empreinte dans `FormatCachesTest` (la CI l'a rappelé : commit « afficherTtc »). — *bilan 4*
- [ ] Phase 6 — Textes saisis par l'admin (bannières, éléments de confiance, pages) : avertir quand un texte cite Wave,
  Orange Money, Free Money ou la carte alors que ce moyen n'est pas actif (aujourd'hui seul l'élément « paiement » du
  bandeau est recalculé automatiquement ; les bannières et pages sont du texte libre). — *correctifs post-phase 4*

## Phase 5 — compte client

- [x] Un seul rafraîchissement de session à la fois entre onglets (Web Locks / BroadcastChannel) : deux
  rafraîchissements simultanés déconnectent l'utilisateur. — *ADR 0003 §4, bilan 1*
- [x] Jeton d'accès gardé en mémoire uniquement ; rafraîchir après la vérification de l'e-mail (le JWT garde
  `emailVerifie=false` jusque-là). — *ADR 0003, bilan 1*
- [x] Pages `compte/verifier-email` et `compte/nouveau-mot-de-passe` : renvoient le jeton en POST et servent
  `Referrer-Policy: no-referrer`. — *ADR 0003 §12, bilan 1*
- [x] Le SSR ne relaie pas `X-Forwarded-For`. — *bilan 1*
- [x] Suppression de compte = anonymisation partielle (V23) : refusée tant qu'une commande n'est pas livrée,
  annulée ou remboursée (ni remboursement à faire, ni SAV ouvert) ; confirmation par mot de passe + mot SUPPRIMER ;
  factures et coordonnées qu'elles exigent conservées, suivi publicitaire effacé, commandes sans facture sans
  coordonnées ; adresses, panier, sessions, jetons, alertes supprimés ; consentements et changements d'e-mail
  anonymisés ; compteurs Redis de l'e-mail et du téléphone oubliés ; e-mail de confirmation. Testé de bout en bout
  (base, Redis, Mailpit). — *ADR 0004 §3, 5d*
- [ ] Durée de conservation des factures et de leurs coordonnées (10 ans OHADA ?) à confirmer avec le comptable ;
  purge automatique à écrire une fois la durée fixée. — *ADR 0004 §3, ADR 0008 §8, 5d*
- [x] Redis : les clés de limitation par adresse IP (hors identité du compte) expirent seules ; durée de vie maximale
  **une heure** (`DureeCompteursTest`, `LimitationDebitTest`). — *5d*
- [ ] Jeton d'accès déjà émis : valable jusqu'à 15 minutes après la suppression (la session et le compte n'existent
  plus, les routes du compte répondent 404). Acceptable ; à réexaminer si la durée augmente. — *5d*
- [x] « Télécharger mes données » (droit d'accès) : JSON lisible (profil, adresses, commandes, consentements, avis),
  mot de passe exigé, `no-store`, sans secret ni suivi publicitaire. — *5d*
- [ ] Phase 8 : la liste « Mes avis » du compte est prête mais vide ; elle se remplit quand les avis existeront
  (modération, réponse de la boutique). — *5d*
- [x] Rattacher à son compte les commandes passées en invité : **e-mail identique (sans casse) ET vérifié, jamais par
  le téléphone seul**, idempotent, journalisé (`rattachement_commande`), e-mail récapitulatif ; déclenché à la
  vérification de l'e-mail, à la réinitialisation, au changement d'e-mail confirmé et à la connexion. Le lien de suivi
  invité reste valable. Risque résiduel accepté (décision 1). — *ADR 0008, 5b*
- [x] Avis d'un compte supprimé signés « Client vérifié » si `achatVerifie`, « Client » sinon, et restent publiés. — *ADR 0004 §3, 5d*

## Phase 6 — back-office

- [x] Écrans du service client et du service financier pour les routes existantes : « Renvoyer le lien de suivi »
  (`POST /api/admin/commandes/{numero}/renvoyer-lien-suivi`), liste des paiements « à rembourser »
  (`GET /api/admin/paiements`) avec action « marquer remboursé ». — *corrections de la 4b* — **fait en 6b**
- [ ] Double authentification TOTP **obligatoire** pour SERVICE_CLIENT, GESTIONNAIRE_STOCK, ADMIN et
  SUPER_ADMIN : connexion en deux temps, enrôlement imposé, secret chiffré, codes de secours, limitation et
  anti-rejeu, réinitialisation par SUPER_ADMIN seulement. — *ADR 0003 « À traiter », section Phase 6*
  **6a : backend fait** (ADR 0009) ; reste l'interface (`/admin/connexion`, invitation, réauthentification, utilisateurs, journal,
  mon compte), nginx `/admin`, `robots.txt`, Lighthouse admin, captures.
- [x] 6b — E-mail à l'équipe pour chaque nouvelle commande (priorité à celles à confirmer, paiement à la livraison),
  destinataires configurables dans les paramètres ; actualisation de la liste toutes les 30 s avec ETag/If-None-Match. — *décision 6a* — **fait en 6b**
- [x] 6b (suite) — Écrans de **retour client**, de **régularisation des écarts d'encaissement** et de la **liste des factures et
  avoirs** (recherche, période, PDF, export CSV réauthentifié). Les **mentions de facturation** passent en 6e.
- [x] 6b (compléments) — **Clôture d'un écart en perte** (motif, code TOTP, journal, sortie de la liste active, liste des
  clôturés, ligne dans l'export CSV) et liste **« À remettre au client »** avec « Marquer remis » (montant, qui, quand, moyen).
- [ ] 6b (compléments) — **Traitement comptable de la perte** (compte de charge, TVA sur l'écart) : à valider avec le comptable ;
  la ligne « Écart clôturé en perte » du CSV est un montant négatif sans HT ni TVA en attendant. — *demande 6b*
- [x] 6b (suite) — Retour client sur un paiement à la livraison : suivi par la liste « À remettre au client » (voir ci-dessus).
- [ ] 6b (suite) — Un paiement en ligne remboursé en partie (plusieurs retours) est suivi par un seul montant « à rembourser » :
  si un second retour arrive après le remboursement du premier, le paiement repasse « à rembourser » pour le seul nouveau montant.
- [x] 6b — Statistiques des motifs d'annulation : le endpoint `GET /api/admin/commandes/statistiques-annulation` existe, son
  affichage fait dans le tableau de bord (**fait en 6g**, sur la période choisie). — *décision 6b*
- [ ] 6b — Seuils de `niveauAlerte` (historique du numéro : risque / prudence) à ajuster après quelques semaines de données réelles.
- [ ] Plus tard — notification **WhatsApp** à l'équipe quand l'API WhatsApp sera disponible. — *décision 6a*
- [ ] 6b/6c — Lignes de journal **détaillées** (avant/après) pour les routes qui n'ont encore que la ligne générique :
  médias produit, images des paramètres, images de bannières. — *ADR 0009 §9*
- [ ] 6b — Réauthentification TOTP aussi pour : marquage « remboursé » (**fait en 6b**), avoirs et retours clients, exports de données clients,
  réglages de paiement (annoter `@ReauthentificationRequise` et compléter `MatriceAdministrationTest`). — *ADR 0009 §8*
- [x] 6b — Notifier le client (e-mail + NotificationClient) à la confirmation d'une commande à la livraison et à l'annulation (avec motif). — *décision 6a*
- [x] Supprimer un produit déjà commandé : **refusé** (409 `PRODUIT_DEJA_COMMANDE`, on le retire à la place) ; un produit jamais
  commandé se supprime définitivement (médias Cloudinary compris, code TOTP). — *ADR 0004 §1* — **fait en 6c** (décision : refus
  plutôt que désactivation silencieuse).
- [x] Supprimer une **variante** (même règle : refus si commandée, sinon suppression) : pas d'écran ni de route en 6c ; on désactive
  la variante. — *ADR 0004 §1* — **fait le 2026-12-29** (voir « Suppression d'une seule variante »).
- [x] « Retirer un produit » (`Produit.retirer`, choix du remplaçant) distinct de « masquer » (`actif=false`) :
  retiré = 301 vers le successeur ou 410, masqué = 404. — *ADR 0007 §4, bilan 3* — **fait en 6c** (API et bouton ; le choix du
  remplaçant par l'écran reste à ajouter, l'API l'accepte déjà).
- [ ] Saisie de la politique de retour et de l'adresse de la boutique physique (`ParametresSite`, V15).
  — *ADR 0007 §6, bilan 3*
- [x] Formulaires : avertissements de format des bannières, rattachement des images aux bannières. — *ADR 0005, bilan 2* — **fait en 6f-1**
  (texte alternatif prérempli : **fait en 6c** pour les photos produit ; suppression d'une variante : voir plus haut)
- [ ] Formulaires des promesses commerciales (`messageBarreSuperieure`, `elementsConfiance`). — *ADR 0004 §6*
- [x] Renommer `CatalogueModifie` (il vide aussi le cache des paramètres) → `DonneesPubliquesModifiees`. — *bilan 2* — **fait en 6e**
- [ ] Back-office des commandes : liste et détail (`/api/admin/commandes` ne propose aujourd'hui que la file
  « à confirmer » et les routes confirmer/annuler), historique, filtres. — *ADR 0008 §5, bilan 4b*
- [ ] Saisie des réglages de commande dans `ParametresSite` : paiement à la livraison (activé, plafond,
  commandes non confirmées par numéro, délai d'annulation), délai du paiement mobile, quantité maximale par ligne
  (et `quantite_max` par variante). — *décisions 5 et 6 du plan de la phase 4, ADR 0008*

### Ajoutés pendant la 6c (produits et médias)

- [ ] 6c — **Vidéos envoyées directement à Cloudinary** (signature puis déclaration) : l'API existe, l'écran des photos ne propose
  que les images et les liens YouTube. À ajouter avant la validation de la 6c si la boutique filme ses produits.
- [x] 6c — Choix du **produit remplaçant** dans la fenêtre « Retirer du catalogue » : recherche, aperçu 301/410 donné par le serveur,
  refus de soi-même et des boucles — **fait en 6d** (`d22f85c`).
- [ ] 6c — La liste ne distingue pas un **brouillon** d'un produit **masqué** (même état en base : `actif = false`). Ajouter un
  indicateur « jamais publié » (variante `deja_publiee`) si l'équipe en a besoin.
- [x] 6c — **Import CSV et code TOTP** : l'aperçu n'en demande jamais ; l'application l'exige seulement si l'import change (ou crée avec)
  un prix, un prix barré ou l'activation d'une variante (contrôle avant toute écriture, sur un aperçu du même fichier). Les imports de
  textes, caractéristiques, GTIN et MPN n'en demandent pas. — *demande 6c* — **fait**
- [ ] 6c — Import CSV : la création de variante et le changement de prix sont **réservés à l'administration** ; un
  GESTIONNAIRE_STOCK importe seulement les textes, caractéristiques, GTIN/MPN et renommages de SKU autorisés.
- [ ] 6c — Réglages : `boutique.import-catalogue.*` (5 Mo, 2 000 lignes, 20 000 lignes d'export) et `NGINX_TAILLE_MAX_IMPORT`
  (6 m, marge d'encodage multipart). Les deux limites doivent rester cohérentes si on les change.
- [ ] 6c — Éditeur de description : `document.execCommand` (déprécié mais pris en charge partout). À remplacer si un navigateur le
  retire ; le serveur nettoie de toute façon le HTML (OWASP).
- [x] 6c — **Captures et mesures mobiles** (`parcours-produits.mjs` : 360, 390, 768, 1440 px, débordement, zones tactiles, champs en 16 px ;
  `parcours-correction-rapide.mjs` : prix, texte alternatif, masquer/publier à 360 px avec contrôle du site public ; `mesure-poids.mjs` :
  accueil mobile 358 Ko) — **faits**, à rejouer à chaque phase qui touche l'administration.
- [ ] 6c — Les champs de variante du formulaire n'ont pas d'attribut `name` dans le DOM (`[name]` va à `ngModel`) : sans effet pour
  l'usage, mais l'autocomplétion du navigateur ne les reconnaît pas. À régler avec `[attr.name]` si besoin.
- **Sans objet** (propre au poste de la boutique informatique) : 6c — Le compte de démonstration des captures est `captures@exemple.sn` (`DEMO_ADMIN_EMAIL` du `.env` local) : `admin@exemple.sn`
  existait déjà en base locale avec un autre mot de passe, et l'import de démo ne l'écrase pas.
- [ ] 6c — Lignes de journal détaillées pour les **médias produit** (toujours la ligne générique) ; celles des produits et variantes
  (avant/après) sont faites.
- [x] 6d — Le **stock** n'est pas modifiable dans la fiche produit (422 `STOCK_NON_MODIFIABLE`) : passe par les mouvements de stock
  (réception, ajustement motivé, inventaire) — **fait en 6d**.

### Ajoutés pendant la 6d (catalogue et stock)

- [x] 6d — Test Angular instable de la page catégorie : timing retiré (`pomperJusquAuRepos`), suite complète rejouée plusieurs fois — **fait**.
  La cause exacte de l'échec sous charge n'a jamais pu être reproduite : le test ne parie plus sur aucun délai.
- [ ] 6d — **Collections** : l'administration existe, mais la **page publique** `/promo/{slug}` n'est pas encore construite (elle doit
  ignorer les produits masqués, respecter la période et poser `noindex` si `indexable = false`) ; pas de bannière envoyée depuis l'écran ;
  pas de redirection 301 quand l'adresse change (aucune adresse publique à protéger tant que la page n'existe pas).
- [ ] 6d — Stock : un mouvement **RETOUR** manuel n'est pas proposé. Il exige une commande (contrainte en base) : il naît du geste
  « retour client » de la 6b. Une entrée sans commande se fait par une réception, une correction par un ajustement.
- [ ] 6d — Stock : le **code-barres (GTIN) appartient au produit**, pas à la variante : un code lu peut renvoyer plusieurs variantes
  (la personne choisit). Un GTIN par variante demanderait une migration (et le flux Merchant Center de la phase 7 le réclamera).
- [ ] 6d — Stock : la lecture par l'appareil photo (`BarcodeDetector`) n'est testée qu'avec un faux navigateur ; à essayer sur un vrai
  Android avec Chrome avant le lancement. Sans cette API, le champ de recherche accepte le code saisi.
- [ ] 6d — Stock : l'inventaire se fait **variante par variante** (pas de session d'inventaire avec liste de lignes ni rapport d'écarts).
- [ ] 6d — Stock : la liste des statuts qui réservent du stock est écrite en SQL dans `StockAdminService` : la centraliser avec
  `StatutCommande` si un statut est ajouté.
- [ ] 6d — Catégories : l'ordre se règle par boutons **monter / descendre** (utilisables au doigt), pas par glisser-déposer.
- [ ] 6d — Images de catégories et de marques : seule la ligne générique du journal est écrite (comme les médias produit en 6c).
- [ ] 6d — Caractéristiques : la clé technique est **immuable** (les fichiers d'import s'en servent) ; renommer = créer puis supprimer.
- [ ] 6d — `CachesPublics.VERSION_FORMAT` reste à 3 : aucun DTO public mis en cache n'a changé en 6d.
- [x] 6d — Captures et mesures mobiles de la 6d à 360, 390, 768 et 1440 px (`parcours-catalogue-stock.mjs`) — voir le rapport.

## Phase 7 — flux produits, Merchant Center, Meta

- [x] Tarif de livraison : rien dans les flux ni dans le JSON-LD, réglage dans les comptes des régies (option c).
  — *ADR 0007 « Limites », décision de la phase 7*
- [x] Flux sans produits retirés ni masqués ; `id` = SKU de la variante, identique aux `item_id` /
  `content_ids` des événements de suivi (7d). — *ADR 0004 §1, ADR 0007, CLAUDE.md*
- [x] Images des flux en URL transformée (7d). — *ADR 0005 §4*
- [x] `ConsentementService` branché sur le bandeau de consentement (cookie `em_consentement`, 6 mois) : `gclid`,
  `fbclid`, `_fbp`, `_fbc` ne sont enregistrés qu'avec le consentement publicitaire (7a). — *décision 7 du plan de la
  phase 4, ADR 0008 §9*
- [x] Événement « achat » côté serveur (API Conversions de Meta, import Google Ads), `event_id` `achat-CMD-…` partagé
  avec le navigateur (7c). — *ADR 0008 §10, ADR 0010*
- [x] `SuiviService` rempli (dataLayer GA4, pixel Meta), articles de l'achat avec marque et catégorie (7b).
  — *ADR 0008 §10*
- [ ] Vrai prestataire WhatsApp/SMS derrière `NotificationClient` (journal seulement aujourd'hui).
  — *décision (validation 4b, point 5)*

### Phase 7a — consentement (fait)

- [x] Bandeau (nécessaires, audience, publicité), « Tout refuser » au même poids que « Tout accepter », lien
  « Gérer mes cookies » dans le pied de page, Google Consent Mode v2 (tout refusé par défaut) et consentement du
  pixel Meta, par `SuiviService` (point d'entrée unique). — *demande de la phase 7*
- [x] Consentement par défaut **refusé** ; valable 6 mois ; relu par le serveur dans le cookie, jamais dans le corps
  d'une requête ; gardé sur la commande (`consentement_publicitaire`, V36) pour les envois différés.
- [ ] **Envoi serveur vers GA4 (Measurement Protocol)** pour le chiffre d'affaires des commandes à la livraison :
  le navigateur n'envoie plus `purchase` à la commande (`commande_livraison` seulement), donc GA4 ne voit pas ces
  ventes. À faire plus tard. — *décision 2 de la phase 7, ADR 0008 §10*
- [ ] **Page de confidentialité à faire relire par un juriste** : liste des cookies et finalités mise à jour dans le
  modèle (les pages déjà créées gardent leur ancien texte : à reprendre dans l'administration). Points à valider :
  `em_attribution` (origine de la visite, sans identifiant, hors consentement), transferts vers Google et Meta.
- [ ] Le choix du bandeau n'est lu par le serveur que si le cookie est envoyé (même domaine) : en développement avec
  l'API sur un autre port, le serveur refuse toujours. — *7a*
- [ ] Un consentement donné après un rechargement complet de la page d'arrivée ne retrouve les `gclid`/`fbclid` que
  si l'adresse les porte encore. — *7a*

### Phase 7b — suivi navigateur (fait)

- [x] `SuiviService` implémenté (tableau 7.2 du cahier des charges) : événements GA4 dans `dataLayer` (`XOF`,
  `item_id` = SKU, `event_id` sur chacun) et pixel Meta avec `eventID` ; `page_view` à chaque navigation, jamais sur
  `/admin` ni pendant le rendu serveur. GTM et le pixel (identifiants de `ParametresSite`, format contrôlé) sont
  chargés après `load`, pendant l'inactivité.
- [x] Paiement en ligne : `purchase` (`transaction_id` = numéro, `event_id = achat-{numero}`) ; à la livraison :
  `commande_livraison`, jamais un achat. `achatASuivre` dû selon le mode de paiement, une seule fois (V35 inchangé).
- [x] Conversions améliorées de Google : empreintes SHA-256 calculées par le serveur (`HachageConversion`, réutilisé
  par l'API Conversions en 7c), envoyées seulement avec le consentement publicitaire ; aucune donnée en clair.
- [ ] `add_to_wishlist` / `AddToWishlist` : la méthode existe, aucun écran de liste de souhaits ne l'appelle.
- [x] Pixel Meta chargé **uniquement après le consentement publicitaire** : sans accord, ni script, ni file `fbq`,
  ni contact avec Meta, et les événements de ce moment-là sont abandonnés ; au retrait, `consent revoke` et plus
  aucun envoi. GTM reste chargé pour tous, signaux refusés par défaut. — *validation 7b*
- [ ] **Le TBT mesuré en CI varie fortement d'un passage à l'autre** (observé : accueil 216 ms puis 56 ms sur deux
  commits proches, sans cause dans le code ; inscription 88 puis 140 ms sur le même commit). **Aucune décision de
  performance ne doit reposer sur un seul passage** : comparer au moins deux passages du même commit, et les deux
  versions dans les mêmes conditions. — *validation 7b*
- [ ] Si une politique CSP est ajoutée un jour : autoriser `googletagmanager.com`, `google-analytics.com`,
  `connect.facebook.net` et `facebook.com`. — *7b*
- [ ] Identifiants factices `DEMO_ID_GTM` / `DEMO_ID_PIXEL_META` (CI Lighthouse seulement) : jamais en production.

### Phase 7c — conversions côté serveur (fait)

- [x] `Purchase` envoyé à l'API Conversions de Meta : paiement en ligne à la confirmation (`event_id =
  achat-{numero}`, celui du pixel), paiement à la livraison à `LIVREE` avec l'heure de livraison ; inscription
  idempotente, réessais à délai croissant, abandon après 7 jours, `test_event_code` par configuration, aucune donnée
  personnelle dans les journaux. — *ADR 0010*
- [x] Fichier d'import manuel Google Ads des ventes à la livraison par `gclid` (nom de conversion réglable, code
  TOTP, journal). — *ADR 0010*
- [ ] À la création des comptes : générer le jeton Meta (`META_CAPI_JETON_ACCES`), vérifier avec « Événements de
  test » (`META_CAPI_CODE_TEST`, **à retirer ensuite**) le dédoublonnage pixel/serveur et l'acceptation de `XOF`.
- [ ] Créer dans Google Ads l'action « importation depuis des clics », saisir son nom exact dans les paramètres,
  vérifier que l'import par fichier (qualifié d'« hérité » par Google) est proposé, et passer par « Aperçu ».
  Sinon : Data Manager.
- [x] Devise de secours (XOF par défaut, EUR à parité fixe) réglable par régie ; alerte par e-mail et compteur au
  tableau de bord quand des conversions restent en échec. — *décision (validation 7c)*
- [ ] Après une longue interruption (> 7 jours), les ventes non envoyées à Meta sont perdues : traiter l'alerte et
  surveiller le journal des conversions.
- [ ] En production, renseigner `EMAIL_ALERTES` : sans lui, l'alerte reste dans les journaux.

### Phase 7d — flux produits (fait)

- [x] GTIN et MPN facultatifs par variante (V39), repli sur le produit, un GTIN pour un seul produit : formulaire, CSV,
  flux, données structurées, stock. — *ADR 0011*
- [x] `/flux/google-merchant.xml` et `/flux/meta-catalogue.xml` : une ligne par variante active (`id` = SKU), prix et
  prix promotionnel, images Cloudinary carrées, exclusions, gzip et ETag, régénération horaire, `noindex`, actifs
  seulement avec `FLUX_ACTIFS=true`. — *ADR 0011*
- [ ] **Vérifier dans Merchant Center que le Sénégal et le XOF sont proposés** avant de compter sur Google Shopping.
  — *ADR 0011*
- [ ] En production : `FLUX_ACTIFS=true`, déclarer les deux adresses dans Merchant Center et le catalogue Meta,
  corriger les avertissements des régies, régler la livraison dans les comptes. — *ADR 0011*
- [ ] Avant la mise en ligne du catalogue réel : numéro de catégorie Google sur chaque catégorie, GTIN ou MPN sur les
  fiches, et sur les variantes dont le code diffère. — *ADR 0011*

### Phase 7e — guide de mise en route (fait)

- [x] `docs/SUIVI.md` en français simple : comptes à créer dans l'ordre, documents exigés, paramètres, variables,
  balises GTM, procédure de test, entretien. — *demande de la 7e*
- [ ] **À la création des comptes**, contrôler à l'écran les points marqués « non vérifié » dans `docs/SUIVI.md`
  (réglage `send_page_view` dans la balise Google, e-commerce depuis la couche de données, clés hachées des
  conversions améliorées, outil des événements de test, vérification d'entreprise Meta, catalogue et XOF, sources de
  données programmées) et corriger le guide. — *7e*
- [ ] Google Shopping : aucun budget avant d'avoir vu, dans un compte, le Sénégal proposé par Merchant Center.
  — *validation 7d*
- [ ] Après les essais Meta : `META_CAPI_CODE_TEST` vidé. Les factures d'essai en production sont annulées par avoir.
  — *demande de la 7e*

## Phase 8 — avis

- [ ] Avis réservés aux clients ayant une commande LIVRÉE contenant le produit (`achatVerifie = true`) si
  `ParametresSite.avisReservesAuxAcheteurs` (vrai par défaut) ; sinon ouverts, `achatVerifie` calculé.
  — *ADR 0004 §5, bilan 1*
- [ ] Publier un avis exige un e-mail vérifié. — *ADR 0003 §7*

## Avant le lancement

À faire avant d'ouvrir le site au public (la liste détaillée de la mise en production est dans la phase 9).

- [ ] **Test de paiement de bout en bout avec les clés de test PayDunya** (compte en attente des documents de
  l'entreprise) : paiement réussi, annulé, échoué, paiement après expiration ; page de retour ; commande
  réglée. — *décision (4c)*
- [ ] **Vérifier les points supposés de l'ADR 0008 §7** au premier test réel (format d'un refus de création,
  devise, `custom_data`, jeton dans l'adresse `confirm`, renvoi de notification après un 503, comportement après
  24 h, canal carte). Corriger `PaydunyaFournisseur` et ses tests de contrat selon les réponses réelles.
- [ ] **Vérifier une vraie notification PayDunya sur le serveur public** (pas de tunnel en local) : adresse de
  notification joignable, contrôle d'authenticité, réponse rapide ; puis un paiement réel de faible montant en
  production. — *décision (4c)*
- [ ] **Renseigner les mentions légales des factures** : raison sociale, NINEA, RCCM, adresse du siège, via
  `PUT /api/admin/parametres/facturation` (elles sont en base, plus en variables d'environnement ; écran en phase 6).
  Vides, les factures se génèrent quand même avec un avertissement dans les journaux en développement ; **le démarrage
  est refusé** si `INDEXATION_AUTORISEE=true` ou en profil `prod` (sauf démonstration) tant qu'une mention manque.
  À faire valider par le comptable. — *décision (4c), déplacé en base (4d)*
- [ ] **Confirmer le régime de TVA avec le comptable** : par défaut « TVA non applicable » (le site n'affiche pas
  « TTC »). Passer à « assujetti » (18 %) via la même route, après validation de la méthode d'arrondi (ADR 0008).
  — *décision (4d)*
- [ ] Renseigner `PAYDUNYA_*` (clés de production), `EMAIL_ALERTES`, activer le mobile money dans les réglages.
- [ ] **CSP** : elle reste en observation (`Report-Only`) en préproduction. Passage en blocage seulement après avoir relu
  les violations relevées (`boutique.sh csp`) avec le **vrai conteneur GTM et le vrai pixel**. — *décision (9c)*
- **Sans objet** (le dossier `electromenager` est neuf) : **Vider le dossier Cloudinary `boutique` de tout fichier de développement** avant la mise en ligne.
  — *décision (9c)*

## Phase 9 — mise en production

### Décisions à la validation du plan (2026-12-04)

nginx et certbot ; e-mails par Resend ; sauvegardes toutes les 6 h vers Backblaze B2 (Amsterdam) avec une clé sans droit
de suppression ; préproduction déployée à la main, production sur étiquette `prod-…` ; Cloudflare Registrar, DNS sans
proxy, redirection de `contact@` ; un compte Cloudinary à dossiers séparés ; flux GA4 et pixel de test en préproduction.

- [x] **Resend** : alerte (e-mail et tableau de bord) à 80 % du quota d'envoi journalier et mensuel ; dans le runbook,
  quand et comment passer à l'offre payante. — *décision 2, 9b*
- [ ] Sur le vrai serveur : vérifier un envoi réel par Resend (STARTTLS, SPF, DKIM) et la réception d'une alerte. — *9b*
- [ ] **Archivage continu des journaux PostgreSQL (WAL, restauration à un instant précis)** quand le volume de commandes le
  justifiera : avec une sauvegarde toutes les 6 h, une restauration perd les factures émises entre deux sauvegardes.
  — *décision 4*
- [ ] Test de restauration **mensuel**. — *décision 4*
- **Sans objet** (remplacé : voir « Seconde boutique ») : Lighthouse : à chaque push sur `main` qui modifie le frontend, chaque lundi et à la main ; consommation mensuelle des
  minutes suivie par `consommation.yml` (échec, donc e-mail, à 70 % du quota). — *décision 6*
- [ ] Après l'ajout éventuel d'un moyen de paiement GitHub avec limite de dépense : ajuster la variable
  `QUOTA_ACTIONS_MINUTES`. — *décision 6*
- [x] CSP en observation (`Report-Only`), rapports reçus sur `/api/rapports-csp` (limités, sans donnée personnelle,
  90 jours), résumé par `boutique.sh csp`. — *décision 7, 9b*
- [ ] **Passage en blocage** (`NGINX_CSP_ENTETE=Content-Security-Policy` dans le `.env`) après au moins deux semaines en
  préproduction puis en production, avec GTM, pixel, vidéo YouTube, envoi de vidéo et paiement essayés, et un résumé sans
  violation due au site. — *décision 7, 9b*
- [ ] **Plus tard : nonce par requête** pour les scripts (sans lui, un script injecté dans la page ne serait pas bloqué).
  — *décision 7*
- [ ] Toute nouvelle origine externe (script, image, appel, cadre) s'ajoute à la CSP
  (`infra/nginx/default.conf.template`). — *9b*
- [x] Nettoyage Cloudinary **strictement limité au dossier de l'environnement** (`preprod/electromenager`, `electromenager`) : commande
  `boutique.sh medias`, essai à blanc par défaut, délai de grâce de 7 jours ; la suppression immédiate (média retiré)
  refuse aussi tout fichier hors du dossier. — *décision 9, 9b*
- [x] **Mode préparation** de la production (mentions non obligatoires pendant la saisie, site fermé par mot de passe,
  garde-fou rétabli ensuite), avec un test qui vérifie que le site ne peut être ni indexé ni ouvert au public dans ce
  mode (`essai-serveur.sh` ; le backend refuse aussi indexation ou flux en préparation). — *décision 10, 9b*
- [x] Limites de débit : pages 10 r/s, rafale 80 ; commandes par IP 60 par heure. — *décision 11, 9b*
- [ ] Ajuster ces limites sur les journaux après quelques semaines de trafic (`limiting requests`, réponses 429).
  — *décision 11*

### 9a — serveur et réseau (ADR 0012)

- [x] Compose serveur (préproduction et production isolées), nginx frontal, accès protégé, mode préparation fermé et non
  indexable (contrôlé par `infra/serveur/essai/essai-serveur.sh`), certbot et renouvellement répétés contre Pebble,
  préparation d'Ubuntu 24.04 essayée dans un conteneur, guides SSH et installation. — *9a*
- [ ] Lancer `essai-serveur.sh` après toute modification de `infra/` ou des Dockerfiles (la CI n'en vérifie que la
  syntaxe, pour économiser les minutes). — *9a*
- [ ] Sur le vrai serveur : réseau de l'hôte, ufw, fail2ban, IPv6, Let's Encrypt réel et `certificats essayer`. — *9a*
- [x] 9b — backend : refuser `FACTURE_MENTIONS_OBLIGATOIRES=false` en production réelle hors mode préparation, le
  profil `demo` avec indexation, une URL non HTTPS et une base citant `/demo/images/` (`VerificationEnvironnement`).
  — *décision 10, 9b*
- [x] Image Docker du frontend sans fichier de démonstration, contrôlée en CI (`verifier_image_sans_demo.sh`). — *9b*
- [x] 9c : le déploiement lance `verifier_image_sans_demo.sh` sur l'image avant de la publier. — *9b, 9c*

### 9b — application
- [x] Pile Docker locale sur le dossier Cloudinary `dev/electromenager` (le profil `prod` lui faisait utiliser `electromenager`, le
  dossier de la production). — *9b*
- **Sans objet** (propre à la boutique informatique) : Logo et image de partage remis dans `dev/boutique`. Le retrait des deux anciens fichiers de `boutique` est suivi
  dans « Avant le lancement ». — *9b, 9c*
- [ ] Vérifier le listage Cloudinary réel sur un dossier non vide (l'essai à blanc de `dev/electromenager` ne trouvera aucun
  fichier). — *9b*

- [x] Premier super-administrateur : commande serveur `boutique.sh premier-admin` (aucune route HTTP, refusée dès qu'un
  `SUPER_ADMIN` existe, invitation par e-mail sans secret affiché, TOTP et codes de secours à la première connexion,
  ligne `PREMIER_SUPER_ADMIN_CREE` au journal). — *9b*

- [x] Nettoyage Cloudinary, IPv6 /64, limites de débit, CSP en observation, caméra : voir ci-dessus. — *9b*
- [ ] Vérifier le lecteur de codes-barres sur un vrai Android en préproduction, **en arrivant par la connexion
  publique** (la page se recharge une fois pour obtenir la caméra). — *9b*

### Point de référence du TBT (2026-12-04, trois passages du commit 87df9de)

**Sans objet comme référence** : chiffres mesurés sur les pages de la boutique informatique. La méthode et les engagements ci-dessous restent valables ; refaire le point de référence après E1.

TBT médian des 7 pages publiques : **196, 185 et 165 ms** (indice de machine 3029, 3440, 3523) ; par page, de 92 à
271 ms ; aucune au-dessus de 300 ms. Même fichier Angular (`chunk-CXZASTVD.js`) et même page : à indice de machine
égal, ses tâches longues durent environ le double d'un passage à l'autre (comparaison avec 6a46c9c, TBT 56 ms) : la
variation vient surtout de la machine GitHub, que l'indice ne décrit qu'en partie. `gtm.js` : 55 à 75 ms de
processeur, moins de 10 ms bloquantes.

**Décision (9a validée)** : la piste retenue est la mesure réelle ; les deux autres ne sont envisagées que si les mesures
réelles le justifient.

- [ ] Re-mesurer en préproduction avec le **vrai conteneur GTM**, puis arbitrer sur les mesures de **vrais visiteurs**
  (INP, CrUX). — *point de référence TBT*
- [ ] Seulement si ces mesures le justifient : `content-visibility` sur les sections sous la ligne de flottaison (style et
  mise en page : 160 à 400 ms). **Vérifier alors la restauration de la position au retour arrière** : la hauteur d'une
  section non rendue n'est qu'estimée (`contain-intrinsic-size`), la page peut revenir au mauvais endroit. À tester sur
  l'accueil et une liste, sur Android et iPhone. — *point de référence TBT*
- [ ] Seulement si ces mesures le justifient : hydratation incrémentale des mêmes sections. — *point de référence TBT*

### Engagements antérieurs

- [ ] **Recette sur un vrai téléphone, sur le serveur de préproduction** : tester l'ouverture réelle de **WhatsApp** (lien `wa.me`
  avec le message prérempli, modifiable) et de **l'appel** (lien `tel:`) depuis l'écran « À confirmer » et la fiche d'une commande,
  sur Android d'entrée de gamme et sur iPhone. Les liens ont été vérifiés (format, 360 px, zones de 44 px), pas l'ouverture
  des applications. — *demande 6b*
- [ ] Passe de performance : CLS du panier (0,036 dans Lighthouse, seuil « bon » 0,1). Cause identifiée : le contenu du
  panier est chargé dans le navigateur (données personnelles, pas de rendu serveur) ; une ligne d'article fait 159 px,
  mais 204 px avec « Plus que quelques exemplaires » (MacBook de la CI), et le récapitulatif en dessous descend à
  l'arrivée des données. Pistes : (1) réserver la ligne d'avertissement (trou de 45 px sous les articles sans
  message) ; (2) rendre le panier côté serveur à partir du cookie de session ; (3) afficher l'avertissement de stock en
  badge sur la même ligne que le prix ou la quantité (comme les badges « Plus que 2 » du guide de style), pour que la
  hauteur de la ligne ne change pas selon le stock. À mesurer avec le vrai trafic avant d'arbitrer.
  — *bilan phase 5*
- [ ] `INDEXATION_AUTORISEE=true` en production **uniquement** ; vérifier `/robots.txt`, soumettre
  `/sitemap.xml` dans la Search Console. — *ADR 0007 §1, décision (3d), README*
- [x] Exclure `public/demo` de l'image Docker de production ; aucune donnée en base ne pointe vers
  `/demo/images/`. — *bilans 1 et 2, README* — **9b** (contrôle en CI et refus au démarrage)
- [x] Ne jamais exposer le port du backend. — *bilan 1* — **9a** (aucun port publié ; nginx sur `127.0.0.1` seulement)
- [x] Let's Encrypt (certbot, renouvellement, rechargement de nginx). — *ADR 0006* — **9a**, répété contre Pebble ; le vrai reste à faire
- [ ] Mesures sur de vrais visiteurs (PageSpeed Insights, CrUX) ; ne réduire le nombre de fichiers JS du
  démarrage que si elles le justifient. — *ADR 0006*
- [x] CSP `Report-Only` ; `Cross-Origin-Opener-Policy` sur `/admin` et `/compte` seulement (sur les pages publiques elle
  couperait l'aperçu de Google Tag Assistant) ; caméra permise dans `/admin` seulement
  (`verifier_entetes_nginx.sh`). — *9b*
- [ ] HSTS : posé par le frontal (9a) ; envisager `preload` après quelques mois sans incident.
  — *ADR 0003 « À traiter », ADR 0006*
- [x] IPv6 : clé de limitation par préfixe /64 (backend `CleReseau`, nginx `$cle_client`), testée avec des adresses du
  même /64 (`verifier_limite_ipv6.sh`, `LimitationIpv6Test`). **Toute nouvelle limite par adresse passe par
  `CleReseau.de`.**
  — *ADR 0003 « À traiter »*
- [x] Brancher sur la supervision `ALERTE_REDIS_PLEIN`, `ALERTE_REDIS_INDISPONIBLE`,
  `ALERTE_CONNEXION_CIBLEE`. — *ADR 0003, README*
- [x] Nettoyage Cloudinary : `media_orphelin`, vidéos envoyées jamais déclarées, images jamais rattachées (tout fichier
  du dossier cité nulle part en base). — *ADR 0005, bilan 2, 9b*
- [ ] Essai à blanc mensuel des médias orphelins : planifié (9e). Reste à le vérifier une fois contre le
  vrai Cloudinary en préproduction : le listage (API d'administration) n'est testé qu'avec le faux stockage. — *9b*
- [x] Valeurs de la zone nginx `pages` revues : `10r/s`, rafale `80`. — *README (limitation du débit)*
- [ ] Vérifier la réception d'une **vraie notification PayDunya** (IPN) sur le premier serveur public : en local,
  pas de tunnel, l'IPN n'est testée qu'avec des notifications simulées. — *décision (validation du plan de la
  phase 4)*
- [x] Les journaux de nginx et du backend ne contiennent aucun jeton secret : format `confidentiel` de nginx,
  `MasqueJetons` pour le backend, contrôles automatiques (CI et tests). — *ADR 0008 §8* (corrections de la 4b)
- [ ] Journaux (nginx, backend) : conserver peu de temps et limiter l'accès, ils contiennent des adresses IP.
  Règle pour tout nouveau code : **toute adresse écrite dans un journal passe par `MasqueJetons.adresse`**, et tout
  nouveau jeton transmis dans une URL est ajouté au format de journal nginx et à `MasqueJetons`.
  — *corrections de la 4b*
- [ ] Journal d'erreurs de nginx réglé sur `crit` : il répète la ligne de requête (jeton compris) et ne peut pas
  être masqué. En production, surveiller le journal d'accès (statuts 502/504, champ « amont »). À reconsidérer
  avec un collecteur de journaux qui masque (phase 9). — *corrections de la 4b*
- [ ] Renseigner `EMAIL_ALERTES` (adresse de l'équipe) dans l'environnement de production, et brancher la
  supervision sur `ALERTE_ADMIN`. — *corrections de la 4b*
- [ ] Si le backend tourne en plusieurs instances : `ExpirationCommandes` est idempotente (verrous), mais une
  tâche qui ne doit tourner qu'une fois demandera ShedLock. — *ADR 0008 « Limites »*

## Sans phase fixée

- [ ] « Retrouver ma commande » en libre-service pour un invité qui a perdu son lien (numéro de commande +
  téléphone, nouveau lien envoyé). Aujourd'hui seul le service client peut renvoyer le lien. — *corrections de la 4b*
- [x] Version texte des e-mails : dérivée du HTML (`HtmlVersTexte`), tous les e-mails en multipart/alternative. — *bilan 1* (4d)
- [ ] Envoi vidéo découpé de plus de 50 minutes : Cloudinary peut refuser les derniers morceaux (signature
  valable 1 h au plus). À surveiller. — *bilan 2*
- [ ] Corriger ce que signalera le test des résultats enrichis de Google (risques : noms d'auteur des avis,
  variantes de même couleur). — *bilan 3*

## Fait

- [x] Corrections de la 4b : une seule facture active par commande (verrou `FOR UPDATE`, réutilisation de la
  facture valide), paiement en double « à rembourser » avec alerte (V18) ; journaux sans jeton (nginx et backend) ;
  jeton de suivi stocké sous forme d'empreinte SHA-256 (V19), renvoi du lien par un nouveau jeton. — *validation 4b*
- [x] Phase 4b : `/panier` (avec un panier de démonstration) et `/commande` ajoutés au workflow Lighthouse.
  — *décision (validation 4a, point 6)*
- [x] Phase 4b : attribution (UTM, page d'arrivée, référent ; gclid/fbclid/_fbp/_fbc seulement avec consentement,
  coquille « refusé ») ; réglages du paiement à la livraison dans `ParametresSite` ; idempotence ; reprise du
  paiement (route et modèle) ; lien de suivi par e-mail et notification. — *décisions 6, 7, 1, 3 et 5 du point 4b*
- [x] Phase 4a : message « La commande en ligne ouvre très bientôt… » retiré, l'ajout au panier fonctionne.
  — *décision (validation 3c), README* (commit du frontend du panier)
- [x] Phase 3 : produit désactivé → 404 (masqué), 301 vers le successeur ou 410 (retiré) ; catégorie
  désactivée → 301 vers la parente ou 410. — *ADR 0004 « À trancher », ADR 0007* (`85c8bac`, `18b1b46`)
- [x] Phase 3 : chargeur `NgOptimizedImage` qui complète `f_auto,q_auto` avec la largeur. — *ADR 0005, bilan 2*
  (`9d1a99f`)
- [x] Phase 3 : lecteur YouTube `youtube-nocookie.com`, chargé au clic. — *ADR 0005, bilan 2* (`cf166cb`)
- [x] Phase 3 : favicons et image Open Graph dans le `<head>` rendu côté serveur. — *bilan 2* (`9d1a99f`,
  `5e3ebd3`)
- [x] Phase 1 : purge des jetons expirés, `resolver` de nginx, `docker-compose.dev.yml`. — *bilan 1*
  (`571e066`)
- [x] Phase 2 : relecture du produit après modification des variantes dans le back-office. — *ADR 0004 §2*
  (`6d6899b`)

### Ajoutés pendant la phase 5

- [ ] **Sans phase fixée** : « Retrouver ma commande » par code envoyé sur WhatsApp, avec SMS en secours, après la
  vérification Meta Business (bloquée tant que les documents de l'entreprise ne sont pas prêts). Connexion complète par
  téléphone (e-mail facultatif, téléphone unique et vérifié, limites anti-fraude au SMS) seulement si l'usage le justifie.
  — *décision (validation du plan de la phase 5)*
- [x] Lighthouse authentifié (espace client) : une connexion par passage avec un compte de test dédié
  (`DEMO_CLIENT_*`, mot de passe jetable généré par le job) ; limitation du débit coupée **en CI seulement**
  (`infra/docker-compose.ci-sans-limitation-debit.yml`), aucun échec de connexion donc aucun verrouillage. Pages mesurées : `/compte`,
  `/compte/commandes` et `/commande` connecté. — *5b, 5c*
- [x] Démarrage refusé en production si la limitation de débit est désactivée (`VerificationLimitationDebit`, comme les
  mentions légales) ; le compose de CI porte un nom explicite et un avertissement. — *retour 5b*
- [x] « Mes commandes » (liste paginée + détail) : commandes rattachées depuis l'invité incluses ; historique, lignes,
  totaux, facture et avoirs téléchargés avec le jeton d'accès (no-store), reprise du paiement, WhatsApp avec le
  numéro de commande prérempli ; commande d'un autre compte = 404. — *5c*
- [x] Squelettes de dimensions fixes sur `/compte` (CLS 0,0000) et structure de `/commande` affichée sans attendre la
  session. — *retour 5b, 5c*
- [ ] « Retrouver ma commande » par code WhatsApp : plus tard. Écran « Mes factures » dédié : couvert par le détail de
  commande (5c). — *décision (plan 5)*
- [ ] Scripts de capture : `infra/scripts/captures/` (playwright-core installé à la demande, jamais dans les
  `package.json`). `parcours-auth.mjs` couvre l'authentification (5a) ; étendre à chaque partie. — *décision (plan 5)*
- [x] Les pages `/compte/**` sont rendues dans le navigateur (`RenderMode.Client`) ; nginx pose `no-store`,
  `noindex` et `no-referrer` sur `/compte*`. — *5a*
- [x] Le panier attend la restauration de la session avant de lire ou modifier (sinon un client connecté qui recharge
  la page voyait un panier de visiteur vide) ; la fusion du panier invité est faite par le serveur à la première lecture
  du client connecté, vérifiée de bout en bout. — *5a*
- [x] Changement de mot de passe : ancien exigé (essais limités par compte, réponse 422 jamais 401), autres sessions
  révoquées via la revendication `sid` du jeton, session courante conservée, e-mail d'alerte. — *5b*
- [x] Changement d'e-mail : mot de passe exigé, lien vers la nouvelle adresse (24 h), alerte à l'ancienne avec « Ce
  n'est pas moi » (annule, ou rétablit l'ancienne adresse dans les 7 jours, révoque les sessions, envoie un lien de
  réinitialisation) ; réponse identique si l'adresse est déjà prise. — *5b*
- [x] Consentement marketing : date + source (`INSCRIPTION`, `COMPTE`, `ADMIN`) sur le compte et historique en ajout
  seul ; retrait en un clic, sans mot de passe. Téléphone du profil et des adresses normalisé en E.164. — *5b*
- [ ] **Avant le lancement** : un utilisateur supprimé doit aussi disparaître de `historique_consentement` /
  `changement_email` (anonymisation, partie 5d) ; vérifier avec le juriste la durée de conservation de la preuve de
  consentement. — *5b*
- [ ] Limite du carnet d'adresses fixée à 10 (`AdresseService.MAXIMUM`) : à revoir si des clients professionnels en
  demandent davantage. — *5b*

## Phase 6e — Paramètres du site

- [x] Écran `/admin/parametres` (ADMIN, SUPER_ADMIN) : 12 sections (identité, coordonnées, boutique physique, facturation et
  TVA, retours, délai de livraison, zones et tarifs, paiement à la livraison, promesses, fiche produit, messages, suivi
  publicitaire). `GET /api/admin/parametres/site` renvoie les sections, la version et les points de préparation ;
  un `PUT` par section avec `?version=` (verrou optimiste, 409 `MODIFICATION_CONCURRENTE`), journal avant/après, caches vidés.
- [x] « Ce qui manque pour la production » en tête de l'écran : bloquant (mentions légales, aucun moyen de paiement actif,
  aucune zone active), recommandé (contacts, logo, favicon, image de partage, destinataires des e-mails), à savoir (régime
  de TVA à confirmer, suivi publicitaire vide, indexation non autorisée).
- [x] Réauthentification TOTP : mentions légales/TVA (déjà en 4d) et réglages du paiement à la livraison.
- [x] Aperçus avant enregistrement : bandeau et barre de confiance, phrases de retour, de paiement à la livraison et de fiche
  produit, en-tête d'une facture exemple « APERÇU » sans numéro (`POST /api/admin/parametres/facturation/apercu`).
- [x] Avertissement non bloquant (409 `AVERTISSEMENT`, « Enregistrer quand même » = `confirmer=true`) quand la barre, le
  bandeau ou le délai de livraison citent un moyen de paiement inactif (détection par mots-clés : Wave, Orange Money, carte,
  paiement à la livraison…).
- [x] Zones de livraison : `/api/admin/zones-livraison` ; suppression refusée si des commandes l'utilisent (409 `ZONE_UTILISEE`),
  désactivation à la place ; un tarif modifié ne touche pas les commandes passées (frais copiés sur la commande).
- [x] Seuil des meilleures ventes réglable (colonne `seuil_meilleures_ventes`, NULL = valeur de la configuration).
- [x] `VERSION_FORMAT` des caches publics inchangée (3) : aucun DTO public en cache n'a changé.
- [x] Le message WhatsApp de confirmation (`/parametres/commandes`) n'a pas l'avertissement « moyen de paiement inactif » ni
  le verrou de version : il garde sa route d'origine. — *6e* — **fait en 6f-1** (version, avertissement, journal ; la route reste)
- [ ] Identifiants de suivi publicitaire : stockés et validés, **non utilisés avant la phase 7**. — *6e*
- [ ] Détection des moyens de paiement par mots-clés : liste à élargir si de nouveaux moyens sont ajoutés. — *6e*

## Phase 6f-1 — Marketing

- [x] Codes promo (`/admin/codes-promo`, ADMIN et SUPER_ADMIN) : création, période, plafond total et par client, sous-total
  minimum, catégories ciblées, état (ACTIF, PROGRAMME, EXPIRE, EPUISE, INACTIF), statistiques (commandes non annulées, remises
  accordées, chiffre d'affaires) lues sur `commande.code_promo`. Verrou de version (409 `MODIFICATION_CONCURRENTE`), journal
  avant/après.
- [x] Un code **déjà utilisé** (compteur ou commande) ne se supprime pas (409 `CODE_UTILISE`) et ne change plus de nom : il se
  désactive. Plafond inférieur aux utilisations déjà faites refusé.
- [x] Bannières (`/admin/bannieres`) : emplacement, catégorie (obligatoire pour l'en-tête de catégorie, interdite ailleurs),
  images ordinateur et mobile envoyées depuis l'écran (`POST /images`, avertissements de format ADR 0005 non bloquants),
  programmation par dates, lien interne ou https (les `//` et `javascript:` sont refusés), position, état.
- [x] Une image remplacée ou une bannière supprimée libère ses fichiers sur le stockage après validation (`MediaRetire`) ; tout
  changement vide les caches publics (`DonneesPubliquesModifiees`, `VERSION_FORMAT` inchangée : 3).
- [x] Avertissement « moyen de paiement inactif » (409 `AVERTISSEMENT`, `confirmer=true`) sur le titre, le sous-titre, le bouton
  et le texte alternatif des bannières, et sur le message WhatsApp de confirmation.
- [x] Message WhatsApp de confirmation aligné sur les autres réglages : version lue, avertissement, journal
  (`PARAMETRES_COMMANDES_MODIFIES`) ; la logique est dans `ParametresSiteAdminService`.
- [x] Migration V31 : `version` sur `code_promo` et `banniere`, index sur `commande.code_promo`.
- [ ] Les remises d'un code sont calculées au panier : modifier un code ne touche pas les commandes passées (la remise y est copiée).
  À rappeler à l'équipe lors de la formation. — *6f-1*
- [ ] Suivi par code des conversions publicitaires (code promo ↔ campagne) : à relier aux événements de la phase 7. — *6f-1*

## Phase 6f-2 — Contenu

- [x] Pages de contenu fixe (`/admin/pages`) et articles de blog (`/admin/articles`), ADMIN et SUPER_ADMIN : création, modification,
  publication, suppression, verrou de version (409 `MODIFICATION_CONCURRENTE`), journal avant/après (le contenu n'y figure que par
  sa longueur).
- [x] HTML **nettoyé côté serveur** (OWASP Java HTML Sanitizer, `NettoyeurHtml`) à chaque enregistrement : scripts, `iframe`, `form`,
  `style`, gestionnaires `on…`, styles en ligne, `javascript:` retirés ; `h1` devient `h2` (une seule `h1` par page) ; liens
  `rel="noopener nofollow"`. Aperçu `POST /api/admin/contenu/apercu` : l'éditeur montre le HTML tel qu'il sera servi.
- [x] Éditeur léger (champ HTML + barre d'outils : titres, gras, italique, liste, citation, lien, image par adresse https) ; pas
  d'éditeur riche tiers (aucune dépendance ajoutée).
- [x] Aperçu Google (titre ≤ 60, description ≤ 160 caractères, avec décompte) ; titre et description Google facultatifs.
- [x] Changement d'adresse : l'ancienne est gardée dans `historique_slug` (types `ARTICLE` et `PAGE`) et redirige en **301**
  (`/api/redirections` : `/blog/{slug}` et `/{slug}`) ; une adresse qui redirige déjà ne peut pas être reprise ; adresses
  réservées (routes du site) refusées ; un brouillon ne redirige pas.
- [x] Modèles de pages légales (CGV, mentions légales, confidentialité, livraison, retours et garantie) : créés en **brouillon**,
  marqués « à relire », bandeau « À FAIRE RELIRE PAR UN JURISTE » et passages `[À COMPLÉTER : …]`. Publier une page qui porte
  encore un de ces marqueurs demande « Publier quand même » (409 `AVERTISSEMENT`, `confirmer=true`).
- [x] Articles : catégorie et produits liés (12 au plus ; les produits retirés ou masqués n'apparaissent pas côté public), nom
  d'auteur (« La rédaction » par défaut), image de couverture envoyée depuis l'écran (usage `ARTICLE`), fichier libéré au
  remplacement et à la suppression, date de première publication conservée à la republication.
- [x] Site public : `/:slug` (page) et `/blog/:slug` (article) rendus côté serveur, vraie 404 pour brouillon ou inconnu, 301
  pour un ancien slug, JSON-LD `Article` + fil d'Ariane, `og:type=article`.
- [x] Migration V32 : `version` sur `article` et `page_statique`, `publiee` et `a_relire` sur `page_statique`, couverture d'article
  (`image_couverture_id_public`), types `ARTICLE` et `PAGE` dans `historique_slug`.
- [ ] **Les modèles légaux ne remplacent pas un juriste** : relecture et complétion (raison sociale, NINEA, RCCM, adresse, durées de
  garantie et de retour, tribunal compétent) avant l'ouverture. — *avant production*
- [ ] Les pages issues de l'import de démonstration (CGV, etc.) restent publiées : les remplacer par les modèles relus avant production.
  — *avant production*
- [ ] Liste des articles publics (`/blog`) et lien du pied de page vers le blog : non faits (l'écran d'administration et les
  articles existent). — *à décider*

## Phase 6f-3 — Relation client

- [x] **Clients** (`/admin/clients`, SERVICE_CLIENT, ADMIN, SUPER_ADMIN) : liste paginée, recherche par nom, e-mail ou téléphone
  (accents et espaces ignorés), fiche en **lecture seule** (commandes, avis, SAV, consentement marketing, blocage). Aucune route de
  modification ni de suppression des données personnelles. Export CSV (UTF-8 avec BOM, `;`, formules neutralisées) réservé à
  ADMIN et SUPER_ADMIN, **réauthentification TOTP**, journalisé (`EXPORT_CLIENTS`).
- [x] **Blocage du paiement à la livraison par numéro** (`telephone_bloque`) : motif obligatoire, auteur et date conservés, levée
  avec motif, historique gardé, un seul blocage actif par numéro (409 `TELEPHONE_DEJA_BLOQUE`). Le blocage vise le numéro, pas le
  compte : une commande invitée avec ce numéro est aussi refusée. Le **mobile money reste possible**. Le client voit un message
  neutre (« Le paiement à la livraison n'est pas disponible pour cette commande… »), **jamais le motif**. Journal
  `PAIEMENT_LIVRAISON_BLOQUE` / `_DEBLOQUE`.
- [x] **Modération des avis** (`/admin/avis`) : « À modérer » par défaut, approuver, rejeter (motif obligatoire, jamais public),
  réponse de la boutique (retirable), verrou de version (409 `MODIFICATION_CONCURRENTE`), signature affichée selon l'ADR 0004
  (« Prénom I. », « Client vérifié », « Client »). La note du produit n'est recalculée que sur les avis approuvés (déclencheur).
- [x] **Après-vente** (`/admin/sav`) : demandes actives d'abord, filtre par statut, fil de messages avec **notes internes**
  (invisibles du client), changement de statut, photos (10 au plus, 409/422 `PHOTOS_MAX`), saisie **au nom d'un client** sur une
  commande expédiée ou livrée (422 `COMMANDE_NON_EXPEDIEE`, `LIGNE_HORS_COMMANDE`). La première réponse visible passe « Ouverte »
  à « En cours ». Chaque action fait avancer le verrou de version (`derniere_activite`).
- [x] **Conversions** (`/admin/conversions`, ADMIN et SUPER_ADMIN) : journal des envois Meta / Google en lecture seule, résumé par
  statut, filtres validés, réponse tronquée à 500 caractères.
- [x] Migration V33 : `avis` (version, motif de rejet, date de modération), `demande_sav` (version, `creee_par_equipe`,
  `derniere_activite`), table `telephone_bloque`.
- [x] **E-mail au client** à chaque réponse visible du SAV (à défaut d'e-mail : message court via `NotificationClient`), jamais les notes
  internes ; envoi après validation de la transaction, erreurs journalisées sans bloquer la réponse. — *corrections avant la 6g*
- [x] **Retrait d'une photo SAV** par l'équipe : journalisé (`SAV_PHOTO_RETIREE`) et supprimée aussi sur Cloudinary (identifiants publics
  conservés par V34). — *corrections avant la 6g*
- [x] **Saisie au nom d'un client** par recherche du numéro de commande (CMD-…), du nom ou du téléphone, plus par identifiant interne. — *corrections avant la 6g*
- [x] **Pages légales** : point **BLOQUANT** du panneau « ce qui manque pour la production » tant qu'une des cinq pages (CGV, mentions
  légales, confidentialité, livraison, retours) est absente, non publiée, encore au modèle « À FAIRE RELIRE PAR UN JURISTE » ou non marquée
  comme relue. Bloquant dans le panneau **et au démarrage** (voir plus bas).
- [x] **Refus de démarrer en production** (profil prod ou `INDEXATION_AUTORISEE=true`, hors profil demo, et sous réserve de
  `FACTURE_MENTIONS_OBLIGATOIRES`) tant qu'une des cinq pages légales n'est pas publiée **et** marquée relue (sans le bandeau « À FAIRE RELIRE
  PAR UN JURISTE »), comme pour les mentions de facture ; hors production, simple avertissement dans les journaux. Règle unique
  (`PageAdminService.pagesLegalesAReprendre`) partagée avec le panneau. — *corrections avant la phase 7*
- [x] Démo : trois avis en attente et deux demandes SAV (dont une avec deux photos) pour contrôler les écrans remplis (`RelationClientDemo`).
- [ ] Création d'un avis ou d'une demande SAV **par le client** depuis son compte : non faite (phase 8). — *phase 8*
- [x] Commandes d'invités : le **rattachement à un compte est fait depuis la 5b** (e-mail identique sans casse **et** vérifié, jamais par le
  téléphone seul, idempotent, journalisé) et la fiche client (`commande.utilisateur_id`) le reflète. Ce qui n'est **volontairement pas**
  rattaché : une commande passée avec un autre e-mail que celui du compte, ou avec un e-mail que le compte n'a pas vérifié, ou
  retrouvée par le seul téléphone. Ces commandes restent visibles dans la liste des commandes de l'administration mais pas dans la fiche
  du client. Aucun rattachement manuel par le service client n'existe : à décider si le besoin se présente. — *corrigé, phase 6*
- [x] Le blocage du paiement à la livraison est ouvert à SERVICE_CLIENT : **confirmé** par le propriétaire.

## Phase 6g — Tableau de bord

- [x] **Actions à faire** (`GET /api/admin/tableau-de-bord/actions`, tous les rôles internes, jamais mis en cache) : commandes à confirmer,
  écarts à régulariser (nombre et somme), remboursements en ligne (nombre et somme réellement à rendre), remboursements en main propre,
  demandes SAV ouvertes (dont « sans première réponse »), avis à modérer, variantes en rupture, variantes à stock faible. Chaque compteur
  est un lien vers son écran (le stock s'ouvre déjà filtré) et indique l'ancienneté du plus ancien élément. **Chaque rôle ne voit que
  les compteurs dont il peut ouvrir l'écran** : service client (commandes, SAV, avis), stock (commandes, ruptures, stock faible),
  administration (tout).
- [x] **Chiffres d'une période** (`GET /api/admin/tableau-de-bord/chiffres?du&au`, ADMIN et SUPER_ADMIN seulement, règle dans
  `SecuriteConfig` et `MatriceAdministrationTest`) : 7 jours, 30 jours, ce mois, mois dernier ou dates libres (un an au plus, jours
  de minuit à minuit en UTC = heure du Sénégal). Graphiques en SVG natif, sans bibliothèque.
- [x] **Définitions écrites à l'écran** : *commande passée* (hors paiement en ligne jamais abouti : en attente de paiement ou expirée) ;
  *CA encaissé net d'avoirs* = encaissements à la livraison + paiements en ligne reçus − avoirs émis, **pas** la valeur des commandes
  passées (celle-ci est affichée à côté) ; *panier moyen* sur les commandes non annulées ; *source* = `utm_source`, sinon identifiant
  publicitaire (gclid → google, fbclid → facebook), sinon site référent, sinon « direct ou inconnu » (expliqué : visite directe, lien
  ouvert depuis une messagerie ou lien sans suivi ; ce n'est pas une source) ; annulations à la livraison par motif, avec « motif non
  renseigné » ; **taux paniers → commandes** étiqueté « approximatif », renvoyant à GA4 (phase 7) pour le vrai taux de conversion.
- [x] **Date d'un paiement en ligne** : le CA en ligne est daté de sa **confirmation** (passage à PAYEE, colonne `paiement.date_confirmation`,
  V35, renseignée par `ReceptionPaiementService` avec l'horloge unique ; paiements existants rattrapés à partir de l'historique de statut
  de la commande), plus de son initiation. Un encaissement à la livraison est daté de son encaissement. Test : commande initiée un jour,
  payée le lendemain. — *corrections avant la phase 7*
- [ ] Les annulations à la livraison se lisent **à l'état d'aujourd'hui** des commandes créées sur la période : une commande récente peut
  encore être annulée, le taux d'une période récente est provisoire.
- [ ] Le taux paniers → commandes compte les paniers **modifiés** sur la période (invités et comptes) : il ignore les visiteurs sans panier.
  Il disparaît au profit du taux GA4 en phase 7.
- [ ] Pas de comparaison avec la période précédente ni d'export des chiffres : à décider avec la compta.
- [x] **Test instable corrigé** : `AdminProduitTest` (`unProduitJamaisCommande…`, `leSkuNeChange…`). Causes : numéros de commande de départ fixe
  (`CMD-2026-900001`) partagés avec d'autres classes, et suppression des médias faite en tâche de fond après la validation, vérifiée sans
  attente. Maintenant : numéros uniques par appel (`NumerosCommandeDeTest`, utilisé aussi par `ImportCatalogueTest`) et attente bornée
  (10 s) sur la condition. Les classes concernées (`AdminProduitTest`, `ImportCatalogueTest`, `SuppressionCompteTest`, `TableauDeBordTest`) passent avec les
  graines 7919, 1 et 42 ; la **suite complète n'a pas pu être rejouée en local** avec ces trois graines (arrêtée deux fois par manque de
  mémoire de la machine) : la CI la rejoue (graines 314159265, 7919, 20261127). — *corrections avant la phase 7*

### 9c — déploiement

- [x] Workflow « Déploiement », `boutique.sh deployer` (sauvegarde, contrôle, retour arrière), clé SSH limitée ; répétés
  en local par `essai-serveur.sh`. — *9c*
- [x] **Migrations compatibles avec la version précédente** : règle 12 de CLAUDE.md, contrôlée en CI
  (`verifier_migrations.py`). — *9c*
- [x] Premier vrai passage du workflow « Déploiement » : construction et publication réussies (2026-12-08). — *9c*
- [ ] Déploiement réel quand le serveur existe : jamais exécuté. — *9c*
- [x] Place occupée par les images : anciennes versions supprimées automatiquement après chaque publication
  (`purger_images.py` : `en-preprod`, `en-prod`, 3 dernières étiquettes `prod-…`, 3 plus récentes ; variable
  `IMAGES_A_GARDER`, réglée à 3), taille écrite dans le résumé du workflow. — *9c, validation de la phase 9*
  Premier passage du workflow (2026-12-08, sans serveur) : backend 160,4 Mo, frontend 64,4 Mo, total 224,8 Mo.
- [ ] Au deuxième déploiement : relever l'espace total, pour savoir si les couches communes sont bien partagées d'une
  version à l'autre. Les versions protégées s'ajoutent aux 3 récentes : jusqu'à 6 dans le pire cas. — *validation de la phase 9*
- [ ] Au premier déploiement réel : vérifier que les étiquettes `en-preprod` et `en-prod` sont posées. La suppression
  n'a pas encore eu de version à retirer. — *validation de la phase 9*
- [ ] GitHub annonce un préavis d'un mois avant de facturer le registre d'images : surveiller ces annonces. — *idem*
- [x] Sauvegardes d'avant déploiement : copie chiffrée et distante (les locales restent en clair, ADR 0013 §2). — *9d*

### 9d — sauvegardes (ADR 0013)

- [x] Sauvegarde chiffrée (age) de la base et de la configuration, envoi, restauration et test depuis le poste ; essayés
  avec un hébergeur d'essai (MinIO) et la base de développement. — *9d*
- [ ] À l'achat : compartiment B2 privé à Amsterdam **avec Object Lock à la création**, rétention « compliance » 14 jours,
  quatre règles de cycle de vie, deux clés d'application limitées. — *9d*
- [ ] Créer la paire de clés `age` sur votre poste, **deux copies de la clé privée hors du poste**. — *9d*
- [ ] Premier envoi réel vers B2, puis `restauration.sh tester prod` ; vérifier que la clé du serveur ne peut ni lire ni
  supprimer. — *9d*
- [ ] Essayer le refus de suppression d'une sauvegarde verrouillée (jamais exécuté, voir le rapport 9d). — *9d*
- [ ] Rappel mensuel dans votre agenda : `restauration.sh tester prod`. — *9d*
- [x] Alerte si la dernière sauvegarde réussie a plus de 7 heures. — *9e*

### 9e — surveillance (ADR 0014)

- [x] Contrôles, e-mails groupés avec retour à la normale, signaux de vie, rapport mensuel des médias ; chaque panne
  provoquée en répétition. — *9e*
- [x] Journaux conservés 30 jours (journald). — *9e, à vérifier sur le serveur*
- [ ] Jour de l'achat : comptes Healthchecks.io et UptimeRobot, `surveillance.env`, clé Resend dédiée, boîte d'alerte
  indépendante du domaine (guide d'installation §4 ter). — *9e*
- [ ] Sur le vrai serveur : arrêter le backend, puis la minuterie de surveillance, et vérifier la réception des alertes ;
  vérifier `docker logs` avec le pilote journald. — *9e*
- [ ] Quand une nouvelle tâche planifiée ou un nouveau repère `ALERTE_*` apparaît : l'ajouter à la surveillance. — *9e*
- [ ] Après quelques semaines : ajuster les seuils (5xx, mémoire, disque). — *9e*

### 9f — documents

- [x] Jour de l'achat, achats et prix (relevés le 2026-12-08), liste de lancement, recette sur téléphone, DNS et e-mail,
  secrets (`docs/exploitation/`). Relus contre les scripts, **jamais exécutés sur un vrai serveur**. — *9f*
- [ ] Au jour de l'achat : corriger les guides là où l'écran ou la commande diffèrent, et noter les durées réelles. — *9f*
- [ ] Relire à la commande les prix et points non vérifiés : taxes et frais Contabo, prix Cloudflare du domaine,
  tarif B2 en Europe, commissions et pièces PayDunya (site illisible), usage commercial de Healthchecks.io. — *9f*
- [ ] Demander au juriste la déclaration des données personnelles (CDP du Sénégal) : non étudiée. — *9f*
- [ ] La phase 8 (avis déposés par les clients) n'est pas faite ; la page publique des collections et la liste du blog non
  plus. Aucune ne bloque le lancement : à décider. — *bilan 9*

### Photos HEIC (validation de la phase 9)

- [x] HEIC et HEIF acceptés pour les photos produit et après-vente, convertis en JPEG par Cloudinary (ADR 0005 §2 bis).
- [ ] Essayer avec un **vrai iPhone** (recette) : les essais ont utilisé des fichiers produits par libheif.
- [ ] Le dépôt de photos d'après-vente **par le client** n'existe pas encore (phase 8) : y reprendre `UsageImage.SAV`,
  qui accepte déjà le HEIC.
- **Sans objet** (propre à la boutique informatique) : Fichiers d'essai du dossier Cloudinary `dev/boutique/essai-heic` supprimés.
- [x] Photos de très haute résolution : réduites à 2400 px dans le navigateur avant l'envoi (produit, après-vente,
  catégorie, article, bannière ; `reduire-photo.ts`). Essai réel dans Chrome avec 50 à 108 mégapixels ; contrôles
  serveur inchangés.
- [ ] Essayer la réduction sur de **vrais téléphones** (Android modeste : mémoire ; iPhone : Safari). Un HEIC que le
  navigateur ne sait pas lire part tel quel : au-delà de 8000 px ou 5 Mo, il reste refusé.
- [ ] Phase 8 : réutiliser `reduirePhoto` pour les photos envoyées par les clients.

### Envoi des photos par script (2026-12-26)

- [x] Empreinte SHA-256 des photos produit (V64, ajout seul) : doublon refusé avant Cloudinary, contrôle sous verrou,
  index unique en dernier recours avec compensation (ADR 0005 § 3 bis). — *décision (validation du plan A)*
- [x] `GET /api/admin/produits/par-reference` : SKU ou slug exact, mêmes droits que l'envoi des photos.
- [x] `infra/scripts/envoyer_photos.py` : simulation par défaut, OUI et adresse retapée pour un site distant,
  identifiants saisis au clavier et jamais écrits, une connexion par lancement, 429 respectés, relance sans doublon,
  remplacement des photos provisoires vérifié avant suppression, rapport sans secret ; testé contre un faux serveur
  en CI (`test_envoyer_photos.py`).
- [ ] Premier envoi réel (local, puis production) fait **par l'utilisateur** avec son compte : le script n'a jamais
  été lancé contre un vrai site.
- [ ] Les photos envoyées à la main avant V64 n'ont pas d'empreinte : le script ignore ces produits (option
  `--ajouter-malgre-anciennes`). Les remplacer, si besoin, depuis l'écran des photos.

### Contrôles de connexion coupés pour les essais en local (2026-12-26)

- [x] `boutique.second-facteur.actif` (vrai par défaut), coupé seulement par `infra/docker-compose.essais-local.yml` ;
  connexion de l'équipe et des techniciens au mot de passe seul, aucune demande de code pour les actions sensibles ;
  mot de passe, rôles et journal toujours exigés (ADR 0009 § 10 bis). — *décision (validation du plan)*
- [x] Démarrage refusé si coupé avec l'indexation, `prod` sans `demo`, ou une `URL_SITE` dont l'hôte n'est pas
  exactement local ; avertissement dans les journaux ; bandeau dans l'administration.
- [x] Sessions ouvertes sans code marquées (V65, revendication `sans2f`, recopiée au renouvellement) et refusées dès
  la remise des contrôles ; clés TOTP et codes de secours jamais touchés ; clients jamais concernés.
- [x] Contrôles coupés : réinitialisation du second facteur refusée, régénération des codes de secours toujours
  avec mot de passe et code.
- [ ] Ne jamais ajouter l'interrupteur à un fichier de serveur : contrôle `infra/scripts/test_essais_local.py` en CI.

### Photos produit acceptées dès 600 px (2026-12-27)

- [x] `boutique.medias.images.cote-min.produit` : 600 (était 800) ; autres limites inchangées. De 600 à 799 px :
  acceptée avec l'avertissement « Photo un peu petite : le zoom sera moins net. 800 px conseillés. » (réponse
  d'envoi, écran des photos du produit ; pas pour les packs). — *décision (validation du plan)*
- [x] Réduction dans le navigateur : plancher maintenu à 800 px (`COTE_MIN_PRODUIT`), jamais d'agrandissement.
- [x] Zoom de la fiche borné par la taille réelle de la photo ; sans loupe si la photo complète ne se charge pas ;
  plein écran toujours accessible au clic, au clavier et au toucher (ADR 0005 § 2 ter).
- [x] `envoyer_photos.py` : refus sous 600 px, avertissement sous 800, fichier envoyé tel quel.
- [x] Flux Google et Meta : 500 × 500 px minimum (Google à partir du 31 janvier 2027) ; nos flux sortent en
  1200 × 1200 (`c_pad`), testé.
- [ ] Remplacer les photos de moins de 800 px quand les originales arriveront (liste tenue dans le suivi du
  catalogue, hors dépôt).

### Suppression d'une seule variante (2026-12-29)

- [x] `DELETE /api/admin/variantes/{id}`, administration seulement, code d'authentification (sauf contrôles de
  connexion coupés en local) ; journal `VARIANTE_SUPPRIMEE` (SKU, produit, libellé, prix, photos gardées, lignes de
  paniers abandonnés, listes de souhaits, alertes). — *décision (validation du plan)*
- [x] Refus 409 `VARIANTE_NON_SUPPRIMABLE` avec tous les motifs à la fois : déjà commandée, stock > 0, mouvements de
  stock, devis (tous statuts), panier utilisé ces 30 derniers jours (option A), élément d'un pack (nom donné),
  dernière variante du produit, dernière variante en vente d'un produit publié (même règle que la désactivation,
  `VarianteAdminService.derniereEnVente` ; désactivation alors non proposée).
- [x] Paniers plus anciens que 30 jours : leurs lignes partent avec la variante. Photos gardées sur le produit
  (`media_produit.variante_id` en SET NULL). Valeurs propres, listes de souhaits et alertes supprimées en cascade.
- [x] Accès simultanés : verrou de la variante puis du produit, attente bornée à 3 s (409 `VARIANTE_OCCUPEE`) ; une
  écriture vers une variante supprimée entre-temps (devis, pack…) renvoie 409 `ARTICLE_RETIRE`, jamais une 500.
- [x] Écran : « Supprimer cette variante » par variante, « Supprimer tout le produit » pour le produit.
- [ ] Un SKU supprimé encore présent dans un fichier CSV est recréé au prochain import de ce fichier (signalé dans le
  guide de test) : pas de liste noire des SKU supprimés pour l'instant.

### Écrans du catalogue : créations, renommages et erreurs (2026-12-29)

- [x] Marques, catégories, collections : formulaire vidé après une création (cause du renommage « Elactron » →
  « Roch »). Caractéristiques : la fiche se fermait déjà. — *décision (validation du plan)*
- [x] Renommer un élément utilisé (nom, libellé ou unité, adresse) : 409 `RENOMMAGE_A_CONFIRMER` sans
  `?confirmerRenommage=true`, contrôlé par le serveur (écran, script ou appel direct) ; adresse inchangée par défaut ;
  adresse prise signalée avant la demande de confirmation.
- [x] Erreurs sous le champ concerné (`ProblemDetail.erreurs` et codes propres à un champ), bordure rouge, curseur placé.
- [ ] Une valeur de liste déjà utilisée reste **interdite** de retrait (`OPTION_UTILISEE`), pas seulement confirmée :
  règle plus stricte gardée.
- [ ] Collections : pas de redirection 301 de l'ancienne adresse (annoncé dans la confirmation).
- [x] Récupérer l'ancienne adresse d'une autre marque ou catégorie (`?recupererAdresse=true`, après confirmation) :
  redirection 301 supprimée, journal `ADRESSE_RECUPEREE` ; refus pour l'adresse actuelle d'une autre (2026-12-29).

### Publication groupée (2026-12-29)

- [x] Publier ou masquer une sélection (`POST /api/admin/produits/publication-groupee[/apercu]`, administration
  seulement) : aperçu sans écriture, puis application produit par produit (une transaction chacun, un refus ou une
  modification concurrente n'arrête pas le lot), refus motivés par les règles de la fiche (`manques`), 200 produits au
  plus, doublons ignorés.
- [x] Journal : une ligne `PRODUIT_PUBLIE` / `PRODUIT_MASQUE` par produit et une ligne récapitulative ; caches publics
  vidés une fois à la fin du lot.
- [x] Filtre « Brouillons publiables » (`statut=PUBLIABLE`) : traduction SQL de `manques`, un test vérifie qu'ils
  disent la même chose. Toute nouvelle condition de publication doit être ajoutée aux deux.
- [x] La colonne `publie` du CSV reste ignorée : publier reste un geste volontaire dans l'administration.

### Vente sur commande (2026-12-29, C1 à C6)

Décisions validées : interrupteur général coupé par défaut (activé seulement après C6) ; une seule commande et une seule
livraison pour un panier mélangé ; délai en jours calendaires après l'acompte, reporté au jour de livraison suivant ;
acompte de 50 % du total (livraison et installation comprises) arrondi au franc supérieur, le solde est exactement le
reste ; prix figé à la commande ; flux Meta « out of stock », jamais « in stock » ; prix d'achat et fournisseur visibles
par l'administration seulement.

- [x] C1 — Constats : la facture d'une commande acompte + solde est émise **à la livraison** (`EncaissementService`), ou
  au paiement en ligne complet (`ReceptionPaiementService`) ; un acompte n'émet pas de facture, donc une annulation
  avant livraison n'a pas besoin d'avoir. Les remboursements existent : `remboursement_echeancier` (à rembourser, puis
  « fait » avec référence, journal, alerte) et `StatutPaiement.A_REMBOURSER` pour un paiement en ligne sur commande annulée.
- [x] C1 — Migration V66 (ajouts seulement) : variante (`sur_commande`, `delai_sur_commande_jours` 1 à 90, délai
  obligatoire si coché), réglages du site (interrupteur, acompte 50 %, délais 24 h / 48 h / 24 h, quantité 2), commande
  (`sur_commande_etape` et ses dates), ligne (sur commande, délai promis, prix d'achat, fournisseur).
- [x] C1 — Fiche produit et CSV (`sur_commande`, `delai_sur_commande_jours`) : administration seulement, code exigé à
  l'import comme pour un prix ; l'export les redonne.
- [x] C2 — Fiche, panier, tunnel, création de la commande sans paiement (étape « à vérifier »).
  - Disponibilité `SUR_COMMANDE` (fiche, cartes, panier, JSON-LD `BackOrder`) seulement si l'interrupteur est allumé
    **et** qu'un moyen d'encaisser l'acompte existe (paiement en ligne, numéro Wave ou Orange Money) ; sinon rupture,
    avec « Demander un devis » sur la fiche. Interrupteur coupé : rien ne change (testé).
  - Panier : au-delà du stock, toute la ligne passe sur commande, plafonnée à `sur_commande_quantite_max` (2) ;
    message du panier mixte (une seule livraison, quand tout est arrivé). Les lignes sur commande ne comptent pas
    dans le partage du stock avec les packs. Packs jamais sur commande (v1).
  - Commande : mode `ACOMPTE_SOLDE` obligatoire (ni paiement à la livraison, ni paiement immédiat), statut
    `EN_ATTENTE_PAIEMENT`, étape `A_VERIFIER`, `expire_le` vide (l'expiration ne la voit pas, testé à + 10 jours).
    Stock réservé pour les lignes en stock ; lignes sur commande « à réserver », délai figé sur la ligne.
  - Échéancier : acompte = pourcentage du total (livraison et installation comprises) **arrondi au franc
    supérieur**, solde = le reste exact (testé : 1, 2, 3 FCFA, montants impairs, 100 %) ; ou paiement complet au
    choix du client ; aucune date avant la demande d'acompte.
  - Abus : numéro bloqué refusé ; au plus `paiement_livraison_max_non_confirmees` commandes sur commande sans acompte
    par numéro.
  - Installation : pas de créneau dans le tunnel ; la date se choisit à l'arrivée de l'appareil (`APPAREIL_ATTENDU`).
  - Suivi publicitaire : aucun « achat » côté navigateur (mode par versements) ; la conversion part du serveur à la
    confirmation, comme pour l'acompte ordinaire.
- [x] C3 — Vérification, demande d'acompte, heure limite, annulation, paiement tardif, nouvelle date.
  - Fiche de la commande (relation client) : « Prix et disponibilité confirmés : demander l'acompte » fixe la date
    limite (`sur_commande_delai_acompte_heures`, 48 h) et `expire_le` = limite + `sur_commande_delai_annulation_heures`
    (24 h) ; bouton « Envoyer la demande sur WhatsApp » avec le message déjà écrit (même texte que le SMS), envoyé par
    l'équipe elle-même ; « Paiement à vérifier » vide `expire_le` ; « Appareil arrivé : réserver le stock » ;
    « Annuler la commande » (indisponible, rien de versé) : motif Rupture, message au client avec proposition de devis.
  - Administration seulement (réauthentification) : « Rouvrir » une commande annulée après un paiement tardif (stock des
    articles en stock réservé de nouveau, versement en ligne « à rembourser » appliqué à l'échéance) ; « Annuler et
    rembourser » sans frais, inscrit dans « Remboursements » de l'échéancier.
  - Page de suivi : vérification en cours, acompte à verser (Wave/Orange Money avec la référence, paiement en ligne par
    « Mes versements »), « J'ai payé » (référence, vide `expire_le`, alerte), date promise, demande d'annulation et de
    remboursement proposée seulement si la date prévue dépasse la date promise.
  - Aucun paiement en ligne avant la vérification (`VERIFICATION_EN_COURS`).
  - Tâche toutes les 5 min : vérification en retard (alerte équipe, une fois) ; limite dépassée (client et équipe, une
    fois ; rien si « paiement à vérifier »). L'annulation reste celle de l'expiration, sur `expire_le`.
  - Date promise : jour du premier versement + délai le plus long (jours calendaires), reportée au jour de livraison
    suivant ; annoncée par le message habituel de date de livraison. Message de report adapté (annulation possible).
  - Tests : `SurCommandeParcoursTest` (7, `expire_le` vérifié à chaque étape), matrice des rôles, specs Angular.
  - À savoir : les échéances d'une commande sur commande n'ont pas de date (ni rappel ni retard de l'échéancier) ; la
    date limite est celle de la commande.
- [x] C4 — Liste « À acheter chez le fournisseur ».
  - Administration > « À acheter » (`/admin/commandes/a-acheter`, toute l'équipe) : lignes sur commande d'une commande
    ouverte dont l'appareil n'est pas arrivé ; acompte reçu d'abord, puis les plus en retard sur la date promise.
  - Prix d'achat (l'unité) et fournisseur sur la ligne de commande : lus et saisis par l'administration seulement
    (PUT `/api/admin/sur-commande/lignes/{id}/achat`, journal d'administration ; les autres rôles reçoivent `null`).
  - La ligne sort de la liste à « Appareil arrivé : réserver le stock ». Test : `SurCommandeParcoursTest`.
- [x] C5 — Flux Google (`backorder`, `availability_date`) et Meta (`out of stock`), JSON-LD.
  - Variante sans stock, cochée sur commande, interrupteur allumé et acompte encaissable : Google `backorder` avec
    `availability_date` = aujourd'hui + délai de vérification (arrondi au jour supérieur) + délai de la variante ;
    Meta `out of stock` (jamais `in stock`). Interrupteur coupé : `out_of_stock` comme avant. Packs jamais sur commande.
  - Réglage lu seulement si une variante sans stock est cochée. JSON-LD `BackOrder` sur la fiche (fait en C2).
  - Test : `FluxProduitsTest.uneVarianteSansStockVendueSurCommande…`.
- [x] C6 — Réglages dans l'administration (interrupteur), guide de test, textes CGV et FAQ.
  - Administration > Paramètres > « Vente sur commande » (réauthentification) : interrupteur (coupé par défaut),
    acompte en %, quantité par ligne, délais de vérification, d'acompte et d'annulation ; alerte si aucun moyen
    d'encaisser l'acompte. Test : `ParametresSiteAdminTest`, matrice des rôles, spec Angular.
  - FAQ : « Un appareil est indiqué « Sur commande » ». CGV de démonstration : section « Produits vendus sur
    commande », **à recopier dans les CGV réelles et à faire relire par l'avocat** (à mettre à jour si le % change).
  - Guide de test : parcours complet (section 5).
- [ ] À faire par le propriétaire : activer l'interrupteur, cocher les variantes, recopier et faire relire le texte CGV.
- [ ] À savoir (constaté pendant C3, non modifié) : une commande ordinaire en « Acompte et solde » payée par Wave ou
  Orange Money hors du site est annulée 24 h après sa création si le versement n'est pas enregistré à temps
  (l'expiration ordinaire). La règle « jamais annuler une commande peut-être payée » ne s'applique qu'à la vente sur
  commande.
