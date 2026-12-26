-- Empreinte SHA-256 du fichier envoyé pour une image de produit, calculée par le serveur : un même fichier n'est pas
-- envoyé deux fois au même produit (relance d'un envoi par script, double clic). Ajout seulement (règle 12) : les médias
-- déjà en base et ceux qu'écrit la version précédente gardent une empreinte vide, que l'index ignore.
ALTER TABLE media_produit ADD COLUMN empreinte varchar(64);
-- compatibilite-ok: porte sur une colonne nouvelle et facultative que la version précédente n'écrit jamais
ALTER TABLE media_produit ADD CONSTRAINT ck_media_produit_empreinte CHECK (empreinte ~ '^[0-9a-f]{64}$');
-- Deux envois simultanés du même fichier au même produit : un seul est enregistré, l'autre est compensé (fichier retiré
-- du stockage).
-- compatibilite-ok: ne porte que sur la colonne nouvelle, vide pour toutes les lignes existantes et celles de la version précédente
CREATE UNIQUE INDEX ux_media_produit_empreinte ON media_produit (produit_id, empreinte) WHERE empreinte IS NOT NULL;
