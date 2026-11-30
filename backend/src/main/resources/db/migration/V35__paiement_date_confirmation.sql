-- Date à laquelle un paiement en ligne est confirmé (argent reçu : le paiement passe à REUSSI, ou « à rembourser » s'il arrive
-- pour une commande qui ne peut plus l'accepter). Distincte de date_creation (initiation du paiement) : le tableau de bord
-- date le chiffre d'affaires encaissé à la confirmation, pas à l'initiation.
ALTER TABLE paiement ADD COLUMN date_confirmation timestamptz;

-- Paiements déjà reçus : la date du passage de la commande à « payée » si elle est connue, sinon la dernière modification.
UPDATE paiement p
   SET date_confirmation = COALESCE(
        (SELECT min(h.date_creation) FROM historique_statut_commande h
          WHERE h.commande_id = p.commande_id AND h.nouveau_statut = 'PAYEE'),
        p.date_modification)
 WHERE p.statut IN ('REUSSI', 'A_REMBOURSER', 'REMBOURSE');

CREATE INDEX ix_paiement_date_confirmation ON paiement (date_confirmation) WHERE date_confirmation IS NOT NULL;
