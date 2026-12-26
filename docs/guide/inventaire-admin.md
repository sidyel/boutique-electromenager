# Inventaire — administration

> Source du rédacteur du guide. Tiré du code de `origin/main` (commit 25f171f). Les textes entre guillemets sont ceux affichés à l'écran.
> Les droits détaillés et les statuts sont aussi repris dans `inventaire-commun.md`.

## 0. Accès, cadre général, droits

- Adresses : « /admin/connexion » (connexion), « /admin/invitation » (première connexion), « /admin » (tableau de bord), « /admin/mon-compte ».
- Rôles de l'administration : « Service client » (`SERVICE_CLIENT`), « Gestionnaire de stock » (`GESTIONNAIRE_STOCK`), « Administrateur » (`ADMIN`), « Super-administrateur » (`SUPER_ADMIN`). Ci-dessous : **SC**, **GS**, **AD**, **SA**. Le technicien a son propre écran (`inventaire-technicien.md`).
- Double authentification obligatoire pour tous les comptes de l'équipe (détails dans `inventaire-commun.md`).
- En haut à droite : « Mon compte », « Se déconnecter », et le cas échéant « {n} avertissement(s) de sécurité ».

### Code demandé avant une action sensible

Fenêtre « Confirmez avec votre code » : « Cette action est sensible. Saisissez le code à 6 chiffres de votre application d'authentification. » Boutons « Confirmer » / « Annuler ». Une fois saisi, le code reste valable 10 minutes (non réglable).

Actions qui le demandent :

| Domaine | Actions |
|---|---|
| Équipe | inviter, renvoyer l'invitation, changer le rôle, désactiver, réactiver, réinitialiser la double authentification |
| Produits | supprimer un produit ; appliquer un import CSV qui change un prix, un prix barré ou la mise en vente d'une variante |
| Factures | émettre un avoir ; exporter les factures en CSV ; modifier les mentions légales de facturation |
| Retours et écarts | retour client ; les trois régularisations d'écart (encaissement, avoir, perte) |
| Remboursements | « Marquer remboursé » ; « Marquer remis » (main propre) |
| Versements | enregistrer un versement, prolonger l'échéance, annuler et rembourser, « Remboursement fait » |
| Devis | enregistrer un versement de devis ; enregistrer le paiement d'une visite technique |
| Techniciens | enregistrer une remise de caisse ; rapprocher un paiement mobile |
| Paramètres | « Paiement à la livraison » ; « Interventions » (numéros marchands) |
| Données | exporter les clients (CSV) ; exporter le fichier Google Ads |

**Ne demandent pas de code** (à dire au lecteur) : modifier un prix dans la fiche d'une variante, les mouvements de stock, confirmer ou annuler une commande, les codes promo, les zones.

### Menu, dans l'ordre affiché

| Menu | Adresse | SC | GS | AD | SA |
|---|---|---|---|---|---|
| « Tableau de bord » | /admin | oui | oui | oui | oui |
| « À confirmer » | /admin/commandes/a-confirmer | oui | oui | oui | oui |
| « Commandes » | /admin/commandes | oui | oui | oui | oui |
| « Produits » | /admin/produits | – | oui | oui | oui |
| « Stock » | /admin/stock | – | oui | oui | oui |
| « Rendez-vous » | /admin/rendez-vous | oui | – | oui | oui |
| « Planning » | /admin/planning | oui | – | oui | oui |
| « Clients » | /admin/clients | oui | – | oui | oui |
| « Avis » | /admin/avis | oui | – | oui | oui |
| « Après-vente » | /admin/sav | oui | – | oui | oui |
| « Devis » | /admin/devis | oui | – | oui | oui |
| « Versements » | /admin/echeancier | oui (lecture) | – | oui | oui |
| « Catégories » | /admin/categories | – | – | oui | oui |
| « Marques » | /admin/marques | – | – | oui | oui |
| « Caractéristiques » | /admin/caracteristiques | – | – | oui | oui |
| « Packs » | /admin/packs | – | – | oui | oui |
| « Installation » | /admin/installation | – | – | oui | oui |
| « Capacités » | /admin/disponibilites | – | – | oui | oui |
| « Collections » | /admin/collections | – | – | oui | oui |
| « Codes promo » | /admin/codes-promo | – | – | oui | oui |
| « Bannières » | /admin/bannieres | – | – | oui | oui |
| « Pages » | /admin/pages | – | – | oui | oui |
| « Articles » | /admin/articles | – | – | oui | oui |
| « Conversions » | /admin/conversions | – | – | oui | oui |
| « Remboursements » | /admin/paiements | – | – | oui | oui |
| « Caisse techniciens » | /admin/caisse | – | – | oui | oui |
| « Écarts » | /admin/ecarts | – | – | oui | oui |
| « À remettre » | /admin/remises | – | – | oui | oui |
| « Factures » | /admin/factures | – | – | oui | oui |
| « Paramètres » | /admin/parametres | – | – | oui | oui |
| « Équipe » | /admin/utilisateurs | – | – | – | oui |
| « Journal » | /admin/journal | – | – | – | oui |

Écrans hors menu : « Compétences et absences » (/admin/techniciens, lien depuis le planning), « Feuille de route » (/admin/planning/feuille-de-route), « Réglages des commandes » (/admin/reglages-commandes, voir §2.6).

---

## 1. Tableau de bord — /admin (tous)

Titre « Tableau de bord », « Ce qui attend l'équipe, puis les chiffres de la boutique. »

### « À faire maintenant »

Chaque case : nombre, libellé, montant éventuel, « Plus ancien : aujourd'hui » ou « depuis n jour(s) », ou « Rien à traiter ».

| Compteur | Vu par | Ce qu'il compte | Que faire | Lien |
|---|---|---|---|---|
| « Commandes à confirmer » | tous | commandes en attente d'appel | appeler, confirmer ou annuler | À confirmer |
| « Écarts à régulariser » (montant) | AD, SA | livrées avec moins encaissé que le total | encaisser le complément, avoir ou perte | Écarts |
| « Remboursements en ligne à faire » (montant) | AD, SA | paiements reçus à rendre | rembourser hors site puis « Marquer remboursé » | Remboursements |
| « Remboursements en main propre à remettre » (montant) | AD, SA | avoirs sur commandes payées à la livraison | remettre l'argent puis « Marquer remis » | À remettre |
| « Argent des techniciens non remis » (montant) | AD, SA | encaissements en espèces pas encore remis | recevoir la caisse | Caisse techniciens |
| « Paiements mobiles à vérifier » (montant) | AD, SA | Wave / Orange Money déclarés, non rapprochés | vérifier sur le compte marchand | Caisse techniciens |
| « Conversions publicitaires en échec » (dont « n abandonnée(s) ») | AD, SA | envois échoués, en attente depuis plus que le délai d'alerte, ou abandonnés sur 7 jours | lire la réponse ; reprise automatique ; faire vérifier les accès Meta/Google | Conversions |
| « E-mails envoyés aujourd'hui (quota n) » + « ce mois-ci sur n » | AD, SA | n'apparaît qu'au seuil d'alerte (80 %), si un quota est configuré sur le serveur | prévenir qui gère le service d'envoi | – |
| « Packs en vente sans économie pour le client » | AD, SA | n'apparaît que s'il y en a | revoir le prix du pack | Packs |
| « Interventions à réaffecter » | SC, AD, SA | technicien absent ou désactivé (n'apparaît que s'il y en a) | réaffecter | Planning |
| « Créneaux sans assez de techniciens » | SC, AD, SA | idem, n'apparaît que s'il y en a | déplacer, affecter, inviter | Planning |
| « Demandes après-vente ouvertes » (dont « sans première réponse ») | SC, AD, SA | ni résolues ni refusées | répondre, planifier | Après-vente |
| « Avis à modérer » | SC, AD, SA | avis en attente | approuver ou rejeter | Avis |
| « Variantes en rupture de stock » | GS, AD, SA | stock 0 (variantes en vente, produits non retirés) | réapprovisionner | Stock, filtre ruptures |
| « Variantes à stock faible » | GS, AD, SA | stock ≤ seuil d'alerte | réapprovisionner | Stock, filtre faible |

