-- Devise des valeurs envoyées aux régies : XOF, ou EUR en secours si une régie refusait le XOF (ADR 0010).
ALTER TABLE parametres_site ADD COLUMN devise_meta varchar(3) NOT NULL DEFAULT 'XOF'
    CONSTRAINT parametres_site_devise_meta_connue CHECK (devise_meta IN ('XOF', 'EUR'));
ALTER TABLE parametres_site ADD COLUMN devise_google varchar(3) NOT NULL DEFAULT 'XOF'
    CONSTRAINT parametres_site_devise_google_connue CHECK (devise_google IN ('XOF', 'EUR'));

-- Alerte quand des conversions restent en échec ; sert aussi de période minimale entre deux e-mails.
ALTER TABLE parametres_site ADD COLUMN delai_alerte_conversions_heures integer NOT NULL DEFAULT 6
    CONSTRAINT parametres_site_delai_alerte_conversions_borne CHECK (delai_alerte_conversions_heures BETWEEN 1 AND 168);

-- Heure du dernier envoi de chaque alerte périodique (au plus une par période, même après un redémarrage).
CREATE TABLE etat_alerte (
    code           varchar(50) PRIMARY KEY,
    dernier_envoi  timestamptz NOT NULL
);
