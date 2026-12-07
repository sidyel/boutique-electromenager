-- =====================================================================
-- V41 : nombre d'e-mails envoyés par jour, pour prévenir avant d'atteindre le quota du fournisseur
-- =====================================================================
CREATE TABLE email_envoye_jour (
    jour    date    PRIMARY KEY,
    nombre  integer NOT NULL,
    CONSTRAINT ck_email_envoye_jour_nombre CHECK (nombre > 0)
);
