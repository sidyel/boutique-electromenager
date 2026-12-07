package sn.boutique.media;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Toutes les valeurs de la base qui citent un fichier du dossier de l'environnement (idPublic ou URL). La liste des
 * colonnes n'est pas écrite à la main : <strong>toutes</strong> les colonnes de texte et JSON sont lues, pour qu'une
 * colonne ajoutée plus tard (ou une image placée dans le texte d'un article) ne soit jamais oubliée, ce qui ferait
 * supprimer un fichier affiché sur le site.
 */
@Component
@RequiredArgsConstructor
public class ReferencesMedias {

    /** Tables qui citent un fichier sans l'afficher : traces et listes de travail du nettoyage lui-même. */
    private static final Set<String> IGNOREES = Set.of("media_orphelin", "signature_envoi_video",
            "journal_administration", "flyway_schema_history");

    private final JdbcClient jdbc;

    private record Colonne(String table, String nom) {
    }

    @Transactional(readOnly = true)
    public List<String> citant(String prefixe) {
        List<Colonne> colonnes = jdbc.sql("""
                        select c.table_name, c.column_name
                          from information_schema.columns c
                          join information_schema.tables t using (table_schema, table_name)
                         where c.table_schema = current_schema() and t.table_type = 'BASE TABLE'
                           and c.data_type in ('character varying', 'character', 'text', 'json', 'jsonb', 'ARRAY')""")
                .query((ligne, numero) -> new Colonne(ligne.getString(1), ligne.getString(2)))
                .list();
        String motif = "%" + prefixe.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        List<String> valeurs = new ArrayList<>();
        for (Colonne colonne : colonnes) {
            if (IGNOREES.contains(colonne.table())) {
                continue;
            }
            // Noms lus dans le catalogue de PostgreSQL (jamais saisis), entre guillemets
            String nom = '"' + colonne.nom() + '"';
            valeurs.addAll(jdbc.sql("select " + nom + "::text from \"" + colonne.table() + "\" where " + nom
                            + "::text like :motif")
                    .param("motif", motif)
                    .query(String.class)
                    .list());
        }
        return valeurs;
    }
}
