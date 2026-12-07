# ADR 0013 — Sauvegardes chiffrées et distantes

Phase 9d. Complète l'ADR 0012.

## 1. Quoi et quand
- Toutes les **6 heures** (minuterie `boutique-sauvegarde.timer`), la base de **production** (`pg_dump -Fc`, relue par
  `pg_restore --list`) et la **configuration du serveur** (`config/` et `secrets/`). Sans la clé de chiffrement des codes
  TOTP et le reste de la configuration, une base restaurée serait en partie inutilisable.
- Avant chaque déploiement, une copie de plus (`avant-deploiement`). Si l'hébergeur est en panne, le déploiement continue
  avec un avertissement : la sauvegarde locale existe.
- **Non sauvegardés** : les images et vidéos (chez Cloudinary), Redis (compteurs et cache), les certificats (redemandés).

## 2. Chiffrement
`age`, à clé publique. Le serveur ne connaît que la ou les clés publiques : il chiffre, il ne peut rien relire. La clé
privée est créée sur le poste du responsable et n'est jamais copiée sur le serveur. **Perdue, toutes les sauvegardes sont
perdues** : deux copies hors du poste (gestionnaire de mots de passe, support débranché), et si possible une deuxième
paire de clés (les deux clés publiques dans `SAUVEGARDE_CLES_PUBLIQUES`).

Les sauvegardes locales d'avant déploiement restent en clair : même disque et mêmes droits (root) que la base elle-même.

## 3. Hébergeur et protection contre un serveur compromis
Backblaze B2 (Amsterdam), compartiment privé. Une clé sans droit de suppression **ne suffit pas** : le droit d'écrire
permet aussi de masquer un fichier (`b2_hide_file`), que les règles de cycle de vie effaceraient ensuite. Trois protections :
1. **Object Lock**, activé à la création du compartiment, rétention par défaut **« compliance » de 14 jours** : pendant ce
   délai, personne ne peut supprimer une sauvegarde, pas même le titulaire du compte.
2. Clé du serveur limitée à `listFiles,writeFiles` (ni lecture ni suppression) ; clé du poste limitée à
   `listFiles,readFiles`.
3. Suppression **30 jours après masquage** : un fichier masqué par un intrus reste récupérable pendant un mois.

## 4. Conservation (règles de cycle de vie, appliquées par B2)
| Préfixe | Masqué après | Supprimé après masquage |
|---|---|---|
| `prod/6h/` | 14 jours | 30 jours |
| `prod/hebdo/` | 56 jours | 30 jours |
| `prod/mensuel/` | 365 jours | 30 jours |
| `prod/avant-deploiement/` | 14 jours | 30 jours |

La première sauvegarde de chaque semaine et de chaque mois est copiée sous `hebdo/` et `mensuel/`.
La préproduction (données de démonstration) n'est pas planifiée.

## 5. Restauration
- **Test mensuel, sur le poste** : `restauration.sh tester prod` télécharge la dernière sauvegarde, la déchiffre, la
  restaure dans une base jetable, contrôle migrations et contenu, **échoue si elle a plus de 12 heures**, puis efface les
  fichiers déchiffrés.
- **Sur le serveur** : `boutique.sh restaurer prod <fichier>` restaure dans une base neuve et ne l'échange avec celle en
  service que si la restauration est complète ; l'ancienne reste sous le nom `avant_restauration`.
- **Perte possible** : jusqu'à 6 heures de commandes. Les numéros de facture émis depuis la sauvegarde seraient
  réattribués : après une restauration, les rapprocher des factures envoyées par e-mail et le signaler au comptable.
  L'archivage continu (WAL) réduirait cette perte ; reporté (voir `ENGAGEMENTS.md`).

## 6. Limites
- Essayé avec MinIO (S3) ; le protocole B2 de `rclone` n'a jamais été exécuté contre Backblaze.
- Une sauvegarde qui échoue n'avertit pas encore : alertes en 9e (`etat/sauvegarde-prod.dernier` donne la dernière réussie).
- Aucune sauvegarde du compte Cloudinary.
