-- V43 — Classe de livraison (cahier électroménager §3.2). Les frais de livraison s'en serviront en E6.
--
-- Facultative en base (la version précédente de l'application ne la connaît pas, CLAUDE.md règle 12), mais exigée par
-- l'application pour publier : sans valeur par défaut, un oubli se voit au lieu de fausser les frais en silence.
-- La variante, si elle est renseignée, remplace la classe du produit.

ALTER TABLE produit ADD COLUMN classe_livraison varchar(20);
-- compatibilite-ok: colonne nouvelle et facultative, que la version précédente n'écrit jamais (NULL accepté)
ALTER TABLE produit ADD CONSTRAINT ck_produit_classe_livraison
    CHECK (classe_livraison IN ('PETIT', 'MOYEN', 'VOLUMINEUX', 'TRES_VOLUMINEUX'));

ALTER TABLE variante_produit ADD COLUMN classe_livraison varchar(20);
-- compatibilite-ok: colonne nouvelle et facultative, que la version précédente n'écrit jamais (NULL accepté)
ALTER TABLE variante_produit ADD CONSTRAINT ck_variante_classe_livraison
    CHECK (classe_livraison IN ('PETIT', 'MOYEN', 'VOLUMINEUX', 'TRES_VOLUMINEUX'));
