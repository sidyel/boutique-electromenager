# ADR 0014 — Surveillance et alertes

Phase 9e. Complète les ADR 0012 et 0013.

## 1. Principe : rien ne dépend de l'application
Une alerte doit partir quand le backend est arrêté. Trois niveaux indépendants :

| Qui | Voit | Ne dépend pas de |
|---|---|---|
| **UptimeRobot** (extérieur) | le site injoignable depuis Internet, le certificat servi | du serveur |
| **`surveillance.py`** (systemd, toutes les 5 min) | l'intérieur du serveur ; envoie ses e-mails elle-même | de l'application |
| **Healthchecks.io** (« signal de vie ») | un serveur ou une minuterie qui se tait, des e-mails qui ne partent plus | du serveur et de Resend |

La surveillance est en Python (présent sur Ubuntu, sans paquet à ajouter) : lecture de Docker, du système et des journaux.
Pas de Prometheus ni de Grafana : trop lourds pour un seul petit serveur.

## 2. Contrôles
| Contrôle | Seuil | Passages avant alerte |
|---|---|---|
| Conteneur arrêté ou absent | — | 1 |
| Redémarrages en boucle | 3 en 30 minutes | 1 |
| Conteneur « unhealthy », site qui ne répond pas | `/` et `/api/parametres` | 2 |
| Erreurs 5xx (journal de nginx) | au moins 10 **et** 5 % en 10 minutes | 1 |
| Disque | 80 % | 1 |
| Mémoire disponible | moins de 10 % | 2 |
| Certificats « site » et « preprod » | moins de 21 jours | 1 |
| Sauvegarde distante | absente, ou plus de 7 heures | 1 |
| Minuteries arrêtées, tâches en échec | — | 1 |
| Repères `ALERTE_*` du backend (conversions, quota Resend, paiements, Redis, connexions ciblées) | chaque ligne | 1 |
| Un contrôle lui-même impossible (Docker arrêté…) | — | 2 |

Pendant un déploiement (verrou de moins de 20 minutes), conteneurs, site et erreurs ne sont pas jugés.

## 3. Pas de déluge
- Les nouveautés d'un passage partent dans **un seul e-mail**.
- Un problème qui dure : un rappel toutes les **6 heures**, pas avant.
- Jamais deux fois la même alerte à moins d'**une heure**, même après un retour à la normale (problème qui clignote).
- **« Retour à la normale »** après deux passages sans le problème, s'il avait été annoncé.
- Les lignes `ALERTE_*` répétées sont comptées et renvoyées au plus toutes les 6 heures. Un événement n'a pas de retour.
- Envoi en échec : l'état n'avance pas, le message repartira.

Les alertes `ALERTE_ADMIN` sont aussi envoyées aussitôt par l'application (`EMAIL_ALERTES`) : on peut donc les recevoir
deux fois. C'est voulu : si l'application ne peut plus envoyer (quota Resend atteint), la surveillance relaie.

## 4. Healthchecks.io
Quatre contrôles : `surveillance`, `sauvegarde`, `certificats`, `medias`. La surveillance signale « tout va bien »
tant que **ses e-mails partent** (les problèmes sont dans les e-mails, sans doublon) et « échec » sinon, avec les noms des
problèmes. Aucune ligne de journal, adresse ou donnée de commande n'est envoyée à ce service.

## 5. Journaux
Docker écrit dans journald : **30 jours**, 2 Go au plus (`preparer-serveur.sh`). Ils contiennent des adresses IP :
lecture réservée à root et au groupe d'administration.

## 6. Limites
- Si Resend est en panne **et** Healthchecks.io aussi, seul UptimeRobot reste.
- Au-delà de 20 minutes de déploiement, des alertes de conteneur peuvent partir à tort.
- Le contrôle des certificats lit le fichier, pas ce que nginx sert : UptimeRobot couvre ce second point.
- Un passage ne regarde que les 10 dernières minutes d'erreurs 5xx.
- Essayé sur Docker Desktop : disque et mémoire sont simulés (seuil abaissé, faux `meminfo`), systemd est remplacé par un
  faux, et le pilote de journaux `journald` n'a pas été essayé.
