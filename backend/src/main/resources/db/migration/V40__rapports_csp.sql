-- =====================================================================
-- V40 : rapports de la politique de sécurité du contenu (CSP, en observation)
-- =====================================================================
-- Des compteurs seulement : aucune adresse IP, aucun navigateur, aucune adresse de page complète (elle peut porter
-- un jeton), aucun extrait de script. Purgés après 90 jours.
CREATE TABLE rapport_csp (
    jour       date         NOT NULL,
    directive  varchar(40)  NOT NULL,
    origine    varchar(200) NOT NULL,
    page       varchar(30)  NOT NULL,
    blocage    boolean      NOT NULL,
    nombre     bigint       NOT NULL,
    dernier    timestamptz  NOT NULL,
    CONSTRAINT pk_rapport_csp PRIMARY KEY (jour, directive, origine, page, blocage),
    CONSTRAINT ck_rapport_csp_nombre CHECK (nombre > 0)
);
