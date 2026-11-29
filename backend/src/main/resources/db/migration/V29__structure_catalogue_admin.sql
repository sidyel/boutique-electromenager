-- V29 — Structure du catalogue dans le back-office (6d) : catégories, marques, définitions de caractéristiques, collections.
--
-- 1. Verrou optimiste : deux personnes qui modifient la même catégorie, marque, définition ou collection ne s'écrasent plus
--    en silence (409 MODIFICATION_CONCURRENTE), comme pour les produits depuis la 6c.
-- 2. Identifiants Cloudinary des images envoyées depuis l'administration : l'ancienne image est supprimée du stockage quand elle
--    est remplacée ou retirée. Les images de démonstration (URL sans identifiant) restent sans identifiant : rien à supprimer.

ALTER TABLE categorie ADD COLUMN version bigint NOT NULL DEFAULT 0;
ALTER TABLE marque ADD COLUMN version bigint NOT NULL DEFAULT 0;
ALTER TABLE definition_caracteristique ADD COLUMN version bigint NOT NULL DEFAULT 0;
ALTER TABLE collection ADD COLUMN version bigint NOT NULL DEFAULT 0;

ALTER TABLE categorie ADD COLUMN image_id_public varchar(200);
ALTER TABLE categorie ADD COLUMN banniere_id_public varchar(200);
ALTER TABLE marque ADD COLUMN logo_id_public varchar(200);
