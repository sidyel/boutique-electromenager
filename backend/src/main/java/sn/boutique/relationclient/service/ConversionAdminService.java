package sn.boutique.relationclient.service;

import java.util.List;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.noyau.erreur.ParametreInvalideException;
import sn.boutique.relationclient.dto.RelationClient.ConversionLigne;
import sn.boutique.relationclient.dto.RelationClient.PageConversions;
import sn.boutique.relationclient.dto.RelationClient.ResumeConversions;

/**
 * Journal des conversions envoyées côté serveur (API Conversions Meta, Google Ads) : <strong>lecture seule</strong>. Aucune
 * action de renvoi ici : la reprise est automatique (délai croissant) et gérée par la tâche d'envoi. La réponse brute de la
 * plateforme est tronquée à l'affichage (diagnostic).
 */
@Service
@RequiredArgsConstructor
public class ConversionAdminService {

    private static final Set<String> STATUTS = Set.of("EN_ATTENTE", "ENVOYEE", "ECHOUEE", "ABANDONNEE");
    private static final Set<String> PLATEFORMES = Set.of("META", "GOOGLE_ADS");
    private static final int TAILLE_MAX = 100;
    private static final int REPONSE_MAX = 500;

    private final JdbcClient jdbc;

    @Transactional(readOnly = true)
    public PageConversions lister(String statut, String plateforme, int page, int taille) {
        if (taille < 1 || taille > TAILLE_MAX || page < 1) {
            throw new ParametreInvalideException("page", "Page ou taille hors limites.");
        }
        String s = vide(statut);
        String p = vide(plateforme);
        if (s != null && !STATUTS.contains(s)) {
            throw new ParametreInvalideException("statut", "Statut inconnu : " + s);
        }
        if (p != null && !PLATEFORMES.contains(p)) {
            throw new ParametreInvalideException("plateforme", "Plateforme inconnue : " + p);
        }
        String where = " where (cast(:s as varchar) is null or j.statut = :s) and (cast(:p as varchar) is null or j.plateforme = :p)";
        long total = jdbc.sql("select count(*) from journal_conversion j" + where).param("s", s).param("p", p).query(Long.class).single();
        List<ConversionLigne> lignes = jdbc.sql("""
                        select j.id, coalesce(c.numero, d.reference) as numero, j.plateforme, j.evenement, j.id_evenement, j.statut, j.nombre_tentatives,
                               j.prochaine_tentative, j.reponse, j.date_creation, j.date_modification
                          from journal_conversion j
                          left join commande c on c.id = j.commande_id
                          left join demande_devis d on d.id = j.demande_devis_id
                        """ + where + " order by j.date_creation desc, j.id desc limit :taille offset :decalage")
                .param("s", s).param("p", p).param("taille", taille).param("decalage", (long) (page - 1) * taille)
                .query((rs, i) -> {
                    var prochaine = rs.getTimestamp("prochaine_tentative");
                    String reponse = rs.getString("reponse");
                    return new ConversionLigne(rs.getLong("id"), rs.getString("numero"), rs.getString("plateforme"),
                            rs.getString("evenement"), rs.getString("id_evenement"), rs.getString("statut"),
                            rs.getInt("nombre_tentatives"), prochaine == null ? null : prochaine.toInstant(),
                            reponse != null && reponse.length() > REPONSE_MAX ? reponse.substring(0, REPONSE_MAX) + "…" : reponse,
                            rs.getTimestamp("date_creation").toInstant(), rs.getTimestamp("date_modification").toInstant());
                }).list();
        ResumeConversions resume = jdbc.sql("""
                        select count(*) filter (where statut = 'EN_ATTENTE'), count(*) filter (where statut = 'ENVOYEE'),
                               count(*) filter (where statut = 'ECHOUEE'), count(*) filter (where statut = 'ABANDONNEE')
                          from journal_conversion
                        """)
                .query((rs, i) -> new ResumeConversions(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4))).single();
        return new PageConversions(lignes, page, taille, total, (int) ((total + taille - 1) / taille), resume);
    }

    private static String vide(String texte) {
        return texte == null || texte.isBlank() || texte.equals("TOUS") ? null : texte.strip();
    }
}
