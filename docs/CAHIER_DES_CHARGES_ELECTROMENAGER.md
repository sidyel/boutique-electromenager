# Cahier des charges — Boutique d'électroménager, climatisation et froid

> À placer dans `docs/CAHIER_DES_CHARGES_ELECTROMENAGER.md` du **nouveau dépôt**.
> Ce projet est une **copie** de la boutique informatique (même code, mêmes règles). Ce document ne décrit que **ce qui change ou s'ajoute**. Tout ce qui n'est pas mentionné ici reste identique : comptes, sécurité, double authentification, panier, commande, paiement à la livraison et PayDunya, factures et avoirs, back-office, stock, SEO, suivi Meta et Google, déploiement, sauvegardes.
> Les règles de `CLAUDE.md` (code en français, mobile d'abord, aucune promesse écrite en dur, tests indépendants de l'ordre, etc.) et `docs/ENGAGEMENTS.md` s'appliquent toujours.

---

## 1. Le commerce

Vente en ligne d'appareils électroménagers au Sénégal, **avec installation par nos propres techniciens** :
- **climatisation** : split mural, multi-split, cassette, gainable, armoire ;
- **froid** : réfrigérateurs, congélateurs, vitrines réfrigérées, **chambres froides** ;
- **cuisson** : cuisinières (gaz, électriques, mixtes), fours, plaques, hottes ;
- **lavage** : machines à laver, sèche-linge, lave-vaisselle ;
- **petit électroménager** : ventilateurs, micro-ondes, mixeurs, fers, etc.

Clients : particuliers, mais aussi **professionnels** (restaurants, boutiques, hôtels, pharmacies, commerces alimentaires), en particulier pour la climatisation et les chambres froides.

Zone : **Dakar et les régions**, pour la livraison comme pour l'installation.

---

## 2. Identité visuelle

- Nouveau nom et nouveau logo (à définir), réglables dans l'admin comme aujourd'hui.
- **Couleur d'accent : un bleu moyen, ni trop clair ni trop foncé**, qui remplace l'orange de la boutique informatique sur les boutons d'action (« Ajouter au panier », « Voir les climatiseurs », etc.).
  - Point de départ proposé : accent `#1F5FBF`, survol `#174A94`, fond d'accent léger très pâle. Le texte blanc sur l'accent doit atteindre au moins le niveau AA, à vérifier et à ajuster sur `/guide-style`.
  - **Valeurs retenues (phase E0, décision du 2026-12-08, qui remplacent le point de départ ci-dessus)** : boutons et liens `#1E6FD9`, survol et état appuyé `#1F5FBF`, fonds légers `#EAF2FD`, décor sans texte `#3B82F6` ; information en gris ardoise `#475569` avec une icône ; « Reconditionné » en prune `#86198F`.
  - La couleur « info » actuelle (`#1D4ED8`) est elle aussi bleue : elle doit être **changée** pour rester nettement distincte de l'accent.
  - Les couleurs de succès (vert), d'alerte (ambre) et de promotion (rouge) restent distinctes de l'accent.
- Règles « anti-IA » inchangées : pas de dégradés bleu-violet, pas d'effet verre dépoli, pas d'illustrations 3D génériques. Le bleu doit faire **sérieux et frais**, pas « application de banque générée ».
- La police à chasse fixe pour les caractéristiques peut être conservée pour les tableaux techniques, mais la vitrine doit rester accessible à des clients **moins techniques** que ceux de l'informatique.

---

## 3. Catalogue

