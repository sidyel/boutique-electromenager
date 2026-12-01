-- Phase 7a : consentement publicitaire du visiteur AU MOMENT de la commande.
-- Les conversions envoyées plus tard (API Conversions de Meta à la livraison) ne partent que si le visiteur
-- avait accepté la publicité quand il a commandé. Les commandes existantes : pas de consentement connu = faux.
ALTER TABLE commande ADD COLUMN consentement_publicitaire boolean NOT NULL DEFAULT false;
