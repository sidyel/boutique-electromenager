-- GTIN et MPN propres à une variante (phase 7, ADR 0011) : facultatifs, ils remplacent ceux du produit.
ALTER TABLE variante_produit
    ADD COLUMN gtin varchar(14),
    ADD COLUMN mpn  varchar(70),
    ADD CONSTRAINT ck_variante_gtin CHECK (gtin IS NULL OR gtin ~ '^[0-9]{8,14}$');

-- Un GTIN de variante n'appartient qu'à un produit (UPC à 12 chiffres et EAN avec zéro initial sont le même code).
-- La comparaison avec le GTIN porté par les produits eux-mêmes est faite par l'application (RegleGtin).
CREATE EXTENSION IF NOT EXISTS btree_gist;

ALTER TABLE variante_produit
    ADD CONSTRAINT ex_variante_gtin_un_produit
        EXCLUDE USING gist ((lpad(gtin, 14, '0')) WITH =, produit_id WITH <>) WHERE (gtin IS NOT NULL);
