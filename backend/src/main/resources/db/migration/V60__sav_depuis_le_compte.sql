-- E7 : après-vente depuis le compte client, garantie calculée, intervention SAV dans le circuit des techniciens.
--
-- Deux temps (règle 12) : rien n'est retiré. Les colonnes nouvelles sont facultatives ou ont une valeur par défaut. La
-- contrainte « un seul rendez-vous par commande » devient « un seul rendez-vous d'INSTALLATION par commande » : toutes les
-- lignes existantes sont des installations, la version précédente reste donc servie sans changement.

-- 1. Une intervention SAV est un rendez-vous (créneau, technicien, photos, attestation, caisse) rattaché à la demande
ALTER TABLE rendez_vous ADD COLUMN type varchar(12) NOT NULL DEFAULT 'INSTALLATION';
ALTER TABLE rendez_vous ADD COLUMN demande_sav_id bigint REFERENCES demande_sav (id) ON DELETE CASCADE;
-- compatibilite-ok: remplacée juste dessous par un index unique limité aux installations (lignes existantes : toutes des installations)
ALTER TABLE rendez_vous DROP CONSTRAINT uk_rendez_vous_commande;
-- compatibilite-ok: index unique équivalent pour les installations, seules lignes de la version précédente
CREATE UNIQUE INDEX uk_rendez_vous_installation ON rendez_vous (commande_id) WHERE type = 'INSTALLATION';
-- compatibilite-ok: index unique sur une colonne nouvelle, nulle pour toutes les lignes existantes
CREATE UNIQUE INDEX uk_rendez_vous_sav ON rendez_vous (demande_sav_id) WHERE demande_sav_id IS NOT NULL;
-- compatibilite-ok: contrainte sur colonnes nouvelles, valeurs par défaut conformes (INSTALLATION, sans demande)
ALTER TABLE rendez_vous ADD CONSTRAINT ck_rendez_vous_type
    CHECK ((type = 'INSTALLATION' AND demande_sav_id IS NULL) OR (type = 'SAV' AND demande_sav_id IS NOT NULL));

-- 2. Demande d'après-vente : objet, appareil, garantie constatée à l'ouverture, intervention payante, motif de refus
ALTER TABLE demande_sav ADD COLUMN objet varchar(12) NOT NULL DEFAULT 'APPAREIL';
ALTER TABLE demande_sav ADD COLUMN garantie varchar(14);
ALTER TABLE demande_sav ADD COLUMN garantie_jusqu_au date;
ALTER TABLE demande_sav ADD COLUMN payante boolean NOT NULL DEFAULT false;
ALTER TABLE demande_sav ADD COLUMN montant_estime bigint NOT NULL DEFAULT 0;
ALTER TABLE demande_sav ADD COLUMN motif_refus text;
-- Photos du client : fichiers « authentifiés » (jamais publics), envoyés directement au stockage par envoi signé
ALTER TABLE demande_sav ADD COLUMN photos_privees jsonb NOT NULL DEFAULT '[]'::jsonb;
-- compatibilite-ok: contraintes sur colonnes nouvelles, valeurs par défaut conformes
ALTER TABLE demande_sav ADD CONSTRAINT ck_demande_sav_objet CHECK (objet IN ('APPAREIL', 'INSTALLATION', 'ENTRETIEN'));
-- compatibilite-ok: contrainte sur colonne nouvelle, nulle ou valeur connue
ALTER TABLE demande_sav ADD CONSTRAINT ck_demande_sav_garantie CHECK (garantie IS NULL OR garantie IN ('FABRICANT', 'INSTALLATION', 'HORS_GARANTIE'));
-- compatibilite-ok: contrainte sur colonne nouvelle, valeur par défaut conforme
ALTER TABLE demande_sav ADD CONSTRAINT ck_demande_sav_photos_privees
    CHECK (jsonb_typeof(photos_privees) = 'array' AND jsonb_array_length(photos_privees) <= 10);

-- Nouveau statut « planifiée » : une intervention est prévue
-- compatibilite-ok: élargissement : un statut de plus, aucune valeur retirée
ALTER TABLE demande_sav DROP CONSTRAINT ck_demande_sav_statut;
-- compatibilite-ok: même contrainte avec un statut de plus
ALTER TABLE demande_sav ADD CONSTRAINT ck_demande_sav_statut
    CHECK (statut IN ('OUVERTE', 'PLANIFIEE', 'EN_COURS', 'EN_ATTENTE_CLIENT', 'RESOLUE', 'REFUSEE'));

-- 3. Une intervention SAV payante est encaissée par le technicien (caisse)
-- compatibilite-ok: élargissement : une nature de plus, aucune valeur retirée
ALTER TABLE encaissement_technicien DROP CONSTRAINT ck_encaissement_technicien_nature;
-- compatibilite-ok: même contrainte avec une nature de plus
ALTER TABLE encaissement_technicien ADD CONSTRAINT ck_encaissement_technicien_nature
    CHECK (nature IN ('COMMANDE', 'SUPPLEMENTS', 'SAV'));
