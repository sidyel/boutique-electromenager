# Inventaire « technicien » (source pour le guide d'utilisation)

Tiré du code de la branche `main` (commit 25f171f). Les textes entre « » sont recopiés de l'interface. Ce fichier n'est pas le guide : c'est sa matière.

Chemins de code utiles : `frontend/src/app/technicien/`, `backend/src/main/java/sn/boutique/installation/`.

---

## 1. Accès

### 1.1 Invitation
- Seul un « Super-administrateur » crée un compte technicien : menu « Équipe » → « Inviter un membre » → « Adresse e-mail », « Prénom », « Nom », « Rôle » = « Technicien » → « Envoyer l'invitation ».
- Message affiché à l'administrateur : « Invitation envoyée (lien valable 48 h). » Durée non réglable dans l'admin.
- E-mail reçu : objet « Votre accès à l'administration de la boutique ». Il annonce le rôle, demande un mot de passe de 12 caractères au minimum et une application d'authentification. « Ce lien est valable 48 heures et ne fonctionne qu'une fois. »
- Page ouverte par le lien (`/admin/invitation`) : titre « Bienvenue dans l'équipe », champ « Choisissez un mot de passe (12 caractères minimum) », bouton « Enregistrer ».
  - Succès : « Votre mot de passe est enregistré. À la première connexion, vous activerez la double authentification. » puis lien « Se connecter ».
  - « Ce lien est incomplet. Demandez une nouvelle invitation à un super-administrateur. »
  - « Cette invitation a expiré ou a déjà servi. Demandez-en une nouvelle. » → l'administrateur clique sur « Renvoyer » dans « Équipe ».
- Le profil métier du technicien (compétences, zones, absences) se règle à part, sur l'écran `/admin/techniciens` (voir l'inventaire admin).

### 1.2 Première connexion (`/admin/connexion`)
1. « Connexion à l'administration » : « Adresse e-mail », « Mot de passe », « Continuer ».
2. Double authentification (obligatoire) : « Votre compte exige une double authentification. Scannez ce code avec une application d'authentification (Google Authenticator, Microsoft Authenticator, Aegis…), puis saisissez le code à 6 chiffres affiché. » Repli : « Saisir la clé à la main ». Champ « Code à 6 chiffres », bouton « Activer ».
3. 10 codes de secours : « Ces 10 codes permettent d'entrer si vous perdez votre téléphone. Ils ne seront plus jamais affichés. Imprimez-les ou notez-les, et rangez-les à part de votre mot de passe. » Bouton « Imprimer », case « Je les ai imprimés ou notés en lieu sûr. », puis « Terminer la connexion ».
4. Le technicien arrive directement sur `/technicien`.

### 1.3 Connexions suivantes
- « Adresse e-mail », « Mot de passe », « Continuer », puis « Code de votre application », « Se connecter ».
- Sans téléphone : « Utiliser un code de secours » → « Code de secours (XXXXX-XXXXX) ». Retour : « Utiliser mon application ». Chaque code ne sert qu'une fois.
- Session de 12 heures (non réglable). L'étape du code expire après 5 minutes, 5 essais au plus (non réglable) : « Votre connexion a expiré. Recommencez avec votre mot de passe. »
- Mot de passe oublié : lien « Mot de passe oublié ? » (lien de réinitialisation valable 1 heure).
- Téléphone et codes de secours perdus : un « Super-administrateur » clique sur « Réinitialiser 2FA » (menu « Équipe »). Le technicien refait alors l'étape 2.
- Le technicien n'a pas accès à l'administration : toute adresse `/admin` le renvoie vers `/technicien`. L'écran technicien n'a pas de page « Mon compte » : il ne peut pas régénérer lui-même ses codes de secours. **À VÉRIFIER.**

---

## 2. Écran « Mes interventions » (`/technicien`)

### 2.1 Liste
- Titre « Mes interventions », bouton « Se déconnecter ».
- **Période visible : de la veille à J+7** (non réglable). Seuls les rendez-vous « prévus » affectés à ce technicien apparaissent.
- Groupement par jour ; le jour courant est intitulé « Aujourd’hui, <date> ».
- Chaque carte : créneau, étape éventuelle (« En route », « Sur place », « Terminée », « Impossible »), nom du client, zone et premier appareil.
- Créneaux : « matin, de 8 h à 13 h », « après-midi, de 14 h à 18 h », ou journée(s) entière(s) pour les poses longues. Le libellé court affiché sur la carte est **À VÉRIFIER** (fonction `libelleCreneau`).
- Liste vide : « Aucune intervention d'hier à dans sept jours. »
- Bouton « Actualiser » en bas. Chargement : « Chargement… ».

### 2.2 Détail d'une intervention
- « ← Mes interventions » ; nom du client ; date · créneau · numéro de commande ; étape.
- Boutons « Appeler » (appel direct), « WhatsApp » (conversation avec le numéro du client), « Itinéraire » (Google Maps, seulement si une adresse existe).
- Adresse complète (ligne, quartier, ville, point de repère) et zone.
- « À installer » : quantité × appareil (variante), puis les prestations avec « Inclus : … ».
- « À encaisser sur place : X » (si une somme est due et que l'intervention n'est pas terminée). Règle du montant :
  - commande « paiement à la livraison » non encore livrée : total de la commande ;
  - devis ou paiement en plusieurs fois : reste à payer ;
  - commande payée en ligne : rien ;
  - intervention après-vente : le montant estimé si elle est payante, rien si elle est sous garantie.
