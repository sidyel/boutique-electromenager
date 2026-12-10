-- =====================================================================
-- V45 — Lignes de commande de plusieurs natures (E2 : installation, déplacement ; E3 : packs ; E4 : devis).
--
-- ligne_commande reçoit un type : PRODUIT (comportement actuel), PRESTATION, SUPPLEMENT, FRAIS (déplacement du
-- technicien), LIBRE. La variante n'est obligatoire que pour un PRODUIT. Une ligne de service peut désigner la
-- ligne de produit qu'elle concerne (ligne_liee_id), obligatoirement de la MÊME commande (clé étrangère composite).
-- Stock, réservations, flux, retours de produits et statistiques par produit ne prennent que les lignes PRODUIT ;
-- factures, avoirs, totaux et chiffre d'affaires traitent tous les types.
--
-- Deux temps (règle 12) : cette migration n'ajoute que des colonnes à valeur par défaut et des contraintes que
-- l'ancienne version respecte (elle n'écrit que des lignes PRODUIT, avec variante). Elle doit être DÉPLOYÉE (ou être
-- la version de repli) avant toute version qui crée des lignes d'un autre type : voir docs/decisions/0016.
-- Les lignes existantes passent en PRODUIT par la valeur par défaut. Aucune ligne de facture n'est modifiée.
-- =====================================================================

ALTER TABLE ligne_commande ADD COLUMN type varchar(12) NOT NULL DEFAULT 'PRODUIT';
ALTER TABLE ligne_commande ADD COLUMN ligne_liee_id bigint;
-- Taux de TVA (points de base) figé à la commande ; NULL pour les lignes antérieures (taux de la facture)
ALTER TABLE ligne_commande ADD COLUMN taux_tva_bp integer;

-- compatibilite-ok: l'ancienne version écrit toujours une variante ; seules les nouvelles lignes de service n'en ont pas
ALTER TABLE ligne_commande ALTER COLUMN variante_id DROP NOT NULL;

-- compatibilite-ok: contraintes nouvelles que les lignes existantes (toutes PRODUIT avec variante) respectent
ALTER TABLE ligne_commande ADD CONSTRAINT ck_ligne_commande_type
    CHECK (type IN ('PRODUIT', 'PRESTATION', 'SUPPLEMENT', 'FRAIS', 'LIBRE'));
-- compatibilite-ok: variante obligatoire si et seulement si PRODUIT (les lignes existantes sont PRODUIT avec variante)
ALTER TABLE ligne_commande ADD CONSTRAINT ck_ligne_commande_variante_selon_type
    CHECK ((type = 'PRODUIT') = (variante_id IS NOT NULL));
-- compatibilite-ok: une ligne de produit n'est liée à aucune autre ; une ligne ne se désigne pas elle-même
ALTER TABLE ligne_commande ADD CONSTRAINT ck_ligne_commande_liee
    CHECK (ligne_liee_id IS NULL OR (type <> 'PRODUIT' AND ligne_liee_id <> id));
-- compatibilite-ok: contrainte de valeur sur une colonne nouvelle (NULL accepté)
ALTER TABLE ligne_commande ADD CONSTRAINT ck_ligne_commande_tva
    CHECK (taux_tva_bp IS NULL OR taux_tva_bp BETWEEN 0 AND 10000);

-- La ligne liée appartient à la même commande : clé étrangère composite (commande_id, ligne_liee_id).
-- Avec ligne_liee_id NULL, la contrainte n'est pas évaluée (MATCH SIMPLE).
-- compatibilite-ok: unicité évidente (id est déjà unique), nécessaire à la clé étrangère composite
ALTER TABLE ligne_commande ADD CONSTRAINT uk_ligne_commande_commande_id UNIQUE (commande_id, id);
-- compatibilite-ok: colonne nouvelle, toujours NULL pour l'ancienne version
ALTER TABLE ligne_commande ADD CONSTRAINT fk_ligne_commande_liee
    FOREIGN KEY (commande_id, ligne_liee_id) REFERENCES ligne_commande (commande_id, id);
CREATE INDEX ix_ligne_commande_liee ON ligne_commande (ligne_liee_id) WHERE ligne_liee_id IS NOT NULL;

-- Lignes de facture : de nouveaux types seulement (ARTICLE et LIVRAISON inchangés, aucune ligne existante touchée).
-- ARTICLE = ligne de commande PRODUIT ; la livraison reste LIVRAISON (FRAIS = déplacement du technicien).
-- compatibilite-ok: la nouvelle contrainte accepte un ensemble plus large que l'ancienne
ALTER TABLE ligne_facture ADD CONSTRAINT ck_ligne_facture_type_v45
    CHECK (type IN ('ARTICLE', 'LIVRAISON', 'PRESTATION', 'SUPPLEMENT', 'FRAIS', 'LIBRE'));
-- compatibilite-ok: remplacée par ck_ligne_facture_type_v45 (plus large) dans la même transaction
ALTER TABLE ligne_facture DROP CONSTRAINT ck_ligne_facture_type;
