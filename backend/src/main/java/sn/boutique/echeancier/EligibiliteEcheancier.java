package sn.boutique.echeancier;

import java.util.List;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/** Quels produits et quelles catégories sont exclus du paiement en plusieurs fois (tout est permis par défaut). */
@Service
@RequiredArgsConstructor
public class EligibiliteEcheancier {

    public record Choix(boolean autorise) {
    }

    public record Element(long id, String nom, boolean autorise) {
    }

    /** Toutes les catégories avec leur réglage, et les seuls produits exclus. */
    public record Vue(List<Element> categories, List<Element> produitsExclus) {
    }

    private final JdbcClient jdbc;
    private final JournalAdministration journal;

    @Transactional(readOnly = true)
    public Vue lire() {
        List<Element> categories = jdbc.sql("select id, nom, paiement_fractionne from categorie order by nom")
                .query((rs, i) -> new Element(rs.getLong(1), rs.getString(2), rs.getBoolean(3))).list();
        List<Element> produits = jdbc.sql("select id, nom, paiement_fractionne from produit where not paiement_fractionne order by nom")
                .query((rs, i) -> new Element(rs.getLong(1), rs.getString(2), rs.getBoolean(3))).list();
        return new Vue(categories, produits);
    }

    @Transactional
    public Vue categorie(long id, boolean autorise) {
        modifier("categorie", id, autorise);
        return lire();
    }

    @Transactional
    public Vue produit(long id, boolean autorise) {
        modifier("produit", id, autorise);
        return lire();
    }

    private void modifier(String table, long id, boolean autorise) {
        int lignes = jdbc.sql("update " + table + " set paiement_fractionne = :a where id = :i")
                .param("a", autorise).param("i", id).update();
        if (lignes == 0) {
            throw new RessourceIntrouvableException(table, id);
        }
        journal.enregistrer("ELIGIBILITE_PAIEMENT_FRACTIONNE", table, id, null, Map.of("autorise", autorise));
    }
}
