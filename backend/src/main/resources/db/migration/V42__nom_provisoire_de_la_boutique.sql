-- Seconde boutique (électroménager, climatisation, froid) : le nom reste provisoire et se règle dans l'admin.
-- V5 insérait « Boutique informatique » (migration publiée, jamais modifiée). Seul ce nom d'origine est remplacé :
-- un nom déjà choisi dans l'admin est conservé.
UPDATE parametres_site SET nom_site = 'Boutique' WHERE nom_site = 'Boutique informatique';
