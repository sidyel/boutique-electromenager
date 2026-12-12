# Inventaire « client » (source pour le guide d'utilisation)

Tiré du code de la branche `main` (commit 25f171f). Les textes entre « » sont recopiés de l'interface ; « X », « N », « n » remplacent une valeur variable. Devise : FCFA sans décimales.

« Paramètres » désigne le menu d'administration « Paramètres » (`/admin/parametres`), suivi du nom de la section.

---

## 1. Navigation

### 1.1 En-tête (toutes les pages)
- Barre supérieure : texte libre (Paramètres → « Promesses et confiance » → « Barre supérieure de l'en-tête » ; vide = aucune).
- Recherche : « Climatiseur, frigo, congélateur… ». Suggestions à partir de 2 caractères (100 au plus), groupes « Produits », « Catégories », « Marques » ; « Tous les résultats pour « x » » ; « Aucune suggestion. Essayez une marque ou un appareil : « LG », « congélateur ». ».
- « Compte », « Panier », « Ouvrir le menu des catégories ».
- Ordinateur : méga-menu (« Tout voir : X », « Marques », 8 au plus). Téléphone : tiroir avec « Tout voir », « Packs », « Mon compte », « Appeler le … », « WhatsApp … ».

### 1.2 Pied de page
« Catégories » ; « Packs » ; « Installation » ; « Questions fréquentes » ; « Informations » : « Livraison » (`/livraison`), « Retours et garantie » (`/retours-garantie`), « À propos » (`/a-propos`), « Contact » (`/contact`), « Conditions générales de vente » (`/cgv`), « Mentions légales » (`/mentions-legales`), « Politique de confidentialité » (`/confidentialite`) ; « Paiement » ; « Suivez-nous » ; « Gérer mes cookies » ; « © année nom · Sénégal · Prix en FCFA TTC » (« TTC » selon le réglage de TVA).

### 1.3 Bouton WhatsApp flottant
Présent sur la vitrine ; se cache quand on défile vers le bas ou qu'un champ est actif. Numéro : Paramètres → « Coordonnées » → « WhatsApp ».

### 1.4 Accueil (`/`)
- Bannières : carrousel (défilement toutes les 6 secondes, non réglable) et bannières promotion (« Se termine dans … », « Jusqu'au … »), boutons par défaut « Découvrir » / « Voir l’offre ». Réglage : menu « Bannières ».
- « Nos rayons » (« n produits »).
- « Quelle puissance de climatiseur pour votre pièce ? » / « Calculer en CV et en BTU » (si la catégorie `climatiseurs` existe).
- Bandeau de confiance (Paramètres → « Promesses et confiance », 6 éléments au plus).
- Sélections de 12 produits (non réglable) : « Meilleures ventes » si au moins 8 produits ont été vendus (Paramètres → « Fiche produit » → « Seuil des « Meilleures ventes » »), sinon « Sélection du moment » ; nouveautés = moins de 90 jours (non réglable).
- « Marques » (12 au plus).

---

## 2. Catalogue, recherche, filtres

### 2.1 Listes (`/categorie/:slug`, `/marque/:slug`, `/recherche`)
- Tri : « Recommandés », « Prix croissant », « Prix décroissant », « Nouveautés », « Les plus vendus », « Mieux notés » ; en recherche « Pertinence ».
- Filtres : « Catégorie », « Marque », « Prix (FCFA) » (« Min. », « Max. », « OK », tranches), « Disponibilité » → « En stock uniquement », « État » (neuf, reconditionné, occasion), caractéristiques propres à la catégorie ; « Voir plus (n) ».
- Téléphone : « Filtrer et trier » → « Trier par », « Tout effacer », « Voir n produit(s) » / « Aucun produit » / « Voir les produits », « Fermer sans appliquer ».
- Filtres actifs en pastilles (« En stock », « En promotion », « Tout effacer »).
- Sous-catégories en tête ; bloc « Packs ».
- Catégorie dont l'adresse contient `chambre` : « Chambre froide sur mesure : demandez un devis ». Catégorie climatiseurs : « Quelle puissance de climatiseur pour ma pièce ? ».
- Cartes produit : « En stock », « Stock limité », « Rupture de stock », « Sur devis », « Reconditionné », « Occasion », « n configurations », 4 caractéristiques au plus.

| Message | Signification |
|---|---|
| « Ces filtres ne sont pas valides. » / « Le lien est peut-être incomplet ou ancien. » + « Voir toute la liste » | Adresse de liste mal formée |
| « Aucun produit ne correspond à ces filtres. » + « Retirer « x » » | Filtres trop stricts |
| « Aucun produit disponible pour le moment. » / « De nouveaux arrivages sont prévus : revenez bientôt ou demandez-nous directement. » | Rayon vide |
| « Vous ne trouvez pas ce que vous cherchez ? » / « Nous pouvons souvent le commander pour vous. Envoyez-nous votre demande, nous vous répondons avec un prix et un délai. » / « Demandez-nous sur WhatsApp » | Bloc de contact |

### 2.2 Recherche (`/recherche`)
- « Résultats pour … » / « Aucun résultat pour … ».
- « Aucun résultat exact. Voici les produits les plus proches, avec une orthographe approchée. »
- « Saisissez entre 2 et 100 caractères pour lancer la recherche. » ; « Utilisez la barre de recherche en haut de la page : un modèle, une marque, une référence… »
- « Vérifiez l'orthographe, essayez un terme plus général (« climatiseur », « congélateur coffre ») ou parcourez nos rayons. » ; « Ces produits pourraient vous intéresser ».

### 2.3 Comparaison de produits
**N'existe pas.**

---

## 3. Fiche produit (`/produit/:slug`)
1. Galerie : glisser, « Afficher en plein écran », zoom ; « Touchez l'image pour l'agrandir, faites-la glisser pour la parcourir. » ; vidéo « Lire la vidéo » (YouTube chargé seulement au clic).
2. « Réf. <SKU> » ; choix des variantes. Variante épuisée : « Rupture ». Combinaison absente : « X n'existe pas avec Y : voici la version la plus proche (Z). »
3. Prix « TTC » ; « En stock » / « Stock limité » / « Rupture de stock » (le seuil « Stock limité » est le seuil d'alerte de la variante).
4. Délai de livraison affiché (Paramètres → « Livraison (délai affiché) »).
5. « Livraison partout au Sénégal : voir les zones et tarifs » → fenêtre « Livraison au Sénégal » : « Zone », « Tarif », « Délai » ; « Délais indicatifs en jours ouvrés, à partir de la confirmation de la commande. » ; « Les zones de livraison seront bientôt publiées : contactez-nous pour connaître le tarif. » ; « Impossible de charger les zones de livraison. Réessayez dans un instant. »
6. Installation : case « Ajouter l'installation (+ prix) » ; ou, si obligatoire, « Installation par nos techniciens incluse (+ prix) » (case non décochable) avec « Pour ce produit, l'installation par nos techniciens est obligatoire. » ; « Inclus : … » ; « Garantie d'installation : n mois. » (12 par défaut, réglée sur la prestation, menu « Installation »).
7. Boutons « Ajouter au panier » et « Commander sur WhatsApp » (« Demander la disponibilité sur WhatsApp » si épuisé). Le bouton mis en avant se règle : Paramètres → « Fiche produit » → « Bouton d'achat mis en avant ». « Ce produit est en rupture de stock : l'ajout au panier est indisponible pour le moment. » ; « Une question ? Appelez le … ». Téléphone : barre fixe « Ajouter » / « Commander » / « Rupture de stock ».
8. Produit **sur devis** : « Vendu sur devis », « Les dimensions, la pose et les accessoires dépendent de votre local : nous établissons le prix après étude. », « Demander un devis », « Nous écrire sur WhatsApp ».
9. Sections : « Caractéristiques techniques » (repliée au-delà de 10 lignes : « Voir toutes les caractéristiques » / « Réduire ») ; « Garantie et références » (« Garantie n mois », « Référence boutique », « Référence fabricant », « Code EAN ») ; « Description » ; « Avis clients » ; « Produits similaires » ; « Récemment consultés » (8 au plus).
10. Avis : « n avis client(s) », « Achat vérifié », « Réponse de la boutique », « Voir plus d’avis (n) », « Impossible de charger les avis suivants. Réessayez. », « Aucun avis pour le moment. Les clients qui ont reçu ce produit pourront bientôt donner leur avis. » — **Aucun formulaire ne permet aujourd'hui à un client de déposer un avis** (voir fin de fichier).

Produit ou catégorie retiré : « Plus disponible » / « Ce produit n'est plus vendu » / « Cette catégorie n'existe plus » / « « x » a été retiré définitivement de notre catalogue. » / « Voir le rayon X » / « Revenir à l'accueil » / « Produits similaires disponibles ».
Page introuvable : « Erreur 404 », « Cette page n'existe pas ou a été déplacée », « Le produit a peut-être été retiré du catalogue, ou l'adresse contient une faute de frappe. », « Revenir à l'accueil ».

---

## 4. Calculateur de puissance (`/quelle-puissance-climatiseur`)
Titre « Quelle puissance de climatiseur pour ma pièce ? », « Indiquez votre pièce : la puissance conseillée s’affiche aussitôt, en CV et en BTU. »

Champs : « Surface (m²) » (4 à 500) ; « Hauteur du plafond (m) » (2 à 8, 2,7 par défaut) ; « Ensoleillement » (« Peu de soleil » / « Soleil moyen » (défaut) / « Plein soleil ») ; « Usage de la pièce » (« Chambre » (défaut), « Salon », « Bureau », « Commerce ou restaurant ») ; « Personnes présentes en général » (2) ; « Pièce sous la toiture ou au dernier étage (dalle en béton ou tôles) ».

Résultat : « Puissance conseillée », « n CV », « n BTU », « Votre pièce demande environ n BTU par heure. », « Voir les climatiseurs n CV » ; au-delà : « … plus qu’un seul appareil courant. » / « Il faut plusieurs appareils ou une étude : contactez-nous. » ; « Estimation indicative : un technicien confirme la puissance avant la pose. » ; erreur « Saisissez la surface de la pièce (de 4 à 500 m²). ». Article conseil affiché dessous.

Coefficients (Paramètres → « Calculateur de puissance », valeurs par défaut) : 200 BTU/m³ ; soleil ×0,90 / ×1,00 / ×1,15 ; chambre ×1,00, salon et bureau ×1,10, commerce ×1,20 ; toiture ×1,25 ; 2 personnes comprises puis 600 BTU par personne ; tolérance 5 % ; puissances 1 CV = 9 000, 1,5 = 12 000, 2 = 18 000, 2,5 = 24 000, 3 = 30 000, 4 = 36 000, 5 = 48 000, 6 = 60 000 BTU.

---

## 5. Packs (`/packs`, `/pack/:slug`)
- « Packs électroménager et climatisation », « Plusieurs appareils, et souvent leur installation par nos techniciens, à un prix fixe. »
- Vide : « Aucun pack n'est proposé pour le moment. Voir tous les produits ».
- Page pack : « Réf. », « Vous économisez X (Y en achetant séparément) », « En stock » / « Rupture de stock », « Installation par nos techniciens comprise, dans les zones couvertes. La date se choisit à la commande. », « Ajouter au panier », « Une question ? WhatsApp », « Ce que contient le pack », « Comprend : … », « Description ».

---

## 6. Panier (`/panier` et panneau latéral)
1. « Mon panier ». Vide : « Votre panier est vide. » / « Parcourez nos rayons : climatiseurs, réfrigérateurs, cuisson, lavage… » / « Voir les produits » / « Continuer mes achats ».
2. Lignes : quantité, « Retirer » ; installation « Installation incluse » ou « Ajouter l'installation (prix × n) », « Garantie d'installation n mois » ; pack « Installation comprise ».
3. « Code promo » (champ « Votre code », 40 caractères au plus) → « Appliquer » / « Retirer ».
4. « Estimer la livraison » → « Choisir une zone » ; « Le quartier et l'adresse exacte seront demandés à la commande. »
5. Récapitulatif : « Sous-total (n articles) », « Remise CODE », « Installation par nos techniciens », « Déplacement du technicien » (supplément de la zone, une seule fois), « Livraison » (« Offerte » / « Selon la zone »), « Total » ou « Total hors livraison ».
6. « Commander ».

Règles chiffrées :
| Règle | Défaut | Réglage |
|---|---|---|
| Quantité maximale par ligne | 5 | Paramètres → « Fiche produit » → « Quantité maximale par ligne de panier » ; une variante peut avoir sa limite |
| Conservation du panier sans compte | 30 jours | non réglable |
| Essais de code promo | 30 par 10 minutes et par connexion | non réglable |

| Message | Signification |
|---|---|
| « Plus que quelques exemplaires » | Stock faible |
| « Le prix de cet article est passé de X à Y. » / « Le prix de ce pack est passé de… » | Prix modifié depuis l'ajout |
| « Cet article n'est plus disponible : retirez-le pour commander. » / « Ce pack n'est plus disponible : retirez-le pour commander. » | Produit masqué, retiré ou épuisé |
| « Vous pouvez en commander n au plus. » + « Passer à n » | Stock ou limite dépassé |
| « Le stock ne suffit pas avec les autres articles du panier : diminuez une quantité. » | Même article dans un pack et seul |
| « Corrigez les articles signalés pour pouvoir commander. » | Bloque « Commander » |
| « Le prix d'au moins un article a changé depuis que vous l'avez ajouté. Vérifiez le panier avant de commander. » + « J'accepte les nouveaux prix » | Accord demandé |
| « L'installation n'est pas encore proposée dans cette zone. Retirez l'installation (ou le pack qui la comprend) pour commander, ou contactez-nous pour organiser la pose. » + « Nous écrire sur WhatsApp » | Zone sans installation |
| « Impossible de charger le panier. Vérifiez votre connexion et réessayez. » / « Impossible de mettre à jour le panier. … » | Réseau |
| « Trop d’essais en peu de temps. Patientez quelques minutes. » | Limite de débit |

À la connexion, le panier sans compte est fusionné avec celui du compte : « « x » n'est plus disponible : il n'a pas été ajouté à votre panier. » ; « Quantité de « x » ramenée à n. » ; « « x » est limité à n par commande. »

---

## 7. Tunnel de commande (`/commande`) — titre « Commander », 4 étapes
Aucun compte n'est obligatoire. Le brouillon est gardé dans l'onglet ; un double envoi ne crée pas deux commandes.

### Étape 1 « Coordonnées »
« Nom complet » ; « Téléphone » (+221, exemple « 77 123 45 67 », « Nous vous appelons pour confirmer la livraison. ») ; « Adresse e-mail (facultatif) » (« Recommandé : … ») ; « Continuer ».
Erreurs : « Indiquez votre nom. » ; « Indiquez un numéro sénégalais valide, par exemple 77 123 45 67. » ; « Cette adresse e-mail n’est pas valide. »
**Sans adresse e-mail, le client ne reçoit aucun e-mail** (ni suivi, ni facture).

### Étape 2 « Livraison »
- « Livraison à domicile » (« Dakar et environs, selon la zone ») ou « Retrait en boutique » (« Gratuit · adresse » ; « Vous retirez votre commande à : … Nous vous appelons quand elle est prête. »). Le retrait n'existe que si la boutique physique est publiée (Paramètres → « Boutique physique »).
- « Zone de livraison » (« Choisir ma zone ») ; « Délai indicatif : n jours ouvrés. »
- « Ville » (Dakar par défaut), « Quartier », « Adresse », « Point de repère » (« Le livreur vous appelle : un repère connu l’aide à vous trouver. »), « Autre numéro pour la livraison (facultatif) ».
- « Date d’installation » (si installation) : créneaux ou « Je choisirai plus tard » (« Un lien vous permettra de choisir la date, ou nous la fixerons au téléphone. »).

Erreurs : « Choisissez votre zone de livraison. » ; « Indiquez la ville. » ; « Indiquez le quartier. » ; « Indiquez l’adresse, ou un point de repère connu (mosquée, boutique, école…). » ; « Numéro invalide : laissez vide pour utiliser le vôtre. » ; « L’installation se fait chez vous : choisissez la livraison à domicile, ou retirez l’installation de votre panier. » ; « L’installation n’est pas encore proposée dans cette zone : retirez-la de votre panier, ou contactez-nous. » (+ « Revoir mon panier ») ; « Ce créneau vient d’être pris : choisissez-en un autre. »

### Étape 3 « Paiement » — un seul mode à choisir

| Mode affiché | Conditions | Ce que dit l'écran |
|---|---|---|
| « Mobile money » (« Wave · Orange Money · Free Money ») | Seulement si PayDunya est configuré | « … Le paiement doit être fait dans les n minutes qui suivent la commande, sinon elle est annulée. » |
| « Payer à la livraison » / « Payer au retrait » (« Espèces ou mobile money ») | Activé, et total ≤ plafond | « Nous vous appelons pour confirmer la commande, qui est annulée si nous ne vous joignons pas sous 24 h. » ; au-delà du plafond : « Disponible jusqu’à X. Pour ce montant, payez en ligne. » |
| « Payer en plusieurs fois » → « Acompte puis solde à la livraison » ou « En n fois » | Activé, montant au-dessus du seuil, tous les articles admis | « Total X. » ; « Aucun frais supplémentaire. » ou « En cas d’annulation, X de frais de dossier sont retenus sur les sommes à vous rendre. » ; « Nous livrons dès que tous les versements sont reçus. » ; paiement manuel : « Premier versement par Wave ou Orange Money au N, avec votre numéro de commande en référence : la commande est confirmée dès que nous le recevons (elle est annulée sans versement sous 24 h). » ; avec PayDunya : « Le premier versement se paie en ligne, tout de suite. » |
| « Payer après la livraison (crédit) » | Affiché seulement si annoncé | « Bientôt disponible, avec un partenaire de financement. » — **inactif** |

- Rien de proposé : « Aucun mode de paiement n’est disponible pour le moment. Contactez-nous sur WhatsApp ou par téléphone pour commander. »
- « Choisissez un mode de paiement. »
- La carte bancaire n'est pas proposée.

Règles chiffrées :
| Règle | Défaut | Réglage |
|---|---|---|
| Paiement à la livraison proposé | oui | Paramètres → « Paiement à la livraison » |
| Plafond du paiement à la livraison | 500 000 FCFA | même section |
| Commandes non confirmées au plus par numéro | 2 | même section |
| Annulation sans confirmation | 24 h | même section |
| Délai d'un paiement mobile | 30 min | même section |
| « Acompte puis solde » / paiement échelonné / annonce du crédit | **désactivés** | menu « Versements » → « Réglages » |
| Acompte | 30 % | idem |
| Acompte obligatoire dès (paiement à la livraison remplacé) | 500 000 FCFA | idem |
| Échelonné dès | 100 000 FCFA | idem |
| Versements au plus | 4 (2 à 4) | idem |
| Jours entre versements / durée maximale | 15 / 45 jours | idem |
| Jours de grâce / rappel avant échéance | 5 / 2 jours | idem |
| Frais de dossier | 0 FCFA | idem |
| Catégories et produits admis | tout | menu « Versements » → « Catégories admises » |

Autres blocages : un numéro peut être bloqué par la boutique (« Le paiement à la livraison n'est pas disponible pour cette commande. Vous pouvez payer par mobile money, ou nous contacter pour trouver une solution. ») ; « Vous avez déjà n commande(s) à la livraison en attente de confirmation : notre équipe vous appelle. Vous pouvez payer en ligne cette nouvelle commande. »

### Codes promo (saisis au panier)
Types : pourcentage, montant fixe, livraison offerte.
| Message | Signification |
|---|---|
| « Ce code promo n'existe pas. » | Code inconnu |
| « Ce code promo n'est pas encore valable. » / « Ce code promo a expiré. » | Hors période |
| « Ce code promo a atteint son nombre maximal d'utilisations. » | Épuisé |
| « Vous avez déjà utilisé ce code promo. » | Limite par client |
| « Ce code s'applique à partir de X d'achat. » | Montant minimum |
| « Ce code ne s'applique pas aux packs. » / « Ce code ne s'applique à aucun article de votre panier. » | Ciblage |

### Étape 4 « Récapitulatif »
« Vérifiez votre commande, puis confirmez-la. » (ou « … passez au paiement. ») ; « Votre commande (n articles) » ; « Modifier le panier » ; bouton « Confirmer la commande », « Payer le premier versement » ou « Payer maintenant » ; « Envoi en cours, ne fermez pas la page… ».

| Message | Signification |
|---|---|
| « Votre panier doit être vérifié avant de commander. » / « Un article n’est plus disponible, ou son prix a changé. » | Retourner au panier |
| « Le total de votre commande a changé : il est maintenant de X FCFA. Vérifiez-le avant de payer. » | Tarif modifié entre-temps |
| « Le paiement en ligne n'est pas disponible pour le moment : choisissez le paiement à la livraison ou contactez-nous. » / « Le paiement en ligne est momentanément indisponible. Réessayez dans quelques instants ou payez à la livraison. » | PayDunya |
| « La connexion a été interrompue. Votre commande n’a pas été perdue ni doublée : appuyez à nouveau sur le bouton. » | Réseau |
| « Trop de tentatives en peu de temps. Patientez quelques minutes avant de réessayer. » | Limites : 60 commandes par heure et par connexion, 8 par numéro (non réglables) |
| « Une erreur est survenue de notre côté. Réessayez dans un instant. » | Panne |
| « Impossible de charger votre commande. » | Panne |

### Retour de paiement en ligne (`/commande/retour/:jeton`)
« Paiement reçu, merci ! » / « Nous préparons votre commande. » ; « Votre paiement va être remboursé. » (articles épuisés ou paiement en double) ; « Le paiement n’a pas abouti. » / « Rien n’a été débité. … » ; « Nous vérifions votre paiement… » (jusqu'à environ 90 secondes) ; « Paiement annulé. » / « Paiement pas encore confirmé. » ; « Le paiement doit être fait avant HH:mm… » (s'il arrive après, la commande est réactivée si le stock le permet, sinon remboursement) ; « Suivre ma commande » ; « Lien de retour introuvable ».

---

## 8. Après la commande

### 8.1 Page de suivi (`/suivi/:jeton`)
Accessible par le lien reçu ou affiché à la commande ; « Gardez ce lien » / « Copier le lien » / « Lien copié ✓ ».

Statuts affichés : « En attente de paiement », « À confirmer par téléphone » (devis : « Acompte attendu »), « Commande confirmée », « Paiement reçu », « En préparation », « Expédiée », « Livrée », « Annulée », « Remboursée ». Étapes de progression : « Appel de confirmation », « Acompte », « Premier versement », « En cours de livraison » / « Prête à retirer », « Livrée » / « Retirée ».

Messages selon la situation :
- « Merci X, votre commande est enregistrée. »
- « Paiement en attente. » / « Le paiement n’a pas pu démarrer. » / « Paiement annulé. » + « Reprendre le paiement » ; « Votre commande est réservée jusqu’à HH:mm. Passé ce délai, elle est annulée et les articles sont remis en vente. » ; « Paiement non reçu. »
- « Nous allons vous appeler pour confirmer votre commande. » / « Merci de décrocher : sans confirmation avant le …, la commande est annulée. »
- « Devis accepté : nous attendons votre acompte. » ; « Acompte reçu. Le solde se règle à la fin des travaux. »
- « Cette commande est annulée. » « Les articles ont été remis en vente… » ; « Cette commande a été remboursée. »

Sections : « Articles » ; « Documents » (« Facture N (PDF) », « Facture complémentaire N (PDF) », « Avoir N (PDF) ») ; « Livraison et contact » (« Mode », « Livraison prévue » avec « (date estimée) », « Adresse » masquée en partie, « Téléphone », « Paiement ») ; « Une question sur votre commande ? Écrivez-nous sur WhatsApp en rappelant le numéro N. »
Erreurs : « Lien de suivi introuvable » ; « Impossible de charger la commande » + « Réessayer ».

### 8.2 Factures, avoirs, reçus
- Facture émise à la livraison (ou au paiement en ligne — **À VÉRIFIER**), envoyée par e-mail et téléchargeable sur la page de suivi et dans le compte.
- Facture complémentaire : suppléments posés sur place. Avoir : annulation ou retour après facture.
- Reçu de versement (PDF) : un par versement, numéroté ; « Ce reçu atteste d'un versement. Il n'est pas une facture… ».

### 8.3 Mes versements (bloc sur le suivi et page `/mes-versements/:jeton`)
« Vos versements », « Payé X sur Y · reste Z » ; lignes « Reçu le jj/mm/aaaa · moyen », « Réglé sur place », « En retard · date », « à la livraison », « aujourd’hui » ; « Reçu N ».
- « Comment payer : envoyez le montant … Wave au … ou Orange Money au … en indiquant la référence N. » + « Nous enregistrons votre versement dès que nous le recevons (en général dans la journée) : vous recevez alors votre reçu. »
- Avec PayDunya : « Payer le prochain versement · X ».
- « Un versement est en retard : notre équipe va vous appeler. Vous pouvez aussi nous contacter pour convenir d’une nouvelle date. »
- « Ce lien n’est plus valable. Contactez-nous avec votre numéro de commande. »

Retard : après les jours de grâce, commande **sans aucun versement** annulée automatiquement ; avec versement, l'équipe appelle puis prolonge, ou annule et rembourse (moins les frais de dossier).

### 8.4 Rendez-vous d'installation (suivi et `/rendez-vous/:jeton`)
- Bloc « Installation » : « Prévoyez une prise électrique près de l’appareil et un accès dégagé au mur. », « Choisissez la date de passage de nos techniciens. »
- Créneaux « Matin · 8 h – 13 h », « Après-midi · 14 h – 18 h » ; poses longues « Journée · 8 h – 18 h », « Journée entière », « n jours » ; « Complet » ; « Voir d’autres dates » ; « Confirmer : … » ; « Changer de date » / « Garder cette date » ; « Annuler le rendez-vous » → « Oui, annuler le rendez-vous ».
- « Vous pouvez encore le modifier n fois en ligne, jusqu’à 24 h avant. »

| Règle | Valeur | Réglage |
|---|---|---|
| Au plus tôt | 48 h après la commande, et après la livraison (délai minimum de la zone) | délai de zone : Paramètres → « Zones et tarifs » ; 48 h non réglable |
| Dates proposées | 30 jours | non réglable |
| Modifications en ligne | 2 | non réglable |
| Dernière modification | 24 h avant | non réglable |
| Jours fermés et capacité | selon la zone | menu « Capacités » |

Messages : « Aucune date n’est proposée en ligne pour le moment : nous fixerons le rendez-vous avec vous par téléphone. » ; « Vous pourrez choisir votre date dès réception de l'acompte. » ; « À moins de 24 heures du rendez-vous, appelez-nous pour le modifier. » ; « Ce rendez-vous a déjà été modifié deux fois : contactez notre service client. » ; « Ce créneau est complet : choisissez-en un autre. » ; « Nous n'intervenons pas ce jour-là : choisissez une autre date. » ; « Ce créneau n'est pas proposé (au plus tôt 48 heures après la commande, et pas avant la livraison). » ; « L'installation est déjà faite : ce rendez-vous ne change plus. » ; « Cette commande ne permet plus de prendre rendez-vous. » ; « La demande n’a pas abouti. Vérifiez votre connexion et réessayez. » ; « Ce lien ne permet plus de prendre rendez-vous. Contactez-nous avec votre numéro de commande. » Aide : « Appeler le … » / « Écrire sur WhatsApp ».

Le jour venu : e-mail « Votre technicien est en route », puis « Récapitulatif de votre installation ». Le client saisit son nom et coche l'attestation sur le téléphone du technicien.

### 8.5 Annuler une commande
**Il n'existe aucun bouton d'annulation côté client.** Le client appelle ou écrit ; l'équipe annule. Annulations automatiques : paiement mobile non réglé, commande à la livraison non confirmée, premier versement non reçu (24 h).

---

## 9. Demande de devis et devis

### 9.1 Demande (`/demande-de-devis`)
1. « Demander un devis », « Chambre froide, climatisation d’un local, équipement professionnel : décrivez le projet, nous vous rappelons. » ; « La visite technique sur place est gratuite. » ou « Visite technique sur place : X, déduits du devis si vous l’acceptez. »
2. « Votre projet » : type (« Chambre froide », « Climatisation d’un local », « Équipement professionnel », « Autre projet ») ; « Longueur », « Largeur », « Hauteur » (m) ; « Ou le volume, si vous le connaissez » (m³) ; chambre froide : « Température voulue » (« Je ne sais pas », « Positive (conservation au frais) », « Négative (congélation) »), « Température précise », « Produits à stocker » ; « Pour quand ? » (« Pas de date précise », « Dès que possible », « Dans le mois », « Dans les 3 mois ») ; « Précisions » ; « Photos du local (6 au plus) » (« Elles restent privées : seule notre équipe les voit. »).
3. « Lieu » : « Zone », « Quartier », « Adresse ou point de repère ».
4. « Vos coordonnées » : « Nom », « Téléphone », « E-mail (pour recevoir le devis) ».
5. « Envoyer ma demande ».

Erreurs : « Choisissez votre zone. » ; « Indiquez un numéro de téléphone. » ; « Six photos au maximum. » ; « La photo n'est pas arrivée : renvoyez-la. »
Succès : « Demande envoyée », « Référence X. Nous vous appelons pour préciser votre projet. », « n photo(s) n’ont pas pu être envoyées : … ».

### 9.2 Devis (`/mon-devis/:jeton`)
- « Devis N », « Pour X, valable jusqu’au … », lignes, « Remise », « Total », « Acompte à la commande (p %) », « Solde », « Télécharger le PDF ».
- « Accepter ce devis » : « Votre nom », case « J’accepte ce devis et ses conditions », « Accepter le devis » (erreur « Cochez la case pour accepter le devis. »). Résultat : « Devis accepté par X. Votre commande N est enregistrée : nous vous contactons pour l’acompte. »
- « Refuser ce devis » → « Motif (facultatif) » → « Confirmer le refus » → « Vous avez refusé ce devis. Merci de nous l’avoir dit. »
- Versions : « Ce devis a été remplacé par une version plus récente : consultez le dernier e-mail reçu. » ; « Ce devis a expiré. Contactez-nous pour en recevoir un nouveau. » ; « Ce devis ne peut plus recevoir de réponse. » ; « Ce lien ne correspond à aucun devis. »
- Statuts : « Brouillon », « Envoyé », « Accepté », « Refusé », « Expiré ».

| Règle | Défaut | Réglage |
|---|---|---|
| Validité | 30 jours | menu « Devis » → « Réglages » |
| Acompte | 50 % | idem (modifiable par devis) |
| Visite technique | 0 FCFA (gratuite), déductible | idem |

L'acompte d'un devis se paie hors ligne (espèces, virement, Wave, Orange Money) et est saisi par l'équipe.

---

## 10. Après-vente (`/compte/sav`) — compte obligatoire, commande livrée
1. « Après-vente », « Un problème avec un appareil acheté chez nous ? Indiquez-le ici : vous voyez tout de suite si c’est couvert par la garantie ou payant, avant d’envoyer. », « Nouvelle demande » ; « Aucune demande pour le moment. »
2. « Commande » ; « Ce qui ne va pas » : « L’appareil ne fonctionne pas bien », « Un problème avec l’installation », « Je veux un entretien » ; « Appareil concerné ».
3. Verdict avant envoi : « Couvert par la garantie » ou « Intervention payante », avec l'un des messages :
   - « Couvert par la garantie du fabricant jusqu'au … : l'intervention est gratuite. »
   - « La garantie du fabricant (n mois) s'est terminée le … : l'intervention est payante. »
   - « Cet appareil n'a pas de garantie du fabricant : l'intervention est payante. »
   - « Couvert par la garantie d'installation jusqu'au … » / garantie d'installation terminée / « Nous n'avons pas fait d'installation sur cette commande : l'intervention est payante. »
   - « Un entretien n'est pas couvert par la garantie : il est payant. »
   - Puis le prix du déplacement (supplément de la zone) ou « Le prix du déplacement vous est communiqué par téléphone avant de planifier. »
4. « Décrivez le problème » (10 à 4 000 caractères), « Photos (facultatif, 10 au plus) », « Envoyer la demande ».
5. Suivi : « Reçue », « Intervention planifiée », « En cours », « Nous attendons votre retour », « Résolue », « Refusée » ; « Un technicien passera le …, le matin / l’après-midi. » ; « Intervention payante : déplacement X, réglé au technicien sur place. » ; « Couverte par la garantie jusqu’au … : intervention gratuite. » ; « Demande refusée. Motif : … » ; « Votre description » ; « Messages » (le client ne peut pas répondre dans le site).

Erreurs : « Le service après-vente s'ouvre une fois la commande livrée. Avant, contactez-nous par téléphone ou WhatsApp. » ; « Cet appareil n'appartient pas à la commande. » ; « Une photo n'est pas arrivée : renvoyez-la avant d'envoyer la demande. »
Durées de garantie : fabricant sur la fiche produit (mois) ; installation sur la prestation (12 mois par défaut).
Retours de marchandise : pas de formulaire ; contacter la boutique. Politique affichée : 7 jours, gratuit, en boutique (défaut) — Paramètres → « Politique de retour ».

---

## 11. Compte client

### 11.1 Créer, se connecter
- `/inscription` : « Prénom », « Nom », e-mail, « Téléphone (facultatif) », « Mot de passe » (10 caractères au moins), accord marketing, « Créer mon compte ». « Un e-mail de confirmation vient d’être envoyé. … » (lien 24 h). Réponse identique si le compte existe déjà (le titulaire reçoit un e-mail).
- `/connexion` : « Connexion », « Se connecter », « Mot de passe oublié ? », « Créer un compte ». « E-mail ou mot de passe incorrect. » Après 5 échecs : connexion bloquée 15 minutes et e-mail avec lien de déblocage (1 h). Session 30 jours.
- `/mot-de-passe-oublie` : « Si un compte existe pour cette adresse, un e-mail avec un lien de réinitialisation vient d’être envoyé. Le lien est valable une heure. »
- `/compte/nouveau-mot-de-passe` : « Votre mot de passe est modifié. Pour votre sécurité, vous avez été déconnecté de tous vos appareils. » ou « Ce lien n’est plus valide : il a expiré ou a déjà servi. »
- Autres pages de liens : `/compte/verifier-email`, `/compte/deverrouiller`, `/compte/confirmer-email`, `/compte/signaler-changement` (valable 7 jours).
- Les commandes passées sans compte avec la même adresse vérifiée sont rattachées.

### 11.2 Espace « Mon compte » (`/compte`)
Menu : « Aperçu », « Commandes », « Après-vente », « Avis », « Profil », « Adresses », « Sécurité ».
- « Aperçu » : « Bonjour X », alerte e-mail non vérifié, « Adresse de livraison par défaut », « Gérer mes adresses », « Dernière commande », « Voir toutes mes commandes », « Se déconnecter ».
- « Mes commandes » : « Les commandes passées sans compte avec votre adresse e-mail vérifiée s’affichent aussi ici. », « Voir les commandes plus anciennes » ; détail avec « Historique », documents, « ← Mes commandes » ; « Commande introuvable ».
- « Mes avis » : « En cours de modération », « Publié », « Non publié ».
- « Adresses » : « Jusqu’à 10 adresses… », « Ajouter une adresse », « Modifier », « Définir par défaut », « Supprimer » / « Confirmer la suppression », « Enregistrer l’adresse ».
- « Profil » : « Offres par e-mail » → « Ne plus recevoir les offres » / « Recevoir les offres » ; « Profil enregistré. »
- « Sécurité » : « Changer de mot de passe » (10 caractères au moins, 72 octets au plus ; « Pas besoin de majuscule ni de chiffre : … ») ; « Changer d’adresse e-mail » → « Envoyer le lien de confirmation » (l'ancienne adresse reçoit une alerte) ; « Télécharger mes données » (fichier `mes-donnees-boutique.json`, mot de passe demandé) ; « Supprimer mon compte » (taper « SUPPRIMER », mot de passe, « Supprimer définitivement mon compte »).
- Suppression refusée : « Votre compte ne peut pas être supprimé tant que ce n'est pas terminé pour : … Chaque commande doit être livrée, annulée ou remboursée, sans paiement à rembourser ni demande après-vente ouverte. Une question ? Contactez-nous. » Puis page « Votre compte est supprimé ». Les factures sont conservées (obligation comptable).

---

## 12. Cookies et consentement
Bandeau « Vos cookies » : « Avec votre accord : audience et publicités. » ; « Tout refuser », « Tout accepter », « Personnaliser », « En savoir plus ».
Détail : « Nécessaires » (« Panier, connexion, sécurité. Toujours actifs. »), « Mesure d'audience » (« Pages vues et parcours, pour améliorer le site (Google Analytics). »), « Publicité » (« Mesurer les ventes dues à nos annonces Google et Meta (Facebook, Instagram). ») ; « Politique de confidentialité », « Retour », « Enregistrer mon choix ».
Choix gardé 183 jours (non réglable) ; modifiable par « Gérer mes cookies ».

---

## 13. Pages d'information
- `/faq` : groupes « Garantie », « Livraison et délais », « Installation », « Paiement », « Devis ».
- `/installation` : « Installation par nos techniciens », « À partir de X », « Installation à Zone », « L’installation n’est pas encore proposée en ligne. Demander un devis ».
- `/installation/:service/:zone` : « Ce que comprend le service », « Intervention à X », « Durée prévue : une demi-journée / une journée entière », « Questions fréquentes », « Choisir mon appareil et ajouter l’installation », « Poser une question sur WhatsApp », autres zones et services.
- `/blog/:slug` : articles (« Pour aller plus loin »).
- `/cgv`, `/mentions-legales`, `/confidentialite`, `/livraison`, `/retours-garantie`, `/a-propos`, `/contact` : contenus saisis dans le menu « Pages ». Les modèles de départ portent un bandeau « À FAIRE RELIRE PAR UN JURISTE ».
- Contact : téléphone, WhatsApp, e-mail, adresse, horaires, réseaux (Paramètres → « Coordonnées »).
- `/compte-supprime`, `/guide-style` (page technique, non destinée aux clients).

---

## À VÉRIFIER
1. Moment exact d'émission de la facture pour une commande payée en ligne (au paiement ou à la livraison).
2. Le retrait en boutique : condition exacte d'affichage (boutique physique « publiée » supposée).
3. « Acompte obligatoire dès » : effet exact sur la liste des modes affichés au-dessus du seuil.
4. Texte complet des messages coupés par « … » (voir `frontend/src/app/fonctionnalites/`).
5. Contenu réel des pages légales et de la FAQ (données en base ; en démonstration ce sont des exemples).
6. Unité réelle du « Délai minimum » d'installation (jours calendaires supposés).

## Fonctions pas encore actives ou dépendant d'un compte externe
- **Paiement en ligne (mobile money)** : dépend d'un compte PayDunya (clés serveur) ; mode test par défaut. Sans clés, le choix n'apparaît pas.
- **Paiement en plusieurs fois** : désactivé par défaut.
- **Payer après la livraison (crédit)** : annonce seulement, sans effet.
- **Carte bancaire** : non proposée.
- **Dépôt d'un avis par un client** : aucun formulaire ni point d'entrée serveur ; le réglage « Avis réservés aux acheteurs » est donc sans effet visible.
- **Comparaison de produits, liste d'envies** : absentes.
- **Alertes « retour en stock » / « baisse de prix »** : prévues dans les types, aucun écran client trouvé.
- **E-mails** : dépendent d'un service d'envoi externe (Resend ou autre SMTP) avec quota ; en développement ils vont dans Mailpit.
- **Messages WhatsApp / SMS automatiques** : aucun prestataire branché. Un client qui n'a pas donné d'adresse e-mail ne reçoit aucun message automatique (ni confirmation, ni suivi, ni rappel) : l'équipe doit l'appeler.
- **Pixel Meta, Google Analytics, Google Ads** : actifs seulement si les identifiants sont saisis et le visiteur consent.
- **Référencement Google** : indexation fermée tant que le serveur ne l'autorise pas (`INDEXATION_AUTORISEE`).
- **Démo / production** : la démonstration a des produits, zones, codes promo, avis, bannières et articles fictifs.
- Le nom « Boutique » est provisoire.
