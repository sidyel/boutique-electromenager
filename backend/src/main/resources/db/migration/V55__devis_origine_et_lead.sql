-- E4 : origine publicitaire des demandes de devis, identifiants de clic Google d'iOS, Lead dans le journal des conversions.
-- Ajouts et assouplissement seulement : la version précédente de l'application continue de fonctionner.

ALTER TABLE commande ADD COLUMN gbraid varchar(255);
ALTER TABLE commande ADD COLUMN wbraid varchar(255);

-- Origine marketing de la demande (identifiants publicitaires seulement avec consentement), reprise par la commande
ALTER TABLE demande_devis ADD COLUMN origine jsonb;

-- Une ligne du journal concerne une commande (Purchase) ou une demande de devis (Lead)
ALTER TABLE journal_conversion ADD COLUMN demande_devis_id bigint REFERENCES demande_devis (id) ON DELETE CASCADE;
-- compatibilite-ok: assouplissement : l'ancienne version renseigne toujours la commande et ignore les lignes sans elle
ALTER TABLE journal_conversion ALTER COLUMN commande_id DROP NOT NULL;
-- compatibilite-ok: l'ancienne version renseigne toujours commande_id, la contrainte est donc respectée
ALTER TABLE journal_conversion ADD CONSTRAINT ck_journal_conversion_objet
    CHECK (commande_id IS NOT NULL OR demande_devis_id IS NOT NULL);
CREATE INDEX ix_journal_conversion_demande ON journal_conversion (demande_devis_id) WHERE demande_devis_id IS NOT NULL;
