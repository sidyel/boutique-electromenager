-- 6b : motif d'annulation structuré (statistiques), message WhatsApp de confirmation et destinataires des nouvelles commandes.

ALTER TABLE commande
    ADD COLUMN motif_annulation varchar(30),
    ADD COLUMN precision_annulation varchar(500),
    ADD CONSTRAINT ck_commande_motif_annulation CHECK (motif_annulation IS NULL OR motif_annulation IN
        ('CLIENT_INJOIGNABLE', 'FAUX_NUMERO', 'CLIENT_A_ANNULE', 'RUPTURE', 'DELAI_DEPASSE', 'AUTRE'));

-- Annulations déjà faites : les commandes expirées automatiquement portent le motif DELAI_DEPASSE
UPDATE commande c SET motif_annulation = 'DELAI_DEPASSE'
 WHERE c.statut = 'ANNULEE'
   AND EXISTS (SELECT 1 FROM historique_statut_commande h
                WHERE h.commande_id = c.id AND h.nouveau_statut = 'ANNULEE' AND h.auteur = 'SYSTEME');

CREATE INDEX ix_commande_statut_date ON commande (statut, date_modification);

ALTER TABLE parametres_site
    ADD COLUMN message_whatsapp_confirmation varchar(500) NOT NULL
        DEFAULT 'Bonjour, ici [nom du site], nous vous contactons pour confirmer votre commande n° [numero].',
    ADD COLUMN emails_nouvelles_commandes varchar(1000) NOT NULL DEFAULT '';
