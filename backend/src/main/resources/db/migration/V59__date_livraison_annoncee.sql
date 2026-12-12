-- E7 : date de livraison déjà annoncée au client (e-mail), pour ne le prévenir que lorsqu'elle est fixée ou qu'elle change.
-- La date prévue elle-même n'est pas stockée quand elle est estimée : délai de la zone à partir de la confirmation.
-- Colonne nouvelle et facultative, que la version précédente n'écrit jamais.
alter table commande add column date_livraison_annoncee date;
