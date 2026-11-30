-- Retrait d'une photo SAV par l'équipe : on garde l'identifiant public du fichier pour le supprimer aussi du stockage.
-- Liste parallèle à `photos` (même ordre). Les photos déjà présentes (aucune en production) n'ont pas d'identifiant connu.
ALTER TABLE demande_sav ADD COLUMN photos_id_public jsonb NOT NULL DEFAULT '[]'::jsonb;
ALTER TABLE demande_sav ADD CONSTRAINT ck_demande_sav_photos_id CHECK (jsonb_typeof(photos_id_public) = 'array');
