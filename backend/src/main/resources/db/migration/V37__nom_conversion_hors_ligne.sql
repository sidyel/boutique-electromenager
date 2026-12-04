-- Nom de l'action de conversion Google Ads « importée depuis des clics », tel qu'il est écrit dans Google Ads
-- (majuscules comprises) : repris dans le fichier d'import des ventes à la livraison.
ALTER TABLE parametres_site ADD COLUMN nom_conversion_hors_ligne varchar(100);
