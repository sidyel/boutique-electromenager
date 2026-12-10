-- Date de livraison fixée par l'équipe : une fois saisie, elle remplace la date estimée (délai de la zone en jours
-- ouvrés) comme borne du créneau d'installation. Nulle = date estimée.
alter table commande add column date_livraison_prevue date;
