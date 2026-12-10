# Garde de repli (ADR 0016 et 0017), chargée par deployer.sh. Un retour arrière ne restaure pas la base : une version qui
# ne sait pas lire ce qui s'y trouve ne doit jamais être remise en service.
#
# Fournis par l'appelant : $RACINE, erreur(), requete_base <environnement> <SQL> (une valeur, « t » ou « f »).

# palier|ce qui l'exige|requête qui répond « t » quand de telles données existent
PALIERS_REPLI=(
  "45|des lignes de commande autres que des produits|select exists(select 1 from ligne_commande where type <> 'PRODUIT')"
  "50|des comptes technicien ou des factures complémentaires|select exists(select 1 from utilisateur where role = 'TECHNICIEN') or exists(select 1 from facture where complementaire)"
)

# Dernière migration d'une version, lue dans le dépôt du serveur
migration_max() { # $1 = commit
  git -C "$RACINE/depot.git" ls-tree --name-only "$1" backend/src/main/resources/db/migration/ 2>/dev/null \
    | sed -n 's#.*/V\([0-9][0-9]*\)__.*#\1#p' | sort -n | tail -n 1
}

verifier_repli() { # $1 = preprod|prod, $2 = commit à mettre en service
  local nom="$1" cible="$2" maximum palier libelle requete appliquee
  maximum="$(migration_max "$cible")"
  [ -n "$maximum" ] || erreur "migrations de la version $cible illisibles : rien n'a été fait."
  # Base encore vide (premier déploiement) : rien à protéger
  appliquee="$(requete_base "$nom" "select to_regclass('flyway_schema_history') is not null")" \
    || erreur "base de « $nom » illisible : rien n'a été fait."
  [ "$appliquee" = t ] || return 0
  for palier in "${PALIERS_REPLI[@]}"; do
    IFS='|' read -r palier libelle requete <<<"$palier"
    [ "$maximum" -lt "$palier" ] || continue
    appliquee="$(requete_base "$nom" "select exists(select 1 from flyway_schema_history where version = '$palier' and success)")" \
      || erreur "base de « $nom » illisible : rien n'a été fait."
    [ "$appliquee" = t ] || continue
    appliquee="$(requete_base "$nom" "$requete")" || erreur "base de « $nom » illisible : rien n'a été fait."
    [ "$appliquee" != t ] || erreur "la version $cible (migrations jusqu'à V$maximum) ne sait pas lire $libelle présents dans la base (il faut V$palier au moins) : rien n'a été fait."
  done
}
