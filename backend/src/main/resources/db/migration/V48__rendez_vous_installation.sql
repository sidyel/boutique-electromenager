-- =====================================================================
-- V48 — Rendez-vous d'installation (E2b).
--
-- Une commande qui contient une installation a exactement une ligne `rendez_vous` : A_FIXER tant qu'aucun créneau
-- n'est choisi, PREVU quand un créneau est réservé, ANNULE quand la commande est annulée (la place est libérée).
-- La capacité d'un créneau est celle de la zone, remplacée par une exception datée le cas échéant.
-- Ajouts seulement : la version précédente de l'application ignore ces tables.
-- =====================================================================
CREATE TABLE rendez_vous (
    id                 bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    commande_id        bigint       NOT NULL REFERENCES commande (id) ON DELETE CASCADE,
    zone_id            bigint       NOT NULL REFERENCES zone_livraison (id),
    statut             varchar(10)  NOT NULL,
    date_rdv           date,
    creneau            varchar(12),
    duree_creneaux     int          NOT NULL DEFAULT 1,
    reports_client     int          NOT NULL DEFAULT 0,
    rappel_envoye_le   timestamptz,
    relance_envoyee_le timestamptz,
    a_appeler          varchar(30),
    date_creation      timestamptz  NOT NULL,
    date_modification  timestamptz  NOT NULL,
    version            bigint       NOT NULL DEFAULT 0,
    CONSTRAINT uk_rendez_vous_commande UNIQUE (commande_id),
    CONSTRAINT ck_rendez_vous_statut CHECK (statut IN ('A_FIXER', 'PREVU', 'ANNULE')),
    CONSTRAINT ck_rendez_vous_creneau CHECK (creneau IS NULL OR creneau IN ('MATIN', 'APRES_MIDI')),
    CONSTRAINT ck_rendez_vous_duree CHECK (duree_creneaux BETWEEN 1 AND 2),
    -- Une intervention de deux créneaux occupe la journée : elle commence le matin
    CONSTRAINT ck_rendez_vous_journee CHECK (duree_creneaux = 1 OR creneau IS NULL OR creneau = 'MATIN'),
    CONSTRAINT ck_rendez_vous_prevu CHECK (statut <> 'PREVU' OR (date_rdv IS NOT NULL AND creneau IS NOT NULL))
);
CREATE INDEX ix_rendez_vous_planning ON rendez_vous (date_rdv, zone_id) WHERE statut = 'PREVU';
CREATE INDEX ix_rendez_vous_a_traiter ON rendez_vous (statut) WHERE statut = 'A_FIXER';

-- Exception datée à la capacité d'une zone : un créneau précis, ou la journée entière (creneau nul). 0 = fermé.
CREATE TABLE capacite_exception (
    id       bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    zone_id  bigint NOT NULL REFERENCES zone_livraison (id) ON DELETE CASCADE,
    date_jour date  NOT NULL,
    creneau  varchar(12),
    capacite int    NOT NULL,
    motif    varchar(200),
    CONSTRAINT ck_capacite_exception_creneau CHECK (creneau IS NULL OR creneau IN ('MATIN', 'APRES_MIDI')),
    CONSTRAINT ck_capacite_exception_valeur CHECK (capacite BETWEEN 0 AND 1000)
);
CREATE UNIQUE INDEX uk_capacite_exception ON capacite_exception (zone_id, date_jour, coalesce(creneau, ''));

-- Jours de la semaine fermés (1 = lundi … 7 = dimanche) : dimanche fermé par défaut
CREATE TABLE jour_ferme_hebdomadaire (
    jour int PRIMARY KEY,
    CONSTRAINT ck_jour_ferme_hebdomadaire CHECK (jour BETWEEN 1 AND 7)
);
INSERT INTO jour_ferme_hebdomadaire (jour) VALUES (7);

-- Jours fermés saisis dans l'administration (Tabaski, Korité, Magal… changent chaque année : rien n'est codé en dur)
CREATE TABLE jour_ferme (
    date_jour date PRIMARY KEY,
    libelle   varchar(100) NOT NULL
);

-- Capacité par défaut généreuse (nombre d'interventions par créneau et par zone)
ALTER TABLE zone_livraison ALTER COLUMN capacite_creneau SET DEFAULT 10;
UPDATE zone_livraison SET capacite_creneau = 10 WHERE capacite_creneau = 2;

-- Commandes déjà passées avec une installation : à fixer
INSERT INTO rendez_vous (commande_id, zone_id, statut, duree_creneaux, date_creation, date_modification)
SELECT c.id, c.zone_livraison_id, 'A_FIXER',
       coalesce((SELECT max(p.duree_creneaux) FROM ligne_commande l JOIN prestation p ON p.id = l.prestation_id
                  WHERE l.commande_id = c.id), 1),
       c.date_creation, c.date_creation
  FROM commande c
 WHERE c.zone_livraison_id IS NOT NULL
   AND c.statut NOT IN ('ANNULEE', 'REMBOURSEE')
   AND EXISTS (SELECT 1 FROM ligne_commande l WHERE l.commande_id = c.id AND l.type = 'PRESTATION');
