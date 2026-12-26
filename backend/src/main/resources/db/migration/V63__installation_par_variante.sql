-- Installation par variante : un climatiseur de 2,5 CV ne s'installe pas au prix d'un 1,5 CV. Ajout seulement (règle 12) :
-- la version précédente de l'application continue de fonctionner sur ce schéma (colonnes facultatives ou avec défaut).
--
-- Trois états pour une variante :
--   prestation_id null et sans_installation faux : la prestation du produit (comportement d'avant) ;
--   prestation_id renseigné : cette prestation, jamais celle du produit (même désactivée : plus d'installation alors) ;
--   sans_installation vrai : aucune installation proposée en ligne pour cette variante.
ALTER TABLE variante_produit ADD COLUMN prestation_id bigint REFERENCES prestation (id) ON DELETE RESTRICT;
ALTER TABLE variante_produit ADD COLUMN sans_installation boolean NOT NULL DEFAULT false;
-- compatibilite-ok: porte sur deux colonnes nouvelles que la version précédente n'écrit jamais (null et faux par défaut)
ALTER TABLE variante_produit ADD CONSTRAINT ck_variante_installation
    CHECK (NOT (sans_installation AND prestation_id IS NOT NULL));
CREATE INDEX ix_variante_produit_prestation ON variante_produit (prestation_id) WHERE prestation_id IS NOT NULL;

-- Plage de puissance couverte par une prestation (en CV), facultative : l'administration avertit si la puissance d'une
-- variante en sort.
ALTER TABLE prestation ADD COLUMN puissance_cv_min numeric(4, 1);
ALTER TABLE prestation ADD COLUMN puissance_cv_max numeric(4, 1);
-- compatibilite-ok: porte sur deux colonnes nouvelles et facultatives que la version précédente n'écrit jamais
ALTER TABLE prestation ADD CONSTRAINT ck_prestation_puissance
    CHECK ((puissance_cv_min IS NULL OR puissance_cv_min > 0)
       AND (puissance_cv_max IS NULL OR puissance_cv_max > 0)
       AND (puissance_cv_min IS NULL OR puissance_cv_max IS NULL OR puissance_cv_min <= puissance_cv_max));

-- Prix de l'installation vu par le client quand il l'a choisie : un changement lui est signalé avant la commande.
-- Les lignes déjà au panier reprennent le prix de la prestation du produit, celui qu'affichait la version précédente.
ALTER TABLE ligne_panier ADD COLUMN prix_installation_vu bigint;
UPDATE ligne_panier l
   SET prix_installation_vu = p.prix
  FROM variante_produit v
  JOIN produit pr ON pr.id = v.produit_id
  JOIN prestation p ON p.id = pr.prestation_id
 WHERE l.avec_installation AND v.id = l.variante_id;

-- Corrections des données de démonstration déjà appliquées : chacune ne passe qu'une fois, pour ne jamais écraser un
-- réglage fait ensuite à la main dans l'administration.
CREATE TABLE correction_demo (
    code         varchar(80) PRIMARY KEY,
    appliquee_le timestamptz NOT NULL
);