Les retards de versement, les rendez-vous « à fixer » / « à appeler » et les demandes de devis **n'ont pas de compteur** : il faut ouvrir leurs écrans.

### « Chiffres de la période » (AD, SA seulement)

- Choix : « 7 jours », « 30 jours », « Ce mois », « Mois dernier », « Dates… » puis « Afficher ». Période limitée à un an. Par défaut : 30 jours.
- « Commandes passées », « Panier moyen », « CA encaissé, net d'avoirs » (encaissements à la livraison + paiements en ligne confirmés − avoirs).
- Courbes (par jour, ou par semaine au-delà de 62 jours).
- « Meilleures ventes » (10), « Ventes de packs » (10), « Ventes par source » (8 sources puis « autres sources » ; « direct ou inconnu »), « Annulations des commandes payées à la livraison » (avec motifs, « Motif non renseigné »), « Paniers → commandes (approximatif) ».

---

## 2. Commandes

### 2.1 « À confirmer » — /admin/commandes/a-confirmer (tous)

- Une seule commande à la fois, avec « n en attente » et « Toutes les commandes ». Liste vide : « Plus aucune commande à confirmer. » (actualisation toutes les 30 secondes).
- Affiché : numéro, nom (ou « Client sans nom »), téléphone, total, « Passée le … · annulée automatiquement le … », l'historique du numéro (« Première commande de ce numéro. » ou « Ce numéro a n autre(s) commande(s) » : livrées, annulées, injoignables, faux numéro, en cours ; « Voir ces commandes »), « Articles », « Livraison : », le bloc d'installation, « Total à encaisser à la livraison : … (dont livraison …) ».
- Devis accepté : « Devis accepté : acompte attendu. La commande se confirme en enregistrant le versement. » Pas de bouton « Confirmer ».
- Boutons : « Appeler », « WhatsApp » (message prérempli réglable), « Annuler », « Confirmer ».
- « Annuler » ouvre « Motif de l'annulation » : « Client injoignable », « Faux numéro », « Le client a annulé », « Rupture de stock », « Autre (à préciser) » (champ « Précision ») ; « Le client sera prévenu par message, avec ce motif. » Puis « Annuler la commande » ou « Retour ».
- Si un collègue a traité la commande : « La commande X a été traitée par un collègue. »
- Conséquences : voir §2.4.

### 2.2 « Commandes » — /admin/commandes (tous)

Filtre « Statut » (par défaut : à confirmer), bouton « Écran de confirmation ». Colonnes « Commande », « Client », « Date », « Paiement » (« À la livraison », « Sur devis », « Acompte + solde », « En plusieurs fois », « En ligne »), « Total ». « Précédent » / « Suivant ». Vide : « Aucune commande avec ce statut. »

### 2.3 Fiche commande — /admin/commandes/{numéro} (tous)

Affiche : numéro et statut, client (liens téléphone et « WhatsApp »), e-mail, adresse, date et mode de paiement, motif d'annulation, alertes (« Écart d'encaissement : … à régulariser. » avec « Voir les écarts » ; « … à remettre au client en main propre (avoir X). » avec « Marquer remis » ; « … à rembourser au client (fournisseur). Le service financier le marque remboursé dans « Remboursements ». »), « Articles » (packs en tête de groupe), sous-total, livraison, remise, total, « Actions », « Facture et avoirs », « Historique ».

### 2.4 Actions et conséquences

| Bouton | Visible quand | Qui | Conséquences | Message |
|---|---|---|---|---|
| « Confirmer » | à confirmer (sauf devis) | tous | statut confirmée ; e-mail « Commande {n} confirmée » (paiement à la livraison), avec la date de livraison prévue ; autres modes : e-mail avec la date de livraison ; conversions publicitaires selon les règles | « Commande confirmée. » |
| « Mettre en préparation » | confirmée ou payée | tous | statut « En préparation » | « Mise en préparation. » |
| « Expédier » | confirmée, payée, en préparation | tous | statut « Expédiée » ; e-mail « Commande {n} expédiée » (paiement à la livraison) | « Commande expédiée, le client est prévenu. » |
| « Livrer et encaisser » | confirmée, payée, en préparation, expédiée | tous | livraison, encaissement, **facture émise et envoyée** | « Livraison enregistrée. » |
| « Retour client » | livrée, avec facture et des articles non crédités | AD, SA | avoir, stock éventuellement, remboursement | voir §2.5 |
| « Régulariser l'écart par un avoir » | écart ouvert | AD, SA | avoir, rien remis en stock | « Écart soldé. » ou « Reste X FCFA à régulariser. » |
| « Annuler » | en attente de paiement, à confirmer, confirmée | tous | statut annulée, stock libéré ; client prévenu avec le motif (sauf « Le client a annulé ») pour le paiement à la livraison | « Commande annulée. » |
| « Renvoyer le lien de suivi » | toujours | tous | nouveau lien par e-mail et téléphone ; l'ancien ne marche plus | « Nouveau lien de suivi envoyé au client. » |

Une commande payée ou en préparation n'a **pas** de bouton « Annuler » sur cet écran.

Formulaire « Livraison » (paiement à la livraison) : « Montant encaissé (FCFA) », « Moyen d'encaissement » (« Espèces », « Wave remis au livreur », « Orange Money remis au livreur », « Autre »), « Encaissé par (livreur) » ; si le montant est inférieur au total : « Motif de l'écart (X) » (« Monnaie manquante », « Article contesté », « Remise accordée », « Autre »). Commande réglée en ligne : « Commande réglée en ligne : la livraison suffit. » Bouton « Enregistrer la livraison ».

Autres blocs de la fiche :
- « Livraison prévue » (livraison à domicile sans rendez-vous) : « fixée par l'équipe » ou « estimée (délai de la zone depuis la confirmation) » ; « Pas encore de date : elle est estimée à la confirmation de la commande. » ; « Date de livraison », « Enregistrer la date », « Revenir à l'estimation ».
- « Installation » (rendez-vous) : voir §5.1. Réservé à SC, AD, SA côté serveur.
- « Versements » (acompte + solde, plusieurs fois) : voir §7.
- « Versements du devis » : voir §8.
- « Facture et avoirs » : « Télécharger le PDF » pour chaque pièce ; « Facture complémentaire (suppléments) » avec « Faire un avoir » (AD, SA).

