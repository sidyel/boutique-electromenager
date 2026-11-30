-- V32 — Articles et pages dans le back-office (phase 6f-2).
-- - Verrou optimiste (409 MODIFICATION_CONCURRENTE) sur les articles et les pages.
-- - Une page peut être en brouillon (non publiée : 404 pour le public) et marquée « à faire relire par un juriste »
--   (modèle de départ des pages légales : sa publication demande une confirmation explicite).
-- - L'ancien slug d'une page ou d'un article répond par une redirection 301 (historique_slug).
ALTER TABLE article
    ADD COLUMN version bigint NOT NULL DEFAULT 0,
    ADD COLUMN image_couverture_id_public varchar(255);

ALTER TABLE page_statique
    ADD COLUMN version bigint NOT NULL DEFAULT 0,
    ADD COLUMN publiee boolean NOT NULL DEFAULT true,
    ADD COLUMN a_relire boolean NOT NULL DEFAULT false;

ALTER TABLE historique_slug DROP CONSTRAINT ck_historique_slug_type;
ALTER TABLE historique_slug
    ADD CONSTRAINT ck_historique_slug_type CHECK (type_entite IN ('PRODUIT', 'CATEGORIE', 'MARQUE', 'ARTICLE', 'PAGE'));
