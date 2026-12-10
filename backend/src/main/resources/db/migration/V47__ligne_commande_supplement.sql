-- =====================================================================
-- V47 — Lien d'une ligne de supplément vers le supplément du catalogue (E2a).
--
-- Comme `prestation_id` (V46) : sert aux statistiques et interdit la suppression d'un supplément déjà vendu
-- (le libellé, le prix et la quantité restent figés sur la ligne). Colonne nullable : ajout seul, compatible avec la
-- version précédente de l'application, qui ne la connaît pas.
-- =====================================================================
ALTER TABLE ligne_commande ADD COLUMN supplement_id bigint REFERENCES supplement (id);
CREATE INDEX ix_ligne_commande_supplement ON ligne_commande (supplement_id) WHERE supplement_id IS NOT NULL;
