-- V31 — Marketing dans le back-office (phase 6f-1).
-- Verrou optimiste sur les codes promo et les bannières : deux administrateurs ne s'écrasent jamais
-- (409 MODIFICATION_CONCURRENTE).
ALTER TABLE code_promo
    ADD COLUMN version bigint NOT NULL DEFAULT 0;

ALTER TABLE banniere
    ADD COLUMN version bigint NOT NULL DEFAULT 0;

-- Statistiques d'un code (commandes, remises) : recherche par code sur les commandes.
CREATE INDEX IF NOT EXISTS ix_commande_code_promo ON commande (code_promo) WHERE code_promo IS NOT NULL;
