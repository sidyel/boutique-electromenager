# ADR 0015 — Calculateur de puissance de climatiseur

- Statut : accepté (phase E1). **Coefficients à valider par un technicien avant l'ouverture.**
- Page : `/quelle-puissance-climatiseur`

## Contexte
Le client connaît sa pièce, pas les BTU. Le cahier électroménager (§3.3) demande une page publique, indexable,
utilisable sur téléphone, qui conseille une puissance et mène aux climatiseurs correspondants.

## Formule

```
BTU = surface (m²) × hauteur (m) × 200 × ensoleillement × usage (× toiture)
      + 600 × (personnes au-delà de 2)
```

| Coefficient | Valeur par défaut |
|---|---|
| BTU par m³ | 200 |
| Peu de soleil / soleil moyen / plein soleil | 0,90 / 1,00 / 1,15 |
| Chambre / salon et bureau / commerce | 1,00 / 1,10 / 1,20 |
| Sous la toiture ou au dernier étage (dalle en béton ou tôles) | 1,25 |
| Personnes déjà comptées / BTU par personne en plus | 2 / 600 |
| Tolérance au-dessus d'un palier | 5 % |

La puissance conseillée est le **plus petit palier** qui couvre le besoin, tolérance comprise :

| CV | 1 | 1,5 | 2 | 2,5 | 3 | 4 | 5 | 6 |
|---|---|---|---|---|---|---|---|---|
| BTU | 9 000 | 12 000 | 18 000 | 24 000 | 30 000 | 36 000 | 48 000 | 60 000 |

Au-delà du dernier palier, aucune puissance n'est proposée : la page invite à nous contacter.

Exemple : 20 m², 2,7 m, soleil moyen, chambre, 2 personnes → 10 800 BTU → **1,5 CV**.
Même pièce sous la toiture → 13 500 BTU → **2 CV**.

La correspondance CV / BTU est celle d'usage dans le commerce ; elle varie d'un fabricant à l'autre.

## Décisions
- **Calcul dans le navigateur** : réponse immédiate, aucun appel par saisie, rien d'enregistré sur le client.
  La formule est dans `calcul-puissance.ts`, testée dans `calcul-puissance.spec.ts`.
- **Coefficients et paliers réglables** (Paramètres → Calculateur de puissance, rôles ADMIN et SUPER_ADMIN), stockés
  en `jsonb` sur `parametres_site` (V44) ; vides, les valeurs ci-dessus s'appliquent. Chaque modification est journalisée.
- **Les coefficients de la formule sont réglables, pas sa forme** : la changer demande du code et cette ADR.
- **Le guide sous le calculateur est un article** modifiable dans l'admin, désigné par son adresse dans les réglages.
- Le résultat mène à `/categorie/climatiseurs?f.puissance_cv=…` : la valeur en CV d'un palier doit être écrite
  exactement comme l'option de la caractéristique `puissance_cv` (« 1,5 »).
- Le slug `quelle-puissance-climatiseur` est réservé (aucune page de contenu ne peut le prendre).

## Limites
- Estimation indicative, annoncée comme telle sur la page : isolation, vitrage, appareils qui chauffent et climat de
  la région ne sont pas pris en compte.
- Le guide est aussi lisible à son adresse `/blog/…` : deux pages portent ce texte. À revoir si Google hésite entre
  les deux (adresse canonique de l'article vers le calculateur, ou texte distinct).