### 3.1 Catégories et caractéristiques (définies dans l'admin)
Exemples de caractéristiques par catégorie :
- **Climatiseurs** : puissance en **CV** (unité utilisée au Sénégal : 1 CV, 1,5 CV, 2 CV…) et en BTU, technologie Inverter (oui/non), gaz réfrigérant (R32, R410A…), classe énergétique, **tropicalisé** (adapté aux fortes chaleurs, classe climatique T3), surface conseillée, niveau sonore, alimentation, type (split, cassette…).
- **Réfrigérateurs et congélateurs** : capacité en litres, nombre de portes, froid ventilé (No Frost), classe énergétique, dimensions, tropicalisé.
- **Cuisinières** : nombre de feux, gaz / électrique / mixte, four (oui/non, capacité), largeur.
- **Lavage** : capacité en kg, vitesse d'essorage, classe énergétique.
- **Chambres froides** : dimensions intérieures, volume, température (positive ou négative), épaisseur des panneaux, groupe frigorifique.

### 3.2 Classe de livraison
Chaque produit (ou variante) a une **classe de livraison** : `PETIT`, `MOYEN`, `VOLUMINEUX`, `TRES_VOLUMINEUX`. Elle est saisie mais **n'entre pas dans le calcul des frais** (décision du 2026-12-12 : phase E6 supprimée, voir section 8).

### 3.3 Calculateur de puissance de climatisation
Outil public « Quelle puissance de climatiseur pour ma pièce ? » :
- saisies : surface (m²), hauteur sous plafond, exposition au soleil, nombre de personnes, usage (chambre, salon, bureau, commerce) ;
- résultat : puissance recommandée (CV et BTU), avec explication simple, et **lien vers les climatiseurs correspondants** (filtre prérempli) ;
- page indexable avec un vrai contenu (guide), pour le SEO ;
- formule documentée et réglable, à faire valider par un technicien de l'entreprise.

### 3.4 Démo
Nouvelles données de démonstration réalistes : climatiseurs, réfrigérateurs, cuisinières, machines à laver, petits appareils, quelques chambres froides standard, avec des marques courantes (Samsung, LG, Hisense, Midea, Gree, Haier, Beko, Whirlpool, Electrolux, Bosch…), prix FCFA plausibles mais fictifs, images neutres (aucune photo de fabricant).

---

## 4. Prestations d'installation

### 4.1 Catalogue des prestations (admin)
Une **prestation** est un service vendu avec un prix **fixe par type d'appareil** :
- exemples : « Installation split mural jusqu'à 1,5 CV », « Installation split 2 à 2,5 CV », « Installation cassette », « Raccordement cuisinière gaz », « Installation machine à laver », « Mise en service chambre froide standard » ;
- champs : nom, description, ce qui est inclus (ex. « 3 m de liaison frigorifique, support mural, mise en service »), prix, durée estimée, catégories de produits concernées, actif ;
- **suppléments à prix fixe** facultatifs (ex. « mètre de liaison supplémentaire », « support sur toiture »), constatés par le technicien sur place et encaissés à l'installation, avec trace dans la commande et la facture.

### 4.2 Vente
- Sur la fiche produit : case **« Ajouter l'installation (+ X F) »**, avec ce qui est inclus.
- Dans le panier et la commande : la prestation est une ligne liée au produit installé.
- Certains produits peuvent rendre l'installation **obligatoire** (ex. cassette, chambre froide standard).
- La prestation apparaît sur la facture comme une ligne de service.
- La TVA éventuelle s'applique selon le régime configuré (comme aujourd'hui).

### 4.3 Rendez-vous
- Le client choisit un **créneau** (demi-journée) parmi les disponibilités de sa zone, au moment de la commande ou plus tard depuis son suivi.
- Disponibilités calculées à partir du **planning des techniciens** et de la **zone** (délai minimum, jours ouvrés, capacité par créneau).
- Rappel automatique la veille (e-mail et NotificationClient, WhatsApp plus tard).
- Report ou annulation par le client jusqu'à un délai configurable.

