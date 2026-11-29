-- V28 — Gestion des produits dans le back-office (6c).
--
-- 1. Verrou optimiste du produit : deux personnes qui modifient la même fiche ne s'écrasent plus en silence.
-- 2. SKU figé : une variante « déjà publiée » (active dans un produit actif, à un moment quelconque) ne change plus de SKU,
--    car il sert d'identifiant dans les flux Google et Meta, les événements publicitaires et les factures. Le drapeau est tenu
--    par des déclencheurs : il reste juste quel que soit le chemin d'écriture (application, import, script).
-- 3. Valeurs possibles d'une caractéristique de type LISTE (facultatif).

ALTER TABLE produit ADD COLUMN version bigint NOT NULL DEFAULT 0;

ALTER TABLE variante_produit ADD COLUMN deja_publiee boolean NOT NULL DEFAULT false;
UPDATE variante_produit v SET deja_publiee = true
  FROM produit p WHERE p.id = v.produit_id AND p.actif AND v.actif;

CREATE FUNCTION marquer_variante_publiee() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.actif AND NOT NEW.deja_publiee
       AND EXISTS (SELECT 1 FROM produit WHERE id = NEW.produit_id AND actif) THEN
        NEW.deja_publiee := true;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER tr_variante_publiee
    BEFORE INSERT OR UPDATE ON variante_produit
    FOR EACH ROW EXECUTE FUNCTION marquer_variante_publiee();

CREATE FUNCTION marquer_variantes_du_produit_publiees() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    UPDATE variante_produit SET deja_publiee = true
     WHERE produit_id = NEW.id AND actif AND NOT deja_publiee;
    RETURN NULL;
END;
$$;

CREATE TRIGGER tr_produit_publie
    AFTER UPDATE OF actif ON produit
    FOR EACH ROW WHEN (NEW.actif AND NOT OLD.actif)
    EXECUTE FUNCTION marquer_variantes_du_produit_publiees();

ALTER TABLE definition_caracteristique ADD COLUMN options jsonb;
ALTER TABLE definition_caracteristique ADD CONSTRAINT ck_definition_options
    CHECK (options IS NULL OR (jsonb_typeof(options) = 'array' AND type = 'LISTE'));
