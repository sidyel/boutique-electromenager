-- Vente « sur commande » (phase C) : un appareil absent du stock se commande, l'équipe vérifie chez le fournisseur, puis
-- le client verse un acompte. Uniquement des ajouts (colonnes avec valeur par défaut ou vides) : la version précédente
-- de l'application les ignore. Tout est coupé par défaut (interrupteur du site désactivé, variantes non cochées).

-- 1. Variante : vendue sur commande quand le stock manque, avec un délai de 1 à 90 jours après l'acompte
ALTER TABLE variante_produit ADD COLUMN sur_commande boolean NOT NULL DEFAULT false;
ALTER TABLE variante_produit ADD COLUMN delai_sur_commande_jours integer;
-- compatibilite-ok: contrainte sur une colonne nouvelle, nulle pour toutes les lignes existantes
ALTER TABLE variante_produit ADD CONSTRAINT ck_variante_delai_sur_commande CHECK (delai_sur_commande_jours BETWEEN 1 AND 90);
-- compatibilite-ok: colonnes nouvelles ; la version précédente laisse sur_commande à faux, toujours conforme
ALTER TABLE variante_produit ADD CONSTRAINT ck_variante_sur_commande_delai
    CHECK (NOT sur_commande OR delai_sur_commande_jours IS NOT NULL);

-- 2. Réglages du site : interrupteur général (coupé), acompte propre à ces commandes, délais, quantité par ligne
ALTER TABLE parametres_site ADD COLUMN vente_sur_commande_active boolean NOT NULL DEFAULT false;
ALTER TABLE parametres_site ADD COLUMN sur_commande_acompte_pourcent integer NOT NULL DEFAULT 50;
ALTER TABLE parametres_site ADD COLUMN sur_commande_delai_verification_heures integer NOT NULL DEFAULT 24;
ALTER TABLE parametres_site ADD COLUMN sur_commande_delai_acompte_heures integer NOT NULL DEFAULT 48;
ALTER TABLE parametres_site ADD COLUMN sur_commande_delai_annulation_heures integer NOT NULL DEFAULT 24;
ALTER TABLE parametres_site ADD COLUMN sur_commande_quantite_max integer NOT NULL DEFAULT 2;
-- compatibilite-ok: contrainte sur des colonnes nouvelles, valeurs par défaut conformes, jamais écrites par la version précédente
ALTER TABLE parametres_site ADD CONSTRAINT ck_parametres_site_sur_commande CHECK (
    sur_commande_acompte_pourcent BETWEEN 1 AND 100
    AND sur_commande_delai_verification_heures BETWEEN 1 AND 168
    AND sur_commande_delai_acompte_heures BETWEEN 1 AND 240
    AND sur_commande_delai_annulation_heures BETWEEN 1 AND 168
    AND sur_commande_quantite_max BETWEEN 1 AND 99);

-- 3. Commande : étape du parcours sur commande (vide pour toutes les autres commandes) et ses dates
ALTER TABLE commande ADD COLUMN sur_commande_etape varchar(20);
ALTER TABLE commande ADD COLUMN sur_commande_paiement_complet boolean NOT NULL DEFAULT false;
ALTER TABLE commande ADD COLUMN sur_commande_alerte_le timestamptz;
ALTER TABLE commande ADD COLUMN sur_commande_verifiee_le timestamptz;
ALTER TABLE commande ADD COLUMN acompte_demande_le timestamptz;
ALTER TABLE commande ADD COLUMN acompte_limite_le timestamptz;
ALTER TABLE commande ADD COLUMN acompte_limite_prevenu_le timestamptz;
ALTER TABLE commande ADD COLUMN paiement_a_verifier_le timestamptz;
ALTER TABLE commande ADD COLUMN paiement_a_verifier_par varchar(120);
ALTER TABLE commande ADD COLUMN paiement_declare_reference varchar(80);
ALTER TABLE commande ADD COLUMN annulation_demandee_le timestamptz;
-- compatibilite-ok: contrainte sur une colonne nouvelle, nulle pour toutes les lignes existantes et pour la version précédente
ALTER TABLE commande ADD CONSTRAINT ck_commande_sur_commande_etape
    CHECK (sur_commande_etape IN ('A_VERIFIER', 'ACOMPTE_DEMANDE', 'ACOMPTE_RECU'));
CREATE INDEX ix_commande_sur_commande ON commande (sur_commande_etape) WHERE sur_commande_etape IS NOT NULL;

-- 4. Ligne : sur commande, délai promis figé, et ce que voit seulement l'administration (prix d'achat, fournisseur)
ALTER TABLE ligne_commande ADD COLUMN sur_commande boolean NOT NULL DEFAULT false;
ALTER TABLE ligne_commande ADD COLUMN delai_sur_commande_jours integer;
ALTER TABLE ligne_commande ADD COLUMN prix_achat bigint;
ALTER TABLE ligne_commande ADD COLUMN fournisseur varchar(120);
-- compatibilite-ok: contrainte sur une colonne nouvelle, nulle pour toutes les lignes existantes
ALTER TABLE ligne_commande ADD CONSTRAINT ck_ligne_commande_prix_achat CHECK (prix_achat IS NULL OR prix_achat >= 0);
-- compatibilite-ok: contrainte sur une colonne nouvelle, nulle pour toutes les lignes existantes
ALTER TABLE ligne_commande ADD CONSTRAINT ck_ligne_commande_delai_sur_commande CHECK (delai_sur_commande_jours BETWEEN 1 AND 90);
