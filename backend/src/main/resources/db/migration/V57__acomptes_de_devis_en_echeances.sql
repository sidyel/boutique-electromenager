-- E5 : l'acompte et le solde d'un devis (reglement_commande) deviennent des échéances payées. La table reglement_commande
-- et ses lignes restent en place (la version précédente les lit) ; seule la visite y reste utilisée par la nouvelle version.
-- Reprise rejouable : reglement_origine_id est unique.
INSERT INTO echeance_commande (commande_id, rang, nature, libelle, montant, date_echeance, statut, date_paiement, moyen,
                               reference, auteur_id, auteur_nom, recu_numero, reglement_origine_id)
SELECT r.commande_id,
       coalesce((SELECT max(e.rang) FROM echeance_commande e WHERE e.commande_id = r.commande_id), 0)
           + row_number() OVER (PARTITION BY r.commande_id ORDER BY r.date_reglement, r.id),
       r.nature,
       CASE r.nature WHEN 'ACOMPTE' THEN 'Acompte' ELSE 'Solde' END,
       r.montant, (r.date_reglement AT TIME ZONE 'Africa/Dakar')::date, 'PAYEE', r.date_reglement, r.moyen, r.reference,
       r.auteur_id, r.auteur_nom,
       'REC-' || extract(year FROM r.date_reglement)::int || '-' || lpad(nextval('seq_recu_paiement')::text, 6, '0'),
       r.id
  FROM reglement_commande r
 WHERE r.nature IN ('ACOMPTE', 'SOLDE')
   AND NOT EXISTS (SELECT 1 FROM echeance_commande e WHERE e.reglement_origine_id = r.id)
 ORDER BY r.date_reglement, r.id;