### 2.5 Retour client (depuis la fiche commande, AD/SA, code demandé)

- « Choisissez ce que le client rend. Un avoir est émis, puis le client est remboursé. » Boutons − / + par ligne (« n restant(e) sur m »), « Tout rendre », « Tout a déjà été crédité sur cette facture. »
- Case « Remettre les articles en stock » : « Décochez si les articles rendus sont abîmés ou ne peuvent plus être vendus. »
- « Motif » (obligatoire), « Valider le retour » (ou « Émettre l'avoir »), « Annuler ».
- Résultat : « Retour enregistré : avoir AV… de X FCFA. », « Articles remis en stock. » ou « Aucun article remis en stock. » ; l'avoir est envoyé au client par e-mail.
- Remboursement : commande payée en ligne → paiement « à rembourser » (écran Remboursements) ; payée à la livraison → « À remettre ».

### 2.6 « Réglages des commandes » — /admin/reglages-commandes

Écran **absent du menu** ; mêmes réglages que Paramètres › « Messages de l'équipe » : « Message WhatsApp de confirmation » (variables [nom du site], [prenom], [numero], 500 caractères), « Destinataires de l'e-mail « nouvelle commande » (un par ligne) », « Enregistrer » → « Réglages enregistrés. »

---

## 3. Catalogue

### 3.1 « Produits » — /admin/produits (GS, AD, SA)

- « Rechercher (nom, slug ou SKU) », « Statut » (« Tous », « Publiés », « Masqués et brouillons », « Retirés »), « Chercher », « Nouveau produit », « Import / export CSV ».
- Par produit : photo, nom, marque, catégorie, statut (« Publié », « Masqué », « Retiré », « Brouillon »), variantes, stock, « Prix dès » ; « Modifier », « Photos », « Publier » / « Masquer ». « Précédente » / « Suivante ». Vide : « Aucun produit ne correspond. »

### 3.2 Fiche produit — /admin/produits/nouveau et /{id} (GS, AD, SA)

Sections et champs :
- « Identité » : « Nom du produit », « Adresse de la page (slug) » (un changement redirige en 301 si le produit a déjà été publié), « Marque », « Catégorie » (les caractéristiques qui ne s'appliquent plus sont retirées), « État » (« Neuf », « Reconditionné »), « Classe de livraison (exigée pour publier) » (« Petit (mixeur, fer, ventilateur) », « Moyen (micro-ondes, hotte) », « Volumineux (split, cuisinière, lave-linge) », « Très volumineux (grand réfrigérateur, armoire, chambre froide) »), « Installation proposée » (« Aucune installation » ou une prestation), « Installation obligatoire pour ce produit », « Vendu sur devis (ni prix ni panier) », « Garantie (mois) », « GTIN / code-barres (8 à 14 chiffres) », « Référence fabricant (MPN) », « Mettre en avant sur l'accueil ».
- « Descriptions » : « Description courte (cartes et résultats) » (500) ; « Description détaillée » (éditeur : gras, italique, « Titre », paragraphe, listes, « Lien », « Effacer »).
- « Référencement Google » : titre et description facultatifs, compteurs et aperçu.
- « Caractéristiques techniques » : champs définis pour la catégorie.
- Boutons : « Créer le brouillon » / « Enregistrer les modifications », « Publier » (grisé tant que « Pour publier ce produit, il manque : » affiche des éléments), « Masquer », « Dupliquer » ; AD/SA : « Retirer du catalogue », « Supprimer » (seulement si jamais commandé).
- « Photos et vidéos » en tête de fiche.

« Variantes et prix » : par variante « SKU » (figé une fois commandée ou publiée), « Libellé », « Prix (FCFA) », « Prix barré (FCFA) », « Stock (lecture seule) », « Seuil d'alerte », « Poids (g) », « Quantité max par commande », GTIN, MPN, classe de livraison, « Installation de cette variante » (« Celle du produit », une prestation, ou « Sans installation (pas proposée en ligne) » ; avertissement si la puissance sort de la plage de la prestation ; AD/SA seulement, journalisé), « Variante en vente », « Caractéristiques propres à cette variante » ; « Enregistrer cette variante ». GS ne peut pas toucher prix, prix barré ni mise en vente (« Les prix et la publication des variantes sont réservés à l'administration. Le stock se règle dans les mouvements de stock. »). AD/SA : « Ajouter une variante » (créée masquée, stock 0).

Dialogues :
- « Supprimer définitivement ? » : produit, variantes, caractéristiques et photos (aussi sur Cloudinary) effacés ; code demandé ; irréversible.
- « Retirer « nom » du catalogue ? » : le produit disparaît du site, les commandes passées restent ; choix facultatif d'un remplaçant (publié) → redirection 301 ; aperçu du code HTTP ; « Confirmer le retrait ».
- « Dupliquer ce produit » : brouillon sans photos ni avis, nouveau SKU par variante ; « Créer la copie ».

Effet sur la publicité : le SKU est l'identifiant des flux Google et Meta et du suivi (flux mis à jour toutes les heures, s'ils sont activés).

### 3.3 Photos et vidéos — /admin/produits/{id}/medias (GS, AD, SA)

- Compteur « n / max images · n / max vidéos ».
- Par média : « Image principale », « Texte alternatif », « Enregistrer le texte », « Mettre en principale », ↑ ↓, « Supprimer » (confirmation « Supprimer ce média définitivement ? »).
- « Ajouter des images » : JPEG, PNG, WebP, HEIC ; 5 Mo au plus par fichier envoyé ; texte alternatif obligatoire ; « Envoyer ».
- « Ajouter une vidéo YouTube » : « Lien de la vidéo », « Texte alternatif », « Ajouter la vidéo ».
- « Image de démonstration (non stockée sur Cloudinary). » pour les données de démonstration.
- Un même fichier ne peut pas être ajouté deux fois au même produit : « déjà présent sur ce produit » (409
  `IMAGE_DEJA_PRESENTE`), sans rien envoyer à Cloudinary.

#### Envoi de nombreuses photos par script (`infra/scripts/envoyer_photos.py`, GS, AD, SA)

Pour un lot de photos préparées hors du site (dossier par produit) et un fichier `photos-lotN.csv`
(`dossier;sku;fichier;ordre;texte_alternatif;remplace`). Python 3.10 ou plus, rien à installer.

- Lancé sur son propre ordinateur ; e-mail, mot de passe et code à 6 chiffres saisis au clavier (rien ne s'affiche
  pour les deux derniers), jamais écrits. Une connexion par lancement ; la session est fermée à la fin.
- **Simulation par défaut** : produit trouvé, photos, ordre, textes alternatifs, erreurs. `--envoyer` pour envoyer,
  puis taper `OUI` ; pour un site autre que localhost, retaper son adresse complète. `--produit <SKU ou dossier>`
  pour un essai sur un seul produit.