- « Suppléments facturés » ; ou « Prévus au devis (déjà comptés) » pour une intervention issue d'un devis.
- « Photos avant » et « Photos après » (voir 2.5).
- Après la fin : « Validée par <nom>. » ; si impossible : « Motif : … ».

### 2.3 « En route », « Arrivé », « Terminé »
Boutons en bas de l'écran, selon l'étape :

| Étape actuelle | Boutons |
|---|---|
| Rien | « En route » (principal) et « Arrivé » |
| En route | « Arrivé » |
| Sur place | « Terminé » |
| Terminée ou Impossible | aucun |

Blocages affichés :
- « Commande pas encore confirmée : appelez le service client avant de partir. »
- « Prévue un autre jour : les boutons seront actifs ce jour-là. »

Conséquences :
- « En route » : e-mail au client « Votre technicien est en route » (seulement pour une installation, si le client a une adresse e-mail, et si l'action arrive au serveur moins de 2 heures après le toucher). Pour un après-vente planifié, la demande passe « En cours » et le client reçoit l'e-mail du SAV.
- « Arrivé » : enregistre l'heure ; aucun e-mail.

### 2.4 Intervention issue d'un devis ou d'un après-vente
- Devis : la saisie affiche « N’ajoutez que ce qui dépasse le devis : le reste est déjà compté. »
- Après-vente : la prestation s'intitule « Après-vente (appareil / installation / entretien) » avec la description du client. Sous garantie, saisir de l'argent est refusé : « Cette intervention est couverte par la garantie : rien à encaisser. » La fin passe la demande à « Résolue » (e-mail au client). L'écran propose-t-il les suppléments sur un après-vente ? Ils sont ignorés par le serveur : **à dire au technicien de ne pas en saisir** (**À VÉRIFIER** à l'écran).

### 2.5 Photos avant et après
- Bouton « Ajouter » sous « Photos avant » et « Photos après » : appareil photo ou galerie. La photo est réduite sur le téléphone avant l'envoi.
- **12 photos au plus par intervention** (non réglable) : « Douze photos au maximum par intervention. »
- En attente : « n photo(s) en attente d'envoi ».
- Conservation : 24 mois par défaut, puis suppression chaque nuit. Réglage : « Paramètres » → section « Interventions » → « Conservation des photos d'intervention (mois) ».

### 2.6 Fin de l'intervention (après « Terminé »)
1. « Suppléments constatés sur place » : une quantité par supplément du catalogue (prix et unité affichés). « Laissez vide si rien n'a été ajouté. » Total : « Total des suppléments : X ».
2. « Argent encaissé » (seulement si quelque chose est dû) :
   - « Pour la commande (à encaisser : X) » (prérempli) ;
   - « Pour les suppléments » (prérempli avec leur total) ;
   - « Moyen de paiement » : « Espèces », « Wave », « Orange Money ». Wave et Orange Money n'apparaissent que si le numéro marchand est renseigné (« Paramètres » → « Interventions » → « Numéro marchand Wave » / « Numéro marchand Orange Money »).
   - Pour Wave ou Orange Money : « Le client paie sur le numéro de la boutique : <numéro>. Jamais sur votre numéro ni sur un autre. »
3. Encaissement incomplet : « Il manque de l'argent : pourquoi ? » → « Choisir… », « Monnaie manquante », « Article contesté », « Remise accordée », « Autre » ; champ « Précision » (obligatoire avec « Autre »).
4. « Validation par le client » : « Tendez le téléphone au client. » Champ « Nom du client », case « J'atteste que l'installation a été faite et fonctionne. »
5. Boutons « Retour » et « Terminé ».

Messages d'erreur à l'écran :
- « Un montant ne peut pas être négatif. »
- « Le montant dépasse ce qui est dû pour la commande. »
- « Le montant dépasse le total des suppléments. »
- « Indiquez pourquoi il manque de l’argent. » / « Précisez le motif. »
- « Le client doit saisir son nom. » / « Le client doit cocher l’attestation. »

