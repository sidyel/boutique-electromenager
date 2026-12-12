# Inventaire — commun à tous les publics

> Source du rédacteur du guide. Tiré du code de `origin/main` (commit 25f171f). Les textes entre guillemets sont ceux affichés.
> Détail des écrans : `inventaire-client.md`, `inventaire-admin.md`, `inventaire-technicien.md`.

## 1. Rôles et droits

| Nom dans le code | Libellé affiché | Qui | Accès |
|---|---|---|---|
| `CLIENT` | (client) | acheteur avec compte | /compte |
| `TECHNICIEN` | « Technicien » | pose et dépannage | /technicien uniquement |
| `SERVICE_CLIENT` | « Service client » | appels, commandes, relation client | /admin |
| `GESTIONNAIRE_STOCK` | « Gestionnaire de stock » | catalogue et stock | /admin |
| `ADMIN` | « Administrateur » | toute la gestion courante | /admin |
| `SUPER_ADMIN` | « Super-administrateur » | ADMIN + équipe et journal | /admin |

Un invité (sans compte) peut commander, demander un devis et suivre sa commande par lien personnel.

### Qui crée les comptes

- **Client** : lui-même (page « inscription »), avec confirmation par e-mail (lien 24 h).
- **Premier super-administrateur** : commande exécutée sur le serveur (« premier-admin »), une seule fois ; refusée s'il en existe déjà un. L'invitation part par e-mail ; si l'e-mail échoue, aucun compte n'est créé.
- **Tous les autres comptes de l'équipe, techniciens compris** : un super-administrateur, écran « Équipe » (invitation valable 48 h).

### Matrice rôle × fonction

SC = service client, GS = gestionnaire de stock, AD = administrateur, SA = super-administrateur, T = technicien.

| Fonction | SC | GS | AD | SA | T |
|---|---|---|---|---|---|
| Tableau de bord, compteurs de son domaine | oui | oui | oui | oui | – |
| Chiffres de vente | – | – | oui | oui | – |
| Voir, confirmer, préparer, expédier, livrer, annuler les commandes | oui | oui | oui | oui | – |
| Renvoyer le lien de suivi | oui | oui | oui | oui | – |
| Rendez-vous, planning, affectations, feuille de route | oui | – | oui | oui | – |
| Compétences, zones, absences des techniciens | lecture | – | oui | oui | – |
| Capacités et jours fermés | – | – | oui | oui | – |
| Clients (lecture), blocage du paiement à la livraison | oui | – | oui | oui | – |
| Export des clients, export Google Ads | – | – | oui | oui | – |
| Avis, après-vente | oui | – | oui | oui | – |
| Devis, visites, envoi au client | oui | – | oui | oui | – |
| Encaisser un versement de devis ou une visite ; réglages des devis | – | – | oui | oui | – |
| Paiement en plusieurs fois : consulter | oui | – | oui | oui | – |
| Versements, prolongations, annulations, réglages | – | – | oui | oui | – |
| Produits, photos, import/export CSV | – | oui | oui | oui | – |
| Prix, mise en vente des variantes, créer une variante, retirer ou supprimer un produit | – | – | oui | oui | – |
| Stock | – | oui | oui | oui | – |
| Catégories, marques, caractéristiques, collections, packs, installation, zones | – | – | oui | oui | – |
| Codes promo, bannières, pages, articles, conversions, paramètres | – | – | oui | oui | – |
| Factures (liste, export), avoirs, retours, écarts, remises, remboursements (écran), caisse | – | – | oui | oui | – |
| Équipe, journal d'audit | – | – | – | oui | – |
| Ses interventions, encaissement sur place | – | – | – | – | oui |

Le droit est contrôlé par le serveur, pas seulement par le menu. Nuance : l'API « marquer remboursé » accepte tout rôle interne avec code TOTP, l'écran étant réservé à AD/SA.

---

## 2. Sécurité

### Connexion

