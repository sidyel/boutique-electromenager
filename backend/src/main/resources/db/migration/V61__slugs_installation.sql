-- Adresses des pages d'installation (/installation/{service}/{zone}) : enregistrées en base, plus recalculées à chaque
-- lecture. Un renommage garde l'ancienne adresse dans historique_slug (redirection 301), comme les produits.
-- Ajout seulement (règle 12) : colonnes nullables, remplies ici ; l'ancienne version de l'application les ignore.

CREATE FUNCTION slug_depuis_nom(texte text) RETURNS text
LANGUAGE sql IMMUTABLE AS $$
    SELECT trim(BOTH '-' FROM regexp_replace(
        lower(translate(texte,
            'àâäáãéèêëíìîïóòôöõúùûüçñÀÂÄÁÃÉÈÊËÍÌÎÏÓÒÔÖÕÚÙÛÜÇÑ',
            'aaaaaeeeeiiiiooooouuuucnaaaaaeeeeiiiiooooouuuucn')),
        '[^a-z0-9]+', '-', 'g'))
$$;

ALTER TABLE prestation ADD COLUMN slug varchar(150);
ALTER TABLE zone_livraison ADD COLUMN slug varchar(150);

-- Même valeur que l'ancien calcul à la volée (les adresses déjà publiées ne changent pas) ; deux noms identiques :
-- le plus récent reçoit l'identifiant en suffixe.
UPDATE prestation p SET slug = CASE WHEN d.rang = 1 THEN d.base ELSE d.base || '-' || p.id END
  FROM (SELECT id, coalesce(nullif(slug_depuis_nom(nom), ''), 'service') AS base,
               row_number() OVER (PARTITION BY coalesce(nullif(slug_depuis_nom(nom), ''), 'service') ORDER BY id) AS rang
          FROM prestation) d
 WHERE d.id = p.id;
UPDATE zone_livraison z SET slug = CASE WHEN d.rang = 1 THEN d.base ELSE d.base || '-' || z.id END
  FROM (SELECT id, coalesce(nullif(slug_depuis_nom(nom), ''), 'zone') AS base,
               row_number() OVER (PARTITION BY coalesce(nullif(slug_depuis_nom(nom), ''), 'zone') ORDER BY id) AS rang
          FROM zone_livraison) d
 WHERE d.id = z.id;

-- compatibilite-ok: colonne neuve, remplie ci-dessus ; l'ancienne version n'y écrit pas (le déclencheur attribue l'adresse)
CREATE UNIQUE INDEX uk_prestation_slug ON prestation (slug) WHERE slug IS NOT NULL;
-- compatibilite-ok: colonne neuve, remplie ci-dessus ; l'ancienne version n'y écrit pas (le déclencheur attribue l'adresse)
CREATE UNIQUE INDEX uk_zone_livraison_slug ON zone_livraison (slug) WHERE slug IS NOT NULL;

-- Toute insertion sans adresse (import, script SQL, ancienne version) en reçoit une.
CREATE FUNCTION attribuer_slug_installation() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    base text;
    candidat text;
    existe boolean;
BEGIN
    IF NEW.slug IS NOT NULL THEN
        RETURN NEW;
    END IF;
    base := coalesce(nullif(slug_depuis_nom(NEW.nom), ''), TG_ARGV[1]);
    candidat := base;
    EXECUTE format('SELECT EXISTS (SELECT 1 FROM %I WHERE slug = $1) OR EXISTS (SELECT 1 FROM historique_slug WHERE type_entite = $2 AND ancien_slug = $1)', TG_TABLE_NAME)
       INTO existe USING candidat, TG_ARGV[0];
    IF existe THEN
        candidat := base || '-' || NEW.id;
    END IF;
    NEW.slug := candidat;
    RETURN NEW;
END
$$;

CREATE TRIGGER tr_prestation_slug BEFORE INSERT ON prestation
    FOR EACH ROW EXECUTE FUNCTION attribuer_slug_installation('PRESTATION', 'service');
CREATE TRIGGER tr_zone_livraison_slug BEFORE INSERT ON zone_livraison
    FOR EACH ROW EXECUTE FUNCTION attribuer_slug_installation('ZONE', 'zone');

-- compatibilite-ok: contrainte plus large que la précédente (deux types de plus), sans effet sur les lignes existantes
ALTER TABLE historique_slug ADD CONSTRAINT ck_historique_slug_type_v61
    CHECK (type_entite IN ('PRODUIT', 'CATEGORIE', 'MARQUE', 'ARTICLE', 'PAGE', 'PACK', 'PRESTATION', 'ZONE'));
-- compatibilite-ok: remplacée par ck_historique_slug_type_v61 (plus large) dans la même transaction
ALTER TABLE historique_slug DROP CONSTRAINT ck_historique_slug_type_v53;