Conséquences automatiques d'une fin d'installation :
- La commande passe « Livrée » (si elle ne l'est pas déjà) et la facture est émise.
- Les suppléments donnent une **facture complémentaire**.
- L'argent saisi est inscrit dans la caisse du technicien.
- E-mail au client « Récapitulatif de votre installation ».
- Alertes e-mail à l'équipe : encaissement incomplet (« Solde à réclamer », « Suppléments non entièrement encaissés », écart d'encaissement) ; argent déclaré sur une commande déjà livrée (« Encaissement à vérifier », rien n'est enregistré).

### 2.7 « Intervention impossible »
- Lien « Intervention impossible » → « Pourquoi l'intervention ne peut-elle pas se faire ? » (500 caractères au plus, obligatoire) → « Retour » ou « Signaler ».
- Effet : étape « Impossible », le rendez-vous entre dans la liste « à appeler » de l'équipe. Le technicien ne peut plus agir dessus : « Cette intervention a été signalée impossible : le service client doit fixer une nouvelle date. »

### 2.8 Visites pour devis
Bloc « Visites pour devis » sous la liste (de la veille à J+7) :
- nom, jour, « matin » ou « après-midi », référence, adresse (zone) ;
- « Visite gratuite », ou « Visite X, déjà réglée », ou « Visite X, à régler au bureau » (**le technicien n'encaisse pas la visite**) ;
- « Appeler », « Compte rendu (mesures, état du local) », « Visite faite ».
- Sans texte : « Écrivez le compte rendu avant de terminer la visite. »
- Les visites ne passent pas par la file hors réseau : il faut du réseau pour « Visite faite ».

---

## 3. Fonctionnement sans réseau

- Bandeau : « Hors réseau. Continuez : vos actions seront envoyées au retour du réseau. Ne fermez pas cette page. »
- Compteur : « n action(s) en attente d'envoi ». Si le téléphone ne peut pas les garder : « Ce téléphone ne les conserve pas : ne fermez pas la page. »
- Envoi automatique au retour du réseau et toutes les 30 secondes (non réglable), dans l'ordre des gestes.
- Action refusée par le serveur : « « En route » refusé (numéro) : <raison> » (ou « Photo refusé (…) ») avec « Réessayer » et « Abandonner ». Tant qu'un refus reste, les actions suivantes **de la même intervention** attendent.
- Sans liste déjà chargée : « La liste s'affichera au retour du réseau. »
- « Envoi impossible : réessayez. »

À ne pas faire sans réseau :
- ne pas recharger ni fermer la page (l'écran ne se rouvre pas sans réseau : les actions sont conservées dans le téléphone, la liste non) ;
- ne pas cliquer sur « Se déconnecter » tant que le compteur n'est pas à zéro ;
- ne pas vider les données du navigateur ni utiliser la navigation privée ;
- ne pas cliquer sur « Abandonner » sans avoir prévenu le service client.

---

## 4. Feuille de route
- Imprimée par l'équipe (et non par le technicien) : « Planning » → page `/admin/planning/feuille-de-route`, pour un technicien et une date. Elle reprend les interventions du jour et le tarif des suppléments.
- Détail de sa mise en page : voir l'inventaire admin.

## 5. Remise de la caisse
- Seules les **espèces** se remettent. L'administrateur (« Administrateur » ou « Super-administrateur ») enregistre la remise sur l'écran « Caisse techniciens » (`/admin/caisse`) : montant attendu, montant remis, motif obligatoire si les deux diffèrent.
- Wave et Orange Money : l'administrateur les vérifie sur le compte marchand et saisit la référence de la transaction. Le technicien n'a rien à remettre.
- Le technicien n'a **aucun écran** qui montre le total de sa caisse.

## 6. Compte désactivé ou accès coupé
- « Désactiver » (menu « Équipe ») coupe immédiatement les sessions.
- Sur le téléphone : la liste disparaît, avec « Votre accès est fermé ou votre session est terminée. Les actions en attente restent sur ce téléphone. » et « Se reconnecter ».
- Les actions non envoyées ne partiront qu'après une reconnexion au même compte sur le même téléphone.
- Les rendez-vous encore affectés à un compte désactivé apparaissent côté équipe comme à réaffecter. La caisse non remise reste visible dans « Caisse techniciens ».
- Changer le rôle d'un technicien coupe aussi ses sessions.
- La même coupure se produit à la fin normale de la session de 12 heures.

---

## À VÉRIFIER
1. Libellé exact des créneaux sur les cartes (`libelleCreneau`).
2. Saisie de suppléments proposée ou non à l'écran pour une intervention après-vente.
3. Régénération des codes de secours par un technicien : aucun écran trouvé.
4. La date « aujourd'hui » de l'écran est calculée en temps universel (identique à Dakar).
5. Comportement du navigateur si la page est rechargée hors réseau (aucune application installable ni cache hors ligne trouvé).
6. Rendu exact du message « Photo refusé » (accord au masculin tel qu'écrit dans le code).

## Fonctions pas actives ou dépendantes d'un réglage
- Wave et Orange Money sur place : absents tant que les numéros marchands ne sont pas saisis. Aucun paiement n'est vérifié automatiquement : le rapprochement est manuel.
- E-mails au client : dépendent du service d'envoi configuré (compte externe, avec quota).
- Photos : stockées chez Cloudinary (compte externe).
- Pas de signature dessinée, pas de géolocalisation, pas d'application mobile, pas de notification au technicien autre que l'e-mail d'affectation (« Une intervention vous est affectée. », « Une de vos interventions change de date. », « Cette intervention n'est plus à votre programme. »).
- **Messages au client** (« En route », récapitulatif) : par e-mail seulement ; aucun envoi WhatsApp/SMS n'est branché. Sans adresse e-mail, le client n'est pas prévenu : le technicien l'appelle.