| | Client | Équipe et technicien |
|---|---|---|
| Page | « connexion » | /admin/connexion |
| Mot de passe minimal | 10 caractères (72 octets au plus) | 12 caractères |
| Second facteur | non | obligatoire |
| Durée de session | 30 jours | 12 heures |

« Mot de passe oublié ? » : lien par e-mail valable 1 heure, à usage unique ; il sert aussi à l'équipe (le second facteur reste exigé). Après changement, les appareils sont déconnectés.

### Double authentification

- **Activation** : à la première connexion après l'invitation : mot de passe, puis enregistrement d'une application d'authentification (code QR), code à 6 chiffres, puis codes de secours à noter ou imprimer et à confirmer. Une étape de connexion dure 5 minutes, 30 au plus au total, 5 essais.
- **Codes de secours** : 10, à usage unique, saisis à la place du code de l'application. Régénérables dans « Mon compte » (mot de passe et code demandés). Tant qu'ils n'ont pas été confirmés, de nouveaux sont présentés avant d'ouvrir la session.
- **Téléphone perdu** :
  1. utiliser un code de secours ;
  2. sinon, un super-administrateur : « Équipe » › « Réinitialiser 2FA » (la personne reçoit un e-mail, est déconnectée partout, réenregistre une application) ;
  3. si le **seul** super-administrateur a perdu téléphone et codes : intervention sur la base de données par la personne qui contrôle le serveur (procédure `docs/exploitation/runbook-acces-administrateur.md`). D'où la recommandation d'avoir **deux** super-administrateurs.

### Actions qui redemandent le code

Liste complète dans `inventaire-admin.md` §0 (équipe, suppression de produit, import de prix, factures et avoirs, mentions légales, retours, écarts, remboursements, versements, caisse, paiement à la livraison, numéros marchands, exports de données). Validité : 10 minutes.

### Verrouillages et limites (non réglables depuis l'admin)

| Sujet | Limite |
|---|---|
| Mots de passe faux | 5 échecs → blocage 15 minutes depuis l'appareil ou le réseau concerné ; e-mail « Connexion bloquée sur votre compte » avec lien de déblocage (1 h) |
| Connexion | 30 par minute et par adresse IP ; 10 par heure par couple e-mail + IP ; alerte à 100 par heure |
| Inscription | 30 par heure et par IP |
| Mot de passe oublié, renvoi de vérification | 10/h par IP ; 3/h par e-mail et IP ; 10/h par e-mail |
| Renouvellement de session | 30 par minute |
| Commandes | 60 par heure et par IP ; 8 par heure et par téléphone |
| Suivi de commande | 120 par 10 minutes |
| Codes promo | 30 essais par 10 minutes |

### Journal d'audit

- Écran « Journal » (SA), /admin/journal ; non modifiable ; conservé 1 095 jours.
- Pour chaque ligne : date, auteur, rôle, adresse IP, action, objet, avant → après.
- Tracé : comptes et rôles, double authentification et codes de secours, code redemandé (réussi ou manquant), commandes (confirmation, préparation, expédition, livraison, annulation, lien renvoyé, date de livraison), avoirs, retours, écarts, remboursements, versements, devis, visites, rendez-vous (annulation, client appelé), caisse, SAV, blocages de paiement à la livraison, stock, produits, variantes, catalogue (catégories, marques, caractéristiques, collections, packs, prestations, suppléments), zones, capacités, jours fermés, contenus, codes promo, paramètres, mentions de facturation, exports, techniciens (compétences, absences), suppression de photos d'intervention, création du premier super-administrateur.

---

## 3. Statuts et transitions

« Auto » = sans action humaine. **Aucun prestataire WhatsApp/SMS n'est branché** : tout client sans adresse e-mail ne reçoit rien.

### 3.1 Commande

Affichage : « En attente de paiement », « À confirmer par téléphone », « Commande confirmée », « Paiement reçu », « En préparation », « Expédiée », « Livrée », « Annulée », « Remboursée ».

