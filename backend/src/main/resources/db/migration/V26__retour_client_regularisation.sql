-- V26 — Retour client et régularisation des écarts d'encaissement (phase 6b, suite).
--
-- Montant à rendre au client pour un paiement en ligne : un retour partiel crédite quelques lignes seulement, le
-- paiement passe à « à rembourser » mais le montant à rendre n'est pas celui du paiement entier. Null : tout le
-- montant du paiement (paiements reçus en double ou sans vente).
ALTER TABLE paiement
    ADD COLUMN montant_a_rembourser bigint,
    ADD CONSTRAINT ck_paiement_montant_a_rembourser CHECK (montant_a_rembourser IS NULL OR montant_a_rembourser >= 0);

-- Liste et export des pièces comptables par période.
CREATE INDEX ix_facture_date_emission ON facture (date_emission DESC);
CREATE INDEX ix_avoir_date_emission ON avoir (date_emission DESC);
