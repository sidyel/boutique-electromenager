-- V30 — Écran des paramètres (phase 6e).
-- - Verrou optimiste sur la ligne unique des paramètres et sur les zones de livraison : deux administrateurs ne
--   s'écrasent jamais (409 MODIFICATION_CONCURRENTE).
-- - Seuil des meilleures ventes modifiable depuis l'admin ; NULL = valeur par défaut de la configuration
--   (boutique.accueil.seuil-meilleures-ventes).
ALTER TABLE parametres_site
    ADD COLUMN version bigint NOT NULL DEFAULT 0,
    ADD COLUMN seuil_meilleures_ventes integer,
    ADD CONSTRAINT ck_parametres_site_seuil_meilleures_ventes
        CHECK (seuil_meilleures_ventes IS NULL OR seuil_meilleures_ventes BETWEEN 1 AND 1000);

ALTER TABLE zone_livraison
    ADD COLUMN version bigint NOT NULL DEFAULT 0;
