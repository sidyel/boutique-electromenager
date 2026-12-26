-- Contrôles de connexion coupés pour des essais en local (boutique.second-facteur.actif=false, ADR 0009 § 9) :
-- une session d'un compte interne ouverte sans code porte cette marque, recopiée à chaque renouvellement, et elle est
-- refusée dès que les contrôles sont remis. Ajout seulement (règle 12) : la version précédente ignore la colonne, et
-- toutes les sessions existantes (avec second facteur, ou de clients) gardent la valeur false.
ALTER TABLE jeton_rafraichissement ADD COLUMN sans_second_facteur boolean NOT NULL DEFAULT false;