### 4.4 Techniciens et interventions
- Nouveau rôle **`TECHNICIEN`** (double authentification obligatoire comme les autres rôles internes).
- **Écran technicien pensé pour le téléphone (360 px)** : interventions du jour, adresse avec lien vers la carte, appel et WhatsApp du client, détails de l'appareil, ce qui est inclus.
- Déroulé d'une intervention : planifiée → en route → sur place → **réalisée** (ou reportée / impossible avec motif).
- À la fin : liste de contrôle, **photos de l'installation**, suppléments réalisés, encaissement éventuel (paiement à la livraison, solde, suppléments), et validation par le client (nom et confirmation ; la signature dessinée est optionnelle).
- Admin : planning par technicien et par zone, affectation, réaffectation, charge de travail.
- Garantie d'installation (durée configurable) distincte de la garantie fabricant, visible sur la facture et dans l'espace client.

---

## 5. Packs

- **Packs fixes composés dans l'admin** : par exemple « Pack chambre fraîche : climatiseur 1 CV + installation + kit 3 m » ou « Pack cuisine : cuisinière + hotte + raccordement ».
- Composition : variantes de produits (avec quantités) et prestations.
- **Prix du pack** fixé dans l'admin, avec affichage de l'économie par rapport à la somme des éléments (calculée, jamais écrite en dur).
- **Disponibilité** calculée à partir du stock de chaque élément (le pack est en rupture si un élément l'est).
- Page publique du pack (fiche dédiée, SEO, JSON-LD), présence dans les listes et la recherche, et dans le flux Meta si pertinent.
- À la commande : le pack devient plusieurs **lignes de commande** (une par élément), avec le prix du pack **ventilé** entre les éléments selon une règle documentée, pour que la facture, les retours partiels, la garantie et le stock restent justes.
- Un pack ne se modifie plus une fois vendu (les commandes gardent leur composition figée).

---

## 6. Devis (chambres froides et projets)

### 6.1 Deux façons d'acheter
- **Modèles standard** de chambres froides (et de gros équipements) : vendus directement comme les autres produits, installation obligatoire.
- **Projets sur mesure** : parcours **« Demande de devis »**.

### 6.2 Demande de devis (client)
Formulaire mobile : type de projet (chambre froide, climatisation d'un local, autre), dimensions ou surface, température souhaitée (positive / négative), usage (viande, poisson, fruits et légumes, boissons, pharmacie…), lieu (zone, adresse), délai souhaité, photos facultatives, coordonnées. Lien depuis les catégories concernées, depuis la recherche sans résultat et sur WhatsApp.

### 6.3 Traitement (admin)
- Liste des demandes, statuts (nouvelle, visite technique planifiée, devis envoyé, accepté, refusé, expiré).
- **Visite technique** planifiable (même planning que les interventions).
- **Éditeur de devis** : lignes de produits, de prestations et lignes libres (fournitures, main-d'œuvre), remise, validité, conditions (acompte, délais).
- Devis numéroté **DEV-2026-000001**, en PDF, envoyé par e-mail et consultable par lien sécurisé.
- **Acceptation en ligne** par le client (lien à jeton), avec paiement de l'acompte prévu au devis.
- Un devis accepté **devient une commande** (avec ses lignes figées), puis suit le parcours habituel (installation, facture, solde).
- Événement publicitaire « demande de devis » (Lead) pour Meta et Google.

---

## 7. Paiement en plusieurs fois et gros montants

Le plafond de 500 000 F du paiement à la livraison est trop bas pour une partie du catalogue. Trois modes sont prévus, à activer séparément dans les paramètres :

1. **Acompte + solde** : un acompte (pourcentage ou montant configurable) payé en ligne par mobile money à la commande, le solde payé à la livraison ou à l'installation. Obligatoire au-delà d'un montant configurable.
2. **Paiement échelonné avant livraison** : le client paie en 2 à 4 fois (échéances par mobile money), et la livraison a lieu quand tout est payé. **Aucun risque d'impayé** pour la boutique. Règles à définir : réservation du stock ou non, délai maximal, que faire si une échéance n'est pas payée (rappel, annulation, remboursement des sommes déjà versées moins des frais éventuels annoncés).
3. **Paiement échelonné après livraison (crédit)** : le client reçoit l'appareil et paie ensuite. **Risque d'impayé et questions réglementaires** : à ne mettre en place qu'avec un partenaire de financement ou après avis juridique. Prévoir seulement l'interface dans un premier temps.

Pour chaque mode : échéancier visible par le client (compte et page de suivi), rappels avant échéance, encaissements rattachés à la commande, facture émise selon les règles comptables (à valider avec le comptable, notamment pour les acomptes), tableau de bord des échéances à venir et en retard.

Les paiements en ligne restent soumis aux mêmes règles que la boutique informatique (vérification serveur, idempotence, jamais confirmés par le navigateur). Tant que PayDunya n'est pas configuré, seuls les modes sans paiement en ligne sont proposés.

---

## 8. Livraison et zones

- Zones : Dakar (par secteurs) et **régions**, comme aujourd'hui.
- **Tarif de livraison : un tarif par zone**, comme aujourd'hui (décision du 2026-12-12). Pas de grille zone × classe de livraison, pas de supplément pour plusieurs gros articles. Les zones des régions existent déjà et restent telles quelles.
- **Date de livraison prévue pour toutes les commandes** : délai de la zone à la confirmation, affichée au client, e-mail quand elle est fixée ou change, modifiable par l'équipe (reprise en E7).
- **Installation par zone** : disponible ou non, supplément de déplacement éventuel, délai minimum, capacité par créneau.
- Livraison et installation peuvent être **le même jour** (un seul rendez-vous) ou séparées ; la date de pose garde son circuit de rendez-vous.
- Les promesses (délais, zones couvertes) viennent toujours des paramètres, jamais du code.

---

## 9. Après-vente

- Le SAV existant est réutilisé, avec en plus : **demande d'intervention** (panne, entretien) qui crée une intervention technicien, et rattachement à la garantie fabricant et à la garantie d'installation.
- **Contrats d'entretien** (par exemple nettoyage annuel des climatiseurs) : à prévoir plus tard comme prestation récurrente.

---

## 10. SEO, contenus et publicité

- Guides : « Quelle puissance de climatiseur choisir », « Inverter ou non », « Bien choisir son réfrigérateur », « Chambre froide : comment la dimensionner », avec liens vers les produits.
- Saisonnalité : la saison chaude favorise la climatisation et le froid ; prévoir des collections et bannières programmées.
- Suivi publicitaire : ajouter les événements propres à ce commerce (ajout d'une installation, demande de devis = Lead, choix d'un paiement échelonné), sans données personnelles en clair.
- Flux produits : produits et packs ; les prestations seules ne sont pas envoyées comme produits.

---

## 11. Ce qui est retiré par rapport à la boutique informatique

- Références et contenus propres à l'informatique (catégories, caractéristiques, guides, données de démo, textes).
- Le configurateur de PC (jamais construit) n'est pas prévu.
- Les engagements de `docs/ENGAGEMENTS.md` propres à l'informatique sont marqués « sans objet ».

---

## 12. Phases

| Phase | Contenu |
|---|---|
| **E0** | Duplication du dépôt, nouveaux noms (projet Docker, ports, bases, cookies), nouvelle identité (bleu), `CLAUDE.md` et `ENGAGEMENTS.md` adaptés |
| **E1** | Catalogue électroménager, classe de livraison, données de démo, calculateur de puissance |
| **E2** | Prestations d'installation, rendez-vous, rôle TECHNICIEN, écran technicien mobile, planning |
| **E3** | Packs |
| **E4** | Devis (chambres froides et projets), modèles standard |
| **E5** | Paiement en plusieurs fois (acompte + solde, échéancier avant livraison ; crédit après livraison préparé seulement) |
| ~~E6~~ | **Supprimée** (décision du 2026-12-12) : livraison par zone inchangée ; la date de livraison prévue passe en E7 |
| **E7** | Date de livraison prévue, facture finale avec versements, après-vente et garanties, SEO (pages d'installation par zone, FAQ, JSON-LD, sitemap, noindex), contrôle du suivi publicitaire, accessibilité tactile |
| **E8** | Recette complète et mise en ligne (en réutilisant les outils de la phase 9) |
