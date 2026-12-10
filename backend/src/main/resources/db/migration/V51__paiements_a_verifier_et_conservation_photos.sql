-- =====================================================================
-- V51 — Retours E2c : numéros marchands de la boutique, rapprochement des paiements mobiles déclarés par les
-- techniciens, durée de conservation des photos d'intervention. Ajouts seulement (règle 12).
-- =====================================================================

-- Seuls numéros affichés au technicien : un paiement sur un numéro personnel est interdit
ALTER TABLE parametres_site ADD COLUMN numero_marchand_wave varchar(30);
ALTER TABLE parametres_site ADD COLUMN numero_marchand_orange_money varchar(30);
-- Au-delà, les photos sont supprimées du stockage puis de la base (durée à confirmer par l'avocat)
ALTER TABLE parametres_site ADD COLUMN conservation_photos_mois integer NOT NULL DEFAULT 24
    CONSTRAINT ck_conservation_photos CHECK (conservation_photos_mois BETWEEN 1 AND 120);

-- Un encaissement autre qu'en espèces reste « à vérifier » tant que l'administration ne l'a pas retrouvé sur le compte
-- marchand
ALTER TABLE encaissement_technicien ADD COLUMN rapproche_le timestamptz;
ALTER TABLE encaissement_technicien ADD COLUMN rapproche_par_id bigint REFERENCES utilisateur (id);
ALTER TABLE encaissement_technicien ADD COLUMN reference_marchand varchar(80);
