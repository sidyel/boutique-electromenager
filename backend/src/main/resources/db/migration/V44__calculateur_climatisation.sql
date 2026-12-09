-- V44 — Réglages du calculateur de puissance de climatiseur (ADR 0015).
-- Facultative : NULL = valeurs par défaut du code, tant que l'équipe n'a rien modifié (CLAUDE.md règle 12).

ALTER TABLE parametres_site ADD COLUMN calculateur_climatisation jsonb;