| De → vers | Déclencheur | E-mail au client |
|---|---|---|
| création → En attente de paiement | client (paiement en ligne, acompte, plusieurs fois) | « Commande {n} reçue » ; équipe : « [Nouvelle commande] … » |
| création → À confirmer | client (paiement à la livraison) ; acceptation d'un devis | « Commande {n} reçue » ; équipe : « [À confirmer] … » ou « [Devis accepté, acompte attendu] … » |
| En attente de paiement → Paiement reçu | auto (confirmation du prestataire) | facture ; « Commande {n} prévue pour le … » |
| À confirmer → Confirmée | équipe (« Confirmer ») ; ou premier versement / acompte enregistré | « Commande {n} confirmée » (paiement à la livraison) ; sinon date de livraison |
| Confirmée ou Payée → En préparation | équipe | aucun |
| Confirmée, Payée, En préparation → Expédiée | équipe | « Commande {n} expédiée » (paiement à la livraison seulement) |
| Confirmée, Payée, En préparation, Expédiée → Livrée | équipe (« Livrer et encaisser ») ou technicien (encaissement) | facture (« Votre facture FAC-… ») à l'émission |
| En attente de paiement, À confirmer, Confirmée → Annulée | équipe (motif) ; auto (délai dépassé ; échéance sans aucun versement) | « Commande {n} annulée » avec le motif (paiement à la livraison ; rien si « Le client a annulé ») |
| → Remboursée | auto, quand un avoir crédite entièrement la facture de la commande (pas une facture complémentaire) | « Votre avoir AV-… » |

Motifs d'annulation : « Client injoignable », « Faux numéro », « Le client a annulé », « Rupture de stock », « Délai de confirmation ou de paiement dépassé » (auto seulement), « Autre ».
Délais par défaut : confirmation par téléphone 24 h ; paiement mobile 30 minutes (Paramètres › « Paiement à la livraison »).

### 3.2 Paiement en ligne