- Une photo à la fois, avec une pause (`--pause`, 2 s) ; 429 : attente du délai indiqué par le site.
- Relancer ne crée pas de doublon (empreinte SHA-256 calculée par le serveur). Ordre du fichier et photo principale
  (n° 1) appliqués puis vérifiés.
- Remplacement : colonne `remplace` = nom de la photo provisoire du même dossier ; l'originale est envoyée, mise à la
  même place (principale si l'ancienne l'était), vérifiée, puis seule la photo nommée est supprimée (Cloudinary
  compris). En cas d'échec, la photo provisoire reste.
- Un produit qui a déjà des photos envoyées sans le script (sans empreinte) est ignoré et signalé ;
  `--ajouter-malgre-anciennes` propose de les compléter, produit par produit, après confirmation.
- Rapport `rapport-<mode>-<lot>-<date>.md` à côté du fichier du lot : envoyées, remplacées, ignorées, refusées avec
  la raison ; aucun secret.
- Recherche exacte utilisée : `GET /api/admin/produits/par-reference?valeur=<SKU ou slug>` (mêmes droits que les photos).

### 3.4 Import et export CSV — /admin/produits/import (GS, AD, SA)

- « Télécharger catalogue.csv » (une ligne par variante).
- « Importer un fichier » : 5 Mo et 2 000 lignes au plus ; « Voir l'aperçu » puis « Appliquer (n ligne(s)) ». Ni images ni stock ; les nouveaux produits sont en brouillon ; lignes en erreur ignorées. Code demandé si un prix, prix barré, mise en vente ou installation change.
- Colonnes : sku ; produit_slug ; nom ; marque ; categorie ; etat ; garantie_mois ; gtin ; mpn ; description_courte ; description_longue ; meta_titre ; meta_description ; libelle_variante ; attributs ; prix ; prix_barre ; poids_grammes ; quantite_max ; seuil_alerte ; variante_active ; variante_gtin ; variante_mpn ; classe_livraison ; variante_classe_livraison ; prestation ; variante_prestation ; car_<clé> ; var_<clé>.
- Installation : `prestation` (produit) = code d'une prestation ou `AUCUNE` ; `variante_prestation` (variante) =
  `PRODUIT` (celle du produit), `AUCUNE` (pas d'installation en ligne pour cette puissance) ou code d'une prestation ;
  vide = inchangé ; code inconnu = ligne en erreur. Changement réservé à AD et SA (journalisé).

### 3.5 « Stock » — /admin/stock (GS, AD, SA)

- Recherche « Produit, SKU ou code-barres », « Scanner » (caméra, si le navigateur le permet ; « Saisir le code à la main »), « Chercher ». Filtres « Tous », « Stock faible (n) », « Ruptures (n) ». « Voir plus ».
- Un appui ouvre la variante : « Vendable », « Réservé », « Sur l'étagère ».
- Opérations :
  - « Réception » : « Quantité reçue », « Référence (bon de livraison, facultatif) », « Enregistrer la réception ».
  - « Inventaire » : « Quantité comptée sur l'étagère » ; « Aucun écart : le stock est juste. » ou « Écart : +n » ; « Enregistrer le comptage ». Refus si moins que le réservé (« Moins que les n article(s) déjà réservés : recomptez. »).
  - « Ajustement » : « Retirer » / « Ajouter », « Motif (obligatoire) » (suggestions « Casse », « Perte », « Vol », « Erreur de saisie », « Retrouvé en rayon »), « Enregistrer l'ajustement ».
- « Seuil d'alerte (stock faible) » → « Enregistrer » (« Seuil enregistré. »).
- « Voir l'historique » : « Réception », « Vente », « Ajustement », « Retour client », « Commande annulée », avec auteur et date.
- Effet : disponibilité sur le site et dans les flux.

### 3.6 « Catégories » — /admin/categories (AD, SA)

Arbre avec « n produit(s) en ligne sur m », « désactivée », flèches de tri. « Nouvelle catégorie ». Champs : « Nom », « Catégorie parente », « Adresse (/categorie/…) » (301 si changée), « Catégorie visible sur le site » (désactivée : redirection 301 vers la parente, ou page 410), « Description courte », « Titre pour Google », « Catégorie Google Merchant », « Description pour Google », « Texte de référencement », image de tuile (carrée, 600 px min.), bannière (1920 × 600). « Enregistrer », « Fermer », « Supprimer » (impossible avec des produits ou sous-catégories ; confirmation).

### 3.7 « Marques » — /admin/marques (AD, SA)

« Nouvelle marque ». « Nom », « Adresse (/marque/…) » (301), « Description », titre et description Google, « Logo (PNG, JPEG ou WebP) » / « Retirer le logo ». « Supprimer » impossible si des produits la portent (confirmation).

### 3.8 « Caractéristiques » (titre « Caractéristiques techniques ») — /admin/caracteristiques (AD, SA)

Choisir une catégorie. Liste (héritées : « Définie sur « X » »). « Nouvelle caractéristique » : « Libellé affiché », « Clé technique » (figée ensuite), « Type de valeur » (« Texte », « Nombre », « Oui / non », « Liste de choix » ; figé dès qu'il y a des valeurs), « Choix possibles (un par ligne) », « Groupe du tableau », « Unité », « Proposer comme filtre dans la catégorie », « Utiliser dans la recherche du site », « Position sur la carte produit » (1 à 4), « Libellé court sur la carte ». Suppression avec nombre de valeurs et de produits affectés (irréversible).

### 3.9 « Packs » — /admin/packs (AD, SA)

Liste : état (« En vente », « En rupture », « Hors de ses dates »…), SKU, stock, « n facturé(s) », « Économie affichée » ou « Aucune économie… ». « Nouveau pack » : « Nom », « Référence (SKU…) », « Adresse de la page », « Prix fixe TTC du pack (FCFA) », « Résumé », « Description », « Composition » (produits et installations, quantités), « Aperçu de la facture d'un pack », « Durée de la visite d'installation » (demi-journée ou journée), dates de vente (heure de Dakar), titre et description Google, « Pack en vente ». « Enregistrer », « Fermer », « Supprimer » (impossible si déjà commandé ; la référence ne change plus). Photos (8 au plus) : « Principale », « Supprimer » ; sans photo propre, le site montre celles des produits.

### 3.10 « Installation » — /admin/installation (AD, SA)

- « Prestations d'installation » : « Nouvelle prestation » : « Code », « Nom affiché au client », « Ce qui est inclus », « Prix fixe TTC (FCFA) », « Durée » (« Une demi-journée » / « Une journée »), « Garantie d'installation (mois) », « Puissance minimale couverte (CV, facultatif) », « Puissance maximale couverte (CV, facultatif) », « Prestation active ». Suppression impossible si vendue ou utilisée par un produit ou une variante ; désactivation impossible si un produit à installation obligatoire en dépend (par lui-même ou par une de ses variantes).
- « Suppléments sur place » (facturés par le technicien) : « Nouveau supplément » : « Code », « Nom », « Unité », « Prix par unité (FCFA) », « Supplément actif ». Suppression avec confirmation.

### 3.11 « Collections » — /admin/collections (AD, SA)

Champs « Titre », « Adresse (/promo/…) », « Description », « Début », « Fin », « Collection activée », « Visible pour Google », titre et description Google, produits ordonnés. États « En ligne », « Programmée », « Terminée », « Désactivée ». Suppression avec confirmation.

**Aucune page publique n'affiche les collections** : pas de route « /promo/… » sur le site. Ne pas promettre ce résultat dans le guide (voir À VÉRIFIER).

---

## 4. Clients, avis, après-vente

### 4.1 « Clients » — /admin/clients (SC, AD, SA)

- « Lecture seule : les données personnelles ne se modifient pas ici. » Recherche « Nom, e-mail, tél. ».
- AD/SA : « Exporter les clients (CSV) » (code demandé).
- Fiche : e-mail (« (non vérifié) »), téléphone, inscription, « Actif » / « Désactivé », commandes et total, consentement « Accepte les e-mails marketing » / « N'accepte pas les e-mails marketing », « Commandes », « Avis », « Après-vente ».
- « Paiement à la livraison » : « Motif du blocage (obligatoire) » → « Bloquer le paiement à la livraison » (« Paiement à la livraison bloqué pour ce numéro. ») ; « Motif du déblocage (obligatoire) » → « Débloquer » ; « Historique ». « Le client garde le paiement par mobile money. Il voit un message neutre, sans le motif. » Sans téléphone : « Aucun numéro enregistré sur ce compte. »

### 4.2 « Avis » (titre « Avis clients ») — /admin/avis (SC, AD, SA)

Filtre « À modérer », « Approuvés », « Rejetés », « Tous » ; recherche. « Approuver » (« Avis approuvé : il est publié et compte dans la note du produit. »), « Rejeter… » (motif interne obligatoire, 5 à 500 caractères), « Répondre » / « Modifier la réponse » (vide : retire la réponse). Mention « achat vérifié », photos jointes.

**Le site n'a pas de formulaire pour qu'un client dépose un avis** : cet écran ne reçoit que des avis existants (données de démonstration notamment).

### 4.3 « Après-vente » — /admin/sav (SC, AD, SA)

- « Saisir une demande » (au nom d'un client) : retrouver la commande (numéro, téléphone ou nom ; au moins 3 caractères ; la commande doit être expédiée ou livrée), « Produit concerné », « Motif » (« Produit défectueux », « Produit non conforme », « Rétractation », « Garantie »), « Description », « Créer la demande ».
- Filtres : « Statut » (« À traiter », chaque statut, « Toutes »), « Objet » (« Appareil », « Installation », « Entretien »), « Intervention » (« Gratuites », « Payantes »), « Garantie » (« Garantie fabricant », « Garantie installation », « Hors garantie »), n° de commande.
- Statuts : « Reçue », « Planifiée », « En cours », « Attente du client », « Résolue », « Refusée ». « Planifiée » ne se choisit pas à la main : elle vient de la planification.
- Refus : « Motif du refus (communiqué au client) » → « Refuser la demande ».
- « Intervention » : « Jour », « Moment » (« Matin » / « Après-midi »), « Technicien » → « Planifier » ou « Déplacer » (« Intervention planifiée : le client est prévenu. ») ; « Annuler l'intervention » tant qu'elle n'a pas commencé.
- « Photos du client », « Photos (n/10) » (ajouter, « Retirer »), « Échanges » : « Nouveau message », case « Note interne (le client ne la voit pas) », « Répondre au client » ou « Ajouter la note ».
- E-mails : changement de statut et réponse. Sans adresse e-mail, **le client ne reçoit rien** (aucun envoi WhatsApp/SMS branché) : l'appeler.

---

## 5. Rendez-vous et techniciens

### 5.1 « Rendez-vous » (titre « Rendez-vous d'installation ») — /admin/rendez-vous (SC, AD, SA)

- Onglets « Planning » (14 jours à partir de la date choisie ; 61 au plus), « À fixer (n) » (« Installations vendues sans date. »), « À appeler (n) » (« Rappel non parti (pas d'e-mail ou échec), commandes livrées sans rendez-vous, interventions impossibles et rendez-vous à déplacer. »).
- Raisons d'appel : « Rappel à faire : rendez-vous … », « Livrée depuis plus de trois jours sans rendez-vous. », « Rendez-vous prévu avant la livraison : à déplacer. », « Le technicien n'a pas pu intervenir : à replanifier. »
- Actions : « Appeler », « Fixer » / « Déplacer ou annuler », « Détail » (terminée), « Client appelé » (retire de la liste). Vide : « Personne dans cette liste. »

**Bloc « Installation »** (ici et sur la fiche commande) : date ou « Rendez-vous à fixer », étape (« Technicien en route », « Technicien sur place », « Installation terminée », « Intervention impossible »), technicien, « Date de livraison » (« Enregistrer la date de livraison », « Revenir à l'estimation » ; pas d'installation avant la livraison), « Fixer le rendez-vous » / « Déplacer » (sélecteur de créneaux), « Forcer ce créneau » après un refus, « Annuler le rendez-vous » (confirmation « Annuler ce rendez-vous ? Le client sera prévenu et la commande repassera « à fixer ». »). E-mails « Votre rendez-vous d'installation », « … déplacé », « … annulé ».

### 5.2 « Planning » (titre « Planning des techniciens ») — /admin/planning (SC, AD, SA)

- « Jour » / « Semaine », ← →, date, « Afficher par » technicien ou zone, filtre « Zone », lien « Compétences et absences ».
- Alertes « n intervention(s) à réaffecter » (bouton « Réaffecter {commande} ») et « Pas assez de techniciens ».
- Cartes : commande, quartier, client, prestations, mentions « Commande à confirmer », « Même client et même adresse : … » ; « Absent », « fermé » ; « Affecter » ; « Feuille de route » (vue jour). Section « Visites pour devis ».
- Affectation : liste des techniciens avec « Déjà pris sur ce créneau », « Absent ce jour-là », « Sans la compétence : … » ; « Affecter », « Retirer », « Affecter quand même », « Choisir un autre technicien ». « Personne n'est à la fois libre et compétent sur ce créneau. » ; « L'intervention a commencé : le technicien ne change plus. » Le technicien reçoit un e-mail (affectation, retrait, déplacement).

### 5.3 « Feuille de route » — /admin/planning/feuille-de-route (SC, AD, SA)

« Imprimer ou enregistrer en PDF » : par intervention créneau, commande, client, téléphone, adresse, appareils, prestations, suppléments, « À encaisser » (« commande à confirmer avant de partir »), « Notes : » ; « Tarif des suppléments ».

### 5.4 « Compétences et absences » — /admin/techniciens (lecture SC ; écriture AD, SA)

- Par technicien actif : « Prestations qu'il sait faire », « Zones couvertes », « Enregistrer » ; « Absences » (« Du », « Au », « Motif » : « Congé », « Maladie », « Autre ») → « Ajouter l'absence » (« … voyez le planning pour les interventions à réaffecter. »), « Supprimer ».
- « Aucune compétence saisie : ce technicien n'est proposé nulle part. » Les zones ne font que le placer en tête de liste.

### 5.5 « Capacités » (titre « Capacités et jours fermés ») — /admin/disponibilites (AD, SA)

- « Capacité habituelle » par zone (réglée dans Paramètres › « Zones et tarifs »).
- « Exceptions par date » : « Zone », « Date », « Créneau » (« Journée entière », « Matin », « Après-midi »), « Interventions possibles » (0 ferme ; les rendez-vous pris sont gardés), « Motif », « Enregistrer l'exception », « Retirer ».
- « Jours fermés chaque semaine » → « Enregistrer la semaine ».
- « Jours fermés de l'année » (Tabaski, Korité, Magal…) : « Date », « Libellé », « Fermer ce jour », « Rouvrir ».

### 5.6 « Caisse techniciens » — /admin/caisse (AD, SA)

- « Espèces non remises : X ». Par technicien : encaissements (commande, « commande » ou « suppléments », moyen, date), « Montant remis » ; en cas de différence « Il manque » / « En trop » et « Motif de l'écart » obligatoire ; « Enregistrer la remise » (code demandé). « Aucune espèce en attente. »
- « Paiements mobiles à vérifier » : retrouver le paiement sur le compte marchand, « Référence sur le compte marchand », « Paiement retrouvé » (code demandé).
- « Dernières remises » (50) : date, technicien, « reçu par », écart et motif.

---

## 6. Argent : remboursements, écarts, à remettre, factures

### 6.1 « Remboursements » (titre « Paiements à rembourser ») — /admin/paiements (AD, SA)

Colonnes « Commande », « Fournisseur », « Référence », « Montant », « Reçu le », « Action ». « Marquer remboursé » (code demandé), **après** avoir rendu l'argent hors du site. Vide : « Aucun paiement à rembourser. » Aucun remboursement automatique.

### 6.2 « Écarts » (titre « Écarts d'encaissement ») — /admin/ecarts (AD, SA, code demandé)

Par commande : « Attendu », « Reçu », « Écart », « Motif », « Encaissé par », « Le ». Trois issues : « Encaisser le complément » (montant, moyen, « Précisez le moyen », « Encaissé par », « Enregistrer ») ; « Régulariser par un avoir » ; « Clôturer en perte » (motif obligatoire). Puis « Écarts clôturés en perte » (repris dans l'export CSV).

### 6.3 « À remettre » (titre « À remettre au client ») — /admin/remises (AD, SA)

« Marquer remis » : « Montant remis » (la totalité en une fois), « Moyen » (« Espèces », « Wave », « Orange Money », « Autre » à préciser), « Remis par (nom de la personne) » obligatoire, « Enregistrer la remise » (code demandé). « Remises déjà faites ».

### 6.4 « Factures » (titre « Factures et avoirs ») — /admin/factures (AD, SA)

- « Numéro, commande ou client », « Du », « Au », « Type » ; « Rechercher » ; « Exporter en CSV » (période obligatoire, 366 jours au plus, nom du client seulement, code demandé).
- Totaux « Factures », « Avoirs », « Net » ; tableau avec « Télécharger ».
- Une facture est créée à la livraison ou au paiement ; elle ne se modifie pas, on la corrige par un avoir.

---

## 7. « Versements » (titre « Paiement en plusieurs fois ») — /admin/echeancier

Lecture : SC, AD, SA. Actions : AD, SA.

- « Retards à traiter » : lien et téléphone ; « Ouvrir la commande pour prolonger l'échéance ou annuler et rembourser (code TOTP demandé). » ; « Aucun retard. »
- « Remboursements à faire » : versé, frais retenus, à rendre, décidé par, motif ; « Référence du remboursement » → « Remboursement fait » (code) ; « Fait · référence X » ; « Aucun remboursement. »
- « Réglages » → « Enregistrer » (« Réglages enregistrés. ») :

| Réglage | Défaut |
|---|---|
| « Proposer « acompte puis solde à la livraison » » | décoché |
| « Proposer le paiement échelonné (2 à 4 fois) » | décoché |
| « Annoncer « payer après la livraison » (bientôt disponible, sans effet) » | décoché |
| « Acompte (% du total) » | 30 |
| « Acompte obligatoire dès (FCFA) » | 500 000 |
| « Échelonné dès (FCFA) » | 100 000 |
| « Versements au plus » | 4 |
| « Jours entre versements » | 15 |
| « Durée maximale (jours) » | 45 |
| « Jours de grâce » | 5 |
| « Rappel (jours avant) » | 2 |
| « Frais de dossier (FCFA) » | 0 |

- « Catégories admises » (cases) et « Produits exclus ».

**Carte « Versements » d'une commande** : « Total X · versé Y · reste Z » ; « Retard à traiter : appeler le client, puis prolonger ou annuler. » ; « Enregistrer le versement « X » » (« Moyen » : « Wave », « Orange Money », « Espèces », « Virement » ; « Référence de transaction », facultative en espèces) ; « Prolonger l'échéance » (« Nouvelle date », « Motif », « Prolonger ») ; « Annuler et rembourser » (« Motif », « Annuler la commande »). Code demandé pour les trois.

---

## 8. « Devis » — /admin/devis (SC, AD, SA)

- En tête : « n devis envoyés · n acceptés · taux d'acceptation · montant moyen · réponse en n h ».
- « Demandes » (filtre « Statut » : « Nouvelle », « Visite planifiée », « Devis envoyé », « Acceptée », « Refusée », « Expirée », « Close ») ; « Devis » (filtre « Tous ») ; « Nouveau devis sans demande ».
- « Réglages » (modification : AD, SA) : « Validité » 30 jours, « Acompte » 50 %, « Prix de la visite » (0 = gratuite), « Visite déduite du devis accepté », « Conditions » (défaut : « Acompte à la commande, solde à la fin des travaux. Délais indicatifs, confirmés à la réception de l'acompte. »), « Enregistrer les réglages ».

**Demande** (/admin/devis/demandes/{id}) : « Visite technique » (« Date », « Créneau », « Technicien » ou « À affecter plus tard », « Forcer un créneau complet ou fermé », « Planifier la visite » ; « Annuler la visite » ; paiement : « Espèces », « Wave », « Orange Money », « Virement », « Référence », « Enregistrer le paiement » — AD/SA, code). « Devis » : « Créer un devis », « Clore la demande », « (remplacé) ».

**Éditeur** (/admin/devis/nouveau, /{id}) : « Client », « Téléphone », « E-mail », « Zone », « Ville », « Quartier », « Adresse », « Objet » ; lignes (« Ajouter un produit, une prestation ou un supplément », « Ligne libre », « Frais », « Prix unitaire », « Quantité », « Retirer ») ; « Remise (FCFA) », « Acompte (%, vide : réglage) », « Validité (jours, vide : réglage) », « Durée de la pose (demi-journées) » (1 à 20), « Conditions (vide : réglage) ». Boutons « Enregistrer » ou « Créer une nouvelle version », « Envoyer au client », « PDF », « Dupliquer », « Lien du client : ». Messages « Devis enregistré. », « Nouvelle version créée : envoyez-la au client. », « Devis envoyé. », « Copie créée en brouillon. » Un devis accepté ou remplacé est figé.

**Commande issue d'un devis** : « Versements du devis » (« Total · versé · reste », « Acompte » / « Solde » / « Visite déduite », montant, moyen, référence, « Enregistrer le versement » — AD/SA, code) ; « À réserver : n × X (stock actuel n) », « Réserver le stock ».

---

## 9. Marketing et contenu (AD, SA)

### 9.1 « Codes promo » — /admin/codes-promo

« Nouveau code » : « Code » (3 à 40, figé après usage), « Type » (« Pourcentage », « Montant fixe (FCFA) », « Livraison offerte »), réduction, « Sous-total minimum », « Début », « Fin » (heure de Dakar), « Utilisations au total », « Utilisations par client », « Catégories ciblées » (aucune = tout le catalogue), « S'applique aussi aux packs », « Code actif ». Statistiques « Commandes », « Remises », « Chiffre d'affaires ». États « Actif », « Programmé », « Expiré », « Épuisé », « Désactivé ». « Supprimer » impossible si utilisé.

### 9.2 « Bannières » — /admin/bannieres

« Emplacement » : « Accueil — carrousel », « Accueil — bandeau promo », « En-tête de catégorie » (choisir la catégorie), « Tunnel de commande », « Pied de page ». Images ordinateur (1920 × 600) et mobile (800 × 1000), obligatoires ; « Texte alternatif » (obligatoire), « Titre » (120), « Sous-titre », « Texte du bouton » (40), « Lien », dates, « Position », « Bannière active ». Avertissements « À vérifier avant d'enregistrer » → « Enregistrer quand même » / « Modifier le texte ». Suppression avec confirmation.

### 9.3 « Pages » — /admin/pages

- « Pages légales à créer » : « Créer « titre » » (modèles en brouillon, « À FAIRE RELIRE PAR UN JURISTE » avant publication).
- « Nouvelle page » : « Titre », « Adresse », « Contenu » (éditeur HTML : « Titre », « Sous-titre », « Gras », « Italique », « Paragraphe », « Liste », « Citation », « Lien », « Image », « Voir l'aperçu nettoyé »), titre et description Google, « Page publiée », « Modèle à faire relire par un juriste » (mention « À relire »). « Publier quand même » / « Continuer à modifier » si avertissements. Changement d'adresse : 301. Suppression : l'adresse ne redirige plus.

### 9.4 « Articles » — /admin/articles

« Nouvel article » : « Titre », « Adresse » (/blog/…), « Extrait », « Image de couverture », « Contenu », « Catégorie liée », « Produits liés » (12 au plus), « Auteur affiché » (« La rédaction »), titre et description Google avec aperçu, « Article publié ». Suppression avec confirmation.

### 9.5 « Conversions » (titre « Conversions publicitaires ») — /admin/conversions

- « Lecture seule. Les envois échoués sont repris automatiquement. » Compteurs « En attente », « Envoyées », « Échouées », « Abandonnées » ; filtres « Statut », « Plateforme » (« Meta », « Google Ads ») ; détail (tentatives, identifiant d'événement, réponse).
- « Import dans Google Ads » : ventes payées à la livraison et livrées, et devis confirmés, venues d'une annonce Google avec accord publicitaire ; « Livrées du » / « au » → « Télécharger le fichier » (code demandé). Dans Google Ads : Objectifs, Conversions, Importations.
- Rien n'est envoyé sans configuration des accès Meta / Google sur le serveur et sans consentement du client.

---

## 10. « Paramètres » — /admin/parametres (AD, SA), titre « Paramètres du site »

En tête, encadré « Avant l'ouverture en production » : niveaux « Bloquant », « Recommandé », « À savoir » ; « Corriger : X », « Ouvrir les pages » ; « Rien de bloquant ni de recommandé : les réglages essentiels sont complets. » Enregistrement : « Paramètres enregistrés. » ; avertissements « À vérifier avant d'enregistrer » ; message si quelqu'un d'autre a modifié entre-temps.

| Section | Champs (défaut) | Effet |
|---|---|---|
| « Identité » | « Nom du site » (« Boutique », provisoire) ; « Logo » (PNG, JPEG, WebP, SVG), « Logo pour fond sombre », « Favicon » (carré ≥ 512 px), « Image de partage » (1200×630 conseillé, ≥ 600×315) ; « Remplacer » | en-tête, e-mails, partages |
| « Coordonnées » | « Téléphone », « WhatsApp », « E-mail de contact », « Adresse (affichée) », « Horaires (affichés) », Facebook, Instagram, TikTok, YouTube, X (Twitter), LinkedIn ; « Enregistrer les coordonnées » | pied de page, contact, boutons WhatsApp |
| « Boutique physique » | « La boutique reçoit des clients : la publier sur Google (données structurées « Store ») », « Rue », « Ville », « Région », « Code postal », « Latitude », « Longitude », « Horaires d'ouverture » (14 plages au plus), « Enregistrer la boutique » | Google ; sert de point de retrait |
| « Facturation et TVA » | « Raison sociale », « NINEA », « RCCM », « Adresse du siège social », régime « TVA non applicable » / « Assujetti à la TVA », taux (18), mention imprimée ; « Voir l'aperçu », « Enregistrer (code demandé) » | mentions figées sur chaque facture émise ; mentions manquantes = démarrage en production bloqué |
| « Politique de retour » | retours acceptés, « Délai » (7), frais « Gratuits » / « À la charge du client », retour en boutique, reprise par un livreur ; « Enregistrer la politique de retour » | pages et données Google |
| « Livraison (délai affiché) » | « Délai affiché sur la fiche produit » ; « Enregistrer le délai » | fiche produit |
| « Zones et tarifs » | « Nouvelle zone » : « Nom », villes et quartiers (un par ligne), « Frais de livraison », « Délai (jours) » (0–60), « Zone active », installation proposée, « Délai minimum (jours) » (2), « Installations par demi-journée » (10), « Supplément de déplacement (FCFA) » (une fois par visite) ; « Enregistrer la zone », « Fermer », « Supprimer » (impossible si des commandes l'utilisent ; confirmation) | tunnel de commande, créneaux |
| « Paiement à la livraison » | actif, « Montant maximal » (500 000), commandes non confirmées au plus (2 ; 1–20), annulation après (24 h ; 1–168), délai d'un paiement mobile (30 min ; 5–1440) ; « Enregistrer (code demandé) » | tunnel, annulations automatiques |
| « Promesses et confiance » | barre supérieure (120), bandeau (6 éléments au plus : pictogramme « Aucun », « Livraison », « Garantie », « Paiement », « Service après-vente », « Retour », « Boutique » ; titre 80 ; précision 160) ; « Enregistrer les promesses » | haut des pages |
| « Fiche produit » | bouton mis en avant « Ajouter au panier » / « Commander sur WhatsApp » ; quantité max (5 ; 1–99) ; « Avis réservés aux acheteurs (commande livrée) » (sans effet : aucun formulaire d'avis) ; seuil des « Meilleures ventes » (8) ; « Enregistrer la fiche produit » | fiche et listes |
| « Calculateur de puissance » | « À valider par un technicien. », coefficients, « Puissances proposées » (CV / BTU, « Retirer », « Ajouter une puissance »), « Article affiché sous le calculateur », « Enregistrer le calculateur », « Reprendre les valeurs par défaut » | page « quelle puissance » |
| « Interventions » | « Numéro marchand Wave », « Numéro marchand Orange Money », conservation des photos (24 mois ; 1–120) ; « Enregistrer (code demandé) » | écran technicien, purge des photos |
| « Messages de l'équipe » | « Message WhatsApp de confirmation » (défaut « Bonjour, ici [nom du site], nous vous contactons pour confirmer votre commande n° [numero]. ») ; destinataires de l'e-mail « nouvelle commande » (10 au plus) ; « Enregistrer les messages » | À confirmer, e-mails d'équipe |
| « Suivi publicitaire » | Google Tag Manager (GTM-…), GA4 (G-…), Google Ads (AW-…), libellé de conversion « achat », Pixel Meta, codes de vérification Google et Meta, nom de conversion hors ligne, devise envoyée « XOF » / « EUR » (1 € = 655,957), délai d'alerte (6 h ; 1–168) ; « Enregistrer le suivi » | suivi et campagnes ; les secrets (jetons d'API) sont des variables du serveur, pas des champs ici |

Les images du site se règlent dans « Identité », les bannières dans « Bannières », les images de catégorie dans « Catégories ».

---

## 11. « Équipe » — /admin/utilisateurs (SA, code demandé)

- « Inviter un membre » : « Adresse e-mail », « Prénom », « Nom », « Rôle » → « Envoyer l'invitation » (« Invitation envoyée (lien valable 48 h). »).
- Tableau « Compte », « Rôle », « État », « Actions » : « Actif » / « Désactivé », « invitation en attente », « double authentification à activer », « n codes de secours ».
- « Renvoyer » (« Invitation renvoyée. »), « Réinitialiser 2FA » (« Double authentification réinitialisée. »), « Désactiver » (« Compte désactivé. »), « Réactiver » (« Compte réactivé. »), changement de rôle (« Rôle modifié ; la personne devra se reconnecter. »).
- Désactiver, changer le rôle ou réinitialiser ferme les sessions de la personne.
- Interdits : changer son propre rôle, se désactiver, réinitialiser sa propre double authentification ; retirer le dernier super-administrateur (« C'est le dernier super-administrateur actif : l'application doit toujours en avoir un. »). Avertissement s'il n'y en a qu'un : en inviter un second.
- Le premier super-administrateur est créé par une commande sur le serveur.

## 12. « Journal » (titre « Journal des actions ») — /admin/journal (SA)

Filtres « Auteur (e-mail) », « Action (ex. AVOIR_EMIS) », « Filtrer ». Colonnes « Date », « Auteur » (rôle · adresse IP), « Action », « Objet », « Détail » (avant → après). « Précédent » / « Suivant ». Lecture seule. Conservation : 1 095 jours (non réglable).

## 13. « Mon compte » — /admin/mon-compte (toute l'équipe)

Nom, e-mail, « Rôle : ». « Double authentification : activée · n code(s) de secours restant(s). » « Régénérer les codes de secours » : mot de passe et code à 6 chiffres → « Générer 10 nouveaux codes » ; « Imprimer » ; « Je les ai imprimés ou notés en lieu sûr. » → « Confirmer » (« Nouveaux codes de secours confirmés. »). Les anciens codes restent tant que la confirmation n'est pas faite : À VÉRIFIER.

---

## 14. Tâches quotidiennes conseillées

(Proposition déduite des écrans ; aucune liste officielle dans le code.)

**Chaque matin**
1. Tableau de bord : traiter chaque compteur non nul (§1).
2. « À confirmer » : appeler les commandes, les plus proches de l'annulation automatique d'abord (24 h par défaut).
3. « Rendez-vous » › « À appeler » puis « À fixer ».
4. « Planning » : interventions à réaffecter, manque de techniciens, technicien sur chaque intervention du jour et du lendemain, « Commande à confirmer ».
5. « Versements » : « Retards à traiter », puis « Remboursements à faire ».
6. « Devis » : demandes « Nouvelle », devis qui expirent (une alerte e-mail signale ceux à relancer par téléphone).
7. « Après-vente » : demandes « Reçue » ; « Avis » à modérer.
8. Boîte e-mail d'alerte : sujets « [Alerte] … ».

**En fin de journée** : « Caisse techniciens » (espèces et paiements mobiles) ; « Écarts » et « À remettre ».

**Chaque semaine** : « Stock » (ruptures et stock faible), « Conversions », « Capacités » (jours fériés à venir).

---

## À VÉRIFIER

1. « Collections » : aucune page publique trouvée (ni route « /promo/… » ni API publique). Confirmer s'il s'agit d'une fonction inachevée.
2. Fiche commande vue par le gestionnaire de stock : le bloc « Installation » appelle une API réservée à SC/AD/SA ; affichage exact (bloc absent ou message d'erreur) à essayer.
3. L'API « Paiements à rembourser » accepte tous les rôles internes (avec code TOTP), alors que le menu et la page sont réservés à AD/SA.
4. « Régénérer les codes de secours » : moment exact où les anciens codes cessent de fonctionner.
5. Retour client d'une commande payée en plusieurs fois ou sur devis : circuit de remboursement à essayer.
6. « Annuler » n'est pas proposé sur une commande payée ou en préparation : procédure à suivre pour un client qui renonce (retour après livraison ?).
7. Compteur « E-mails envoyés aujourd'hui » : il suppose un quota configuré sur le serveur (absent par défaut).

## Fonctions pas encore actives ou dépendant d'un compte externe

- **Paiement mobile en ligne (PayDunya)** : nécessite un compte marchand et ses clés sur le serveur ; en démonstration, un simulateur.
- **Envoi réel des e-mails** : nécessite un service d'envoi configuré (par exemple Resend) et un domaine vérifié ; en développement, les e-mails sont capturés localement.
- **Messages WhatsApp / SMS automatiques : aucun prestataire branché.** Ils sont seulement notés dans les journaux du serveur. Les écrans qui disent « Le client sera prévenu par message » ne valent que s'il a donné une adresse e-mail.
- **Pixel Meta, API Conversions, Google Tag Manager, GA4, Google Ads** : rien tant que les identifiants ne sont pas saisis et les jetons posés sur le serveur.
- **Flux Google Merchant et Meta** : désactivés par défaut (réglage serveur).
- **Payer après la livraison** : annonce seulement, sans effet.
- **Dépôt d'avis par les clients** : absent.
- **Collections** : pas de page publique.
- **Démonstration et production** : en démonstration, données fictives et site non indexé ; la production exige HTTPS, les mentions légales remplies et les pages légales relues.
- **Pas encore dans `main`** (branche en cours d'une autre session) : alerte à 80 % des crédits Cloudinary, liste « à appeler » des messages importants non partis, alerte de quota précisée.