`EN_ATTENTE` → `REUSSI` ou `ECHOUE` (auto, prestataire) ; `EN_ATTENTE` → `ANNULE` (annulation de la commande) ; argent reçu qui ne peut pas être honoré (double, articles épuisés) → `A_REMBOURSER` (auto ; e-mail « Remboursement de votre paiement : commande {n} » au client et alerte à l'équipe) → `REMBOURSE` (équipe, « Marquer remboursé », code).

Encaissement à la livraison : montant et moyen saisis ; si inférieur au total, **écart** avec motif (« Monnaie manquante », « Article contesté », « Remise accordée », « Autre ») → régularisé par complément, avoir ou perte.

### 3.3 Échéance et versement (acompte + solde, plusieurs fois, devis)

| Statut | Comment | E-mail |
|---|---|---|
| À payer | à la création de l'échéancier | rappel 2 jours avant « Versement à venir : commande {n} » et le jour J « Versement attendu aujourd'hui : commande {n} » (sans e-mail : alerte à l'équipe) |
| Payée | paiement en ligne (auto) ou saisie par l'équipe | « Versement reçu : commande {n} » |
| Réglée sur place | encaissée par le technicien | – |
| Annulée | annulation de la commande | – |

Retard (échéance + 5 jours de grâce, constaté à 9 h 45) : rien versé et commande en attente de paiement → annulation automatique ; déjà versé → « Retard à traiter » (alerte), l'équipe prolonge ou annule et rembourse.
Remboursement d'échéancier : « à faire » → « fait » (avec référence).

### 3.4 Rendez-vous d'installation

| Statut | Transition | E-mail |
|---|---|---|
| « À fixer » | commande avec installation sans date ; après annulation du rendez-vous | relance « Choisissez la date de votre installation » 3 jours après la livraison |
| « Prévu » | client (tunnel ou lien) ou équipe | « Votre rendez-vous d'installation » ; déplacement « Rendez-vous d'installation déplacé » ; la veille « Rappel : installation demain » |
| Annulé | équipe ; commande annulée | « Rendez-vous d'installation annulé » |

Limites client : horizon 30 jours ; 2 modifications ; pas à moins de 24 h ; au plus tôt 48 h après la commande et pas avant la livraison (non réglable). L'équipe peut forcer un créneau.

### 3.5 Intervention (technicien)

« Technicien en route » → « Technicien sur place » → « Installation terminée », ou « Intervention impossible » (la commande passe dans « À appeler »).
E-mails : au technicien, affectation, retrait ou déplacement ; au client « Votre technicien est en route », puis « Récapitulatif de votre installation » (et facture complémentaire s'il y a des suppléments).
Après « En route » ou le début, le technicien ne change plus.

### 3.6 Demande de devis

« Nouvelle » → « Visite planifiée » → « Devis envoyé » → « Acceptée » / « Refusée » / « Expirée » ; « Close » (à la main).
E-mails : « Votre demande de devis {réf} » (accusé) ; « Visite technique : demande {réf} ». Équipe : alerte « Nouvelle demande de devis {réf} ».

### 3.7 Devis

| De → vers | Qui | E-mail |
|---|---|---|
| création → Brouillon | équipe | – |
| Brouillon → Envoyé | équipe | « Votre devis {DEV-…} » avec lien |
| Envoyé → Accepté | client (lien) | alerte équipe « Devis accepté : … » ; commande créée |
| Envoyé → Refusé | client (lien, motif facultatif) | **aucun** : l'équipe ne le voit que dans « Devis » et au journal |
| Envoyé → Expiré | auto (après la validité, 30 jours par défaut) | relance « Votre devis expire bientôt {DEV-…} » 5 jours avant ; sans e-mail, alerte à l'équipe |

Modifier un devis envoyé crée une nouvelle version ; l'ancienne est « remplacé ». Un devis accepté est figé.

### 3.8 Après-vente

« Reçue » → « Planifiée » → « En cours » → « Résolue » ; aussi « Attente du client », « Refusée » (motif communiqué).

| Passage | Qui |
|---|---|
| → Reçue | client depuis son compte (commande livrée) ou équipe (commande expédiée ou livrée) |
| Reçue → En cours | auto à la première réponse de l'équipe, ou départ du technicien |
| → Planifiée | planification d'une intervention |
| → Résolue | technicien (intervention terminée) ou équipe |
| → Refusée, Attente du client | équipe |

E-mails au client : « Nous avons bien reçu votre demande d'après-vente », « Votre intervention d'après-vente est planifiée », « Votre demande d'après-vente est en cours », « Nous attendons votre retour », « Votre demande d'après-vente est résolue », « Votre demande d'après-vente ne peut pas être acceptée » (suivis de « : commande {n} ») ; une demande résolue ou refusée peut encore changer de statut à la main. Réponse : « Votre demande d'après-vente : commande {n} ». Équipe : alerte « Nouvelle demande d'après-vente : commande {n} ».

### 3.9 Retour, facture, avoir, remises

- **Retour** : pas de statut ; c'est l'émission immédiate d'un avoir (équipe AD/SA), avec ou sans remise en stock.
- **Facture** (`FAC-année-numéro`) : émise à la livraison (paiement à la livraison) ou au paiement en ligne ; complémentaire après des suppléments. Ne change jamais. E-mail avec PDF (« Votre facture … » / « Votre facture complémentaire … »).
- **Avoir** (`AV-année-numéro`) : retour, écart, correction. E-mail « Votre avoir AV-… ».
- **Devis** : numérotation `DEV-année-numéro`.
- **Remboursement en main propre** : « à remettre » → « remis » (équipe).
- **Remise de caisse** du technicien : pas de statut ; un enregistrement (attendu, remis, écart, motif, reçu par). Paiements mobiles : « à vérifier » → rapproché.

### 3.10 Avis

« En cours de modération » (équipe : « À modérer ») → « Publié » (« Approuvé ») ou « Non publié » (« Rejeté »). Aucun e-mail. Les clients ne peuvent pas encore en déposer.

---

## 4. E-mails

Tous portent le nom et le logo de la boutique et la mention « E-mail automatique envoyé par …, merci de ne pas y répondre. » {n} = numéro de commande.

### Au client

| Sujet | Déclencheur | Contenu | Lien |
|---|---|---|---|
| « Confirmez votre adresse e-mail » | inscription | activer le compte (24 h) | confirmation |
| « Vous avez déjà un compte » | inscription avec une adresse existante | aucun compte créé | mot de passe oublié |
| « Choisissez un nouveau mot de passe » | mot de passe oublié | lien 1 h | oui |
| « Connexion bloquée sur votre compte » | 5 échecs | blocage 15 min | déblocage (1 h) |
| « Votre mot de passe a été modifié » | changement | appareils déconnectés | nouveau mot de passe |
| « Confirmez votre nouvelle adresse e-mail » | changement d'adresse (à la nouvelle) | 24 h | oui |
| « Demande de changement de votre adresse e-mail » | idem (à l'ancienne) | annuler si ce n'est pas vous | oui (7 jours) |
| « Votre adresse e-mail a été changée » | confirmation (à l'ancienne) | information | – |
| « Vos commandes sont dans votre compte » / « Votre commande est dans votre compte » | rattachement d'achats faits sans compte | numéros | compte |
| « Votre compte a été supprimé » | suppression | ce qui est effacé, factures gardées | contact |
| « Commande {n} reçue » | commande passée | articles, total, ce qui se passe ensuite | suivi |
| « Commande {n} confirmée » / « expédiée » / « annulée » / « prévue pour le … » / « désormais prévue pour le … » | voir §3.1 | statut et détail, montant | aucun |
| « Nouveau lien de suivi : commande {n} » | bouton de l'équipe | l'ancien ne marche plus | suivi |
| « Remboursement de votre paiement : commande {n} » | paiement impossible à honorer | montant remboursé | – |
| « Votre facture FAC-… » / « Votre facture complémentaire FAC-… » | émission | PDF joint | suivi / compte |
| « Votre avoir AV-… » | émission | PDF joint, motif | – |
| « Versement à venir : commande {n} », « Versement attendu aujourd'hui : commande {n} », « Versement reçu : commande {n} » | échéancier | montant, date, reste | « Payer ce versement » / « Voir mes versements et mon reçu » |
| « Votre rendez-vous d'installation », « Rendez-vous d'installation déplacé », « … annulé » | rendez-vous | date, créneau, adresse ; modification jusqu'à 24 h avant | gestion |
| « Rappel : installation demain » | la veille | à préparer (présence d'une personne majeure…) | gestion |
| « Choisissez la date de votre installation » | livré depuis 3 jours sans rendez-vous | invitation à choisir | rendez-vous |
| « Votre technicien est en route » | technicien | prénom, préparer l'accès | – |
| « Récapitulatif de votre installation » | intervention terminée | prestations, suppléments, montant réglé, attestation | – |
| « Votre demande de devis {réf} » / « Visite technique : demande {réf} » | devis | accusé, date de visite | – |
| « Votre devis {DEV} » / « Votre devis expire bientôt {DEV} » | envoi, relance | total, validité | lire et accepter |
| SAV (voir §3.8) | après-vente | statut, gratuit ou payant | – |

### À l'équipe

| Sujet | Destinataire | Déclencheur |
|---|---|---|
| « Votre accès à l'administration de la boutique » | la personne invitée | invitation (48 h) |
| « Votre double authentification a été réinitialisée » | la personne | réinitialisation |
| « [À confirmer] {n} : total », « [Nouvelle commande] … », « [Devis accepté, acompte attendu] … » | liste réglée dans Paramètres › « Messages de l'équipe » | nouvelle commande (aucune donnée du client dans le message) |
| « Intervention affectée », « Intervention retirée », « Intervention déplacée » (suivis de « : date et créneau ») | le technicien | affectation ; zone et numéro seulement |

### Alertes « [Alerte] … »

Destinataire : variable serveur `EMAIL_ALERTES` (vide par défaut : **aucune alerte envoyée par e-mail** — à vérifier en production).

Sujets : « Nouvelle demande de devis », « Devis accepté », « Devis à relancer par téléphone », « Stock insuffisant pour la commande », « Versements à rendre », « Versement à rappeler par téléphone », « Retard à traiter », « Remboursement à faire », « Paiement à rembourser », « Paiement incohérent », « Écart d'encaissement à régulariser », « Encaissement à vérifier », « Solde à réclamer », « Suppléments non entièrement encaissés », « Nouvelle demande d'après-vente », « Conversions publicitaires en échec », « Quota d'e-mails du jour / du mois bientôt atteint » ou « atteint ».

---

## 5. Tâches automatiques (heure de Dakar)

| Tâche | Quand | Ce qu'elle fait | Réglage |
|---|---|---|---|
| Expiration des commandes | toutes les minutes | annule les commandes non payées ou non confirmées (vérifie d'abord le paiement ; grâce 2 h si le prestataire est injoignable) | délais : Paramètres |
| Expiration des devis | chaque heure | devis dépassés → « Expiré » | validité : Devis › « Réglages » |
| Relance des devis | 10 h 30 | 5 jours avant l'échéance, une fois | non réglable |
| Rappels de versement | 9 h 15 | avant et le jour J | « Rappel (jours avant) » : Versements |
| Retards de versement | 9 h 45 | annulation ou « retard à traiter » | « Jours de grâce » |
| Relance rendez-vous | 10 h 15 | livrées depuis 3 jours sans date | non réglable |
| Rappels de rendez-vous | chaque heure de 10 h à 20 h | installation du lendemain ; sinon « à appeler » | non réglable |
| Flux produits | toutes les heures (première 30 s après le démarrage) | régénère les flux Google et Meta | activation : serveur |
| Envoi des conversions | chaque minute | envoie et reprend les conversions Meta / Google | accès : serveur |
| Alerte conversions | toutes les 15 minutes | alerte si échecs ou attente trop longue | « délai d'alerte » (6 h) : Paramètres |
| Purge des jetons expirés | 3 h 30 | – | non réglable |
| Purge des paniers invités | 3 h 45 | paniers de plus de 30 jours | non réglable dans l'admin |
| Purge des commandes | 3 h 50 | supprime les clés techniques anti-doublon périmées | non réglable |
| Purge du journal | 4 h 00 | au-delà de 1 095 jours | non réglable |
| Nettoyage des ré-authentifications | 4 h 15 | – | non réglable |
| Purge des photos d'intervention | 4 h 20 | au-delà de la conservation | 24 mois : Paramètres › « Interventions » |
| Purge des rapports de sécurité (CSP) | 4 h 20 | – | non réglable |

La planification peut être désactivée par configuration du serveur.

Quota d'e-mails : variables `EMAIL_QUOTA_JOUR` et `EMAIL_QUOTA_MOIS` (0 = aucun suivi) ; alerte à 80 %.

---

## 6. Zones de livraison et d'installation

Une zone (Paramètres › « Zones et tarifs ») : nom, villes et quartiers, frais de livraison, délai en jours, active ou non, installation proposée ou non, délai minimum d'installation, installations par demi-journée, supplément de déplacement (une fois par visite). Créneaux : « Matin » (8 h à 13 h) et « Après-midi » (14 h à 18 h).

### Zones de démonstration (fictives, à remplacer avant l'ouverture)

| Zone | Frais (F) | Délai (j) | Villes et quartiers | Installation (délai min / capacité / supplément) |
|---|---|---|---|---|
| Dakar Plateau et centre | 2 000 | 1 | Plateau, Médina, Fann, Point E, Gueule Tapée, Colobane, Fass | oui (2 / 10 / 0) |
| Dakar résidentiel | 2 500 | 1 | Mermoz, Sacré-Cœur, Ouakam, Ngor, Yoff, Almadies, Liberté, Grand Yoff, Parcelles Assainies, HLM, Grand Dakar | oui (2 / 10 / 0) |
| Banlieue | 3 500 | 1 | Pikine, Guédiawaye, Thiaroye, Keur Massar, Malika, Mbao, Rufisque | oui (2 / 10 / 3 000) |
| Diamniadio et Lac Rose | 4 500 | 2 | Diamniadio, Sébikotane, Bargny, Sangalkam, Lac Rose | oui (3 / 1 / 6 000) |
| Thiès et Petite-Côte | 5 000 | 2 | Thiès, Mbour, Saly, Somone, Popenguine | non |
| Nord et Centre | 7 000 | 3 | Saint-Louis, Louga, Touba, Diourbel, Kaolack, Fatick | non |
| Sud et Est | 10 000 | 4 | Ziguinchor, Kolda, Sédhiou, Tambacounda, Kédougou | non |

Zone sans installation : le client est invité à contacter la boutique sur WhatsApp.

---

## 7. Glossaire

| Terme | Sens |
|---|---|
| « Acompte puis solde à la livraison » | une partie payée à la commande, le reste à la livraison |
| Avoir | document comptable qui annule tout ou partie d'une facture |
| Classe de livraison | gabarit d'un appareil (petit à très volumineux) |
| Code de secours | code à usage unique remplaçant l'application d'authentification |
| Créneau | demi-journée d'intervention (matin ou après-midi) |
| Écart d'encaissement | différence entre le montant dû et le montant reçu |
| Échéancier | liste des versements et de leurs dates |
| Facture complémentaire | facture des suppléments constatés sur place |
| Feuille de route | liste imprimable des interventions d'un technicien |
| Numéro marchand | numéro Wave ou Orange Money de la boutique |
| Pack | plusieurs articles vendus ensemble à un prix fixe |
| Prestation | installation au forfait |
| Rapprochement | vérification d'un paiement mobile sur le compte marchand |
| Remise de caisse | remise des espèces encaissées par le technicien |
| Réservé / Vendable / Sur l'étagère | stock promis à des commandes / disponible à la vente / présent physiquement |
| SKU | référence unique d'une variante |
| Slug | partie lisible de l'adresse d'une page |
| Supplément | travail en plus du forfait (liaison, support, percement) |
| Variante | version d'un produit (puissance, capacité, couleur) avec son prix et son stock |
| SAV / Après-vente | prise en charge après la livraison |

---

## À VÉRIFIER

1. En production : `EMAIL_ALERTES` renseigné, quotas d'e-mails, service d'envoi et domaine.
2. Rendez-vous annulé par l'équipe : essayer le parcours pour confirmer que la commande revient bien dans « À fixer » (c'est ce qu'annonce la confirmation à l'écran).

## Fonctions pas encore actives ou dépendant d'un compte externe

| Fonction | État |
|---|---|
| Paiement mobile en ligne (PayDunya) | compte et clés nécessaires ; simulateur en démonstration |
| Carte bancaire | non proposée |
| Payer après la livraison (crédit) | annonce seulement, sans effet |
| Paiement en plusieurs fois, acompte + solde | désactivés par défaut |
| WhatsApp / SMS automatiques | aucun prestataire branché (les liens WhatsApp manuels fonctionnent) |
| E-mails | service d'envoi (Resend ou SMTP) à configurer ; en développement, capturés localement |
| Pixel Meta, API Conversions, Google Tag Manager, GA4, Google Ads | identifiants et jetons à saisir ; consentement requis |
| Flux Google Merchant et Meta | désactivés par défaut |
| Indexation Google | fermée tant que le serveur ne l'autorise pas |
| Avis clients | pas de formulaire de dépôt |
| Collections | pas de page publique |
| Images | hébergées sur Cloudinary (compte nécessaire) |
| Démonstration / production | la démonstration contient des données fictives ; la production exige HTTPS, mentions légales remplies, pages légales relues, et refuse les secrets de démonstration |
| Pas encore dans `main` (autre session, branche de travail) | alerte à 80 % des crédits Cloudinary ; liste « à appeler » des messages importants non partis ; alerte de quota précisée |
