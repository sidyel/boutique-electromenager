package sn.boutique.stock.service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.catalogue.evenement.DonneesPubliquesModifiees;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;
import sn.boutique.stock.dto.StockAdmin.Ligne;
import sn.boutique.stock.dto.StockAdmin.Mouvement;
import sn.boutique.stock.dto.StockAdmin.Page;
import sn.boutique.stock.dto.StockAdmin.PageMouvements;
import sn.boutique.stock.dto.StockAdmin.Resultat;
import sn.boutique.stock.modele.TypeMouvementStock;

/**
 * Stock géré par mouvements (6d) : réception, ajustement motivé, inventaire. Jamais d'écriture directe du stock.
 * <ul>
 *   <li><strong>Atomicité</strong> : chaque opération est un seul {@code UPDATE} conditionnel (le stock ne devient jamais
 *       négatif), qui prend le verrou de la ligne comme les réservations de commande : aucune des deux ne perd de mise à
 *       jour, et la variante n'est jamais lue puis réécrite.</li>
 *   <li><strong>Inventaire</strong> : on compte ce qui est sur l'étagère ; or le stock vendable est déjà diminué des
 *       commandes en cours (réservées, pas encore expédiées), dont les articles sont encore là. Cible vendable = quantité
 *       comptée − réservé ; l'écart enregistré est calculé sous verrou, pas depuis un chiffre lu plus tôt par l'écran.</li>
 *   <li>Chaque mouvement est immuable (déclencheur en base) et journalisé avec son auteur.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class StockAdminService {

    /** Statuts dont les articles sont réservés mais pas encore partis (ADR 0008). */
    private static final String STATUTS_RESERVANTS =
            "'EN_ATTENTE_PAIEMENT','EN_ATTENTE_CONFIRMATION','CONFIRMEE','PAYEE','EN_PREPARATION'";
    private static final int TAILLE_MAX = 100;

    private static final String SELECT_LIGNE = """
            select v.id as variante_id, p.id as produit_id, p.nom as produit, p.slug, v.libelle, v.sku, coalesce(v.gtin, p.gtin) as gtin,
                   v.stock, v.seuil_alerte, v.actif,
                   -- type-ligne: produit
                   coalesce((select sum(l.quantite) from ligne_commande l join commande c on c.id = l.commande_id
                              where l.variante_id = v.id and l.type = 'PRODUIT' and c.statut in (""" + STATUTS_RESERVANTS + """
            )), 0) as reserve
              from variante_produit v join produit p on p.id = v.produit_id
            """;

    private final JdbcClient jdbc;
    private final ApplicationEventPublisher evenements;
    private final Clock horloge;

    // ---------------------------------------------------------------------------------------------- lecture

    /**
     * @param filtre {@code tous}, {@code faible} (stock au plus égal au seuil, ruptures comprises) ou {@code rupture}
     * @param q      nom du produit, SKU ou code-barres
     */
    @Transactional(readOnly = true)
    public Page lister(String q, String filtre, int page, int taille) {
        int t = Math.max(1, Math.min(taille, TAILLE_MAX));
        int p = Math.max(0, page);
        String condition = switch (filtre == null ? "tous" : filtre) {
            case "rupture" -> " and v.stock = 0";
            case "faible" -> " and v.stock <= v.seuil_alerte";
            case "tous" -> "";
            default -> throw new RegleMetierException("FILTRE_INVALIDE", "Filtre inconnu : tous, faible ou rupture.");
        };
        String motif = motifLike(q);
        String recherche = motif == null ? "" : " and (p.nom ilike :motif escape '\\' or v.sku ilike :motif escape '\\' or coalesce(v.gtin, p.gtin) = :code or v.libelle ilike :motif escape '\\')";
        String from = " from variante_produit v join produit p on p.id = v.produit_id where p.date_retrait is null" + condition + recherche;

        var comptage = jdbc.sql("select count(*)" + from);
        var lecture = jdbc.sql(SELECT_LIGNE + " where p.date_retrait is null" + condition + recherche
                + " order by (v.stock = 0) desc, (v.stock <= v.seuil_alerte) desc, p.nom, v.sku limit :taille offset :decalage");
        if (motif != null) {
            comptage = comptage.param("motif", motif).param("code", q.strip());
            lecture = lecture.param("motif", motif).param("code", q.strip());
        }
        long total = comptage.query(Long.class).single();
        List<Ligne> lignes = lecture.param("taille", t).param("decalage", (long) p * t).query((rs, i) -> ligne(rs)).list();
        long ruptures = jdbc.sql("select count(*) from variante_produit v join produit p on p.id = v.produit_id where p.date_retrait is null and v.actif and v.stock = 0")
                .query(Long.class).single();
        long faibles = jdbc.sql("select count(*) from variante_produit v join produit p on p.id = v.produit_id where p.date_retrait is null and v.actif and v.stock > 0 and v.stock <= v.seuil_alerte")
                .query(Long.class).single();
        return new Page(lignes, total, p, t, ruptures, faibles);
    }

    /** Lecture d'un code (SKU ou code-barres EAN/GTIN) : toutes les variantes qui correspondent. */
    @Transactional(readOnly = true)
    public List<Ligne> chercherParCode(String code) {
        String propre = code == null ? "" : code.strip();
        if (propre.isEmpty() || propre.length() > 64) {
            throw new RegleMetierException("CODE_INVALIDE", "Code vide ou trop long.");
        }
        return jdbc.sql(SELECT_LIGNE + " where (lower(v.sku) = lower(:code) or coalesce(v.gtin, p.gtin) = :code) order by v.sku")
                .param("code", propre).query((rs, i) -> ligne(rs)).list();
    }

    @Transactional(readOnly = true)
    public Ligne lire(long varianteId) {
        return jdbc.sql(SELECT_LIGNE + " where v.id = :id").param("id", varianteId).query((rs, i) -> ligne(rs)).optional()
                .orElseThrow(() -> new RessourceIntrouvableException("Variante", String.valueOf(varianteId)));
    }

    @Transactional(readOnly = true)
    public PageMouvements mouvements(long varianteId, int page, int taille) {
        lire(varianteId);
        int t = Math.max(1, Math.min(taille, TAILLE_MAX));
        int p = Math.max(0, page);
        long total = jdbc.sql("select count(*) from mouvement_stock where variante_id = :id").param("id", varianteId)
                .query(Long.class).single();
        List<Mouvement> liste = jdbc.sql("""
                        select m.id, m.date_creation, m.type, m.quantite, m.stock_apres, m.motif, m.auteur, c.numero
                          from mouvement_stock m left join commande c on c.id = m.commande_id
                         where m.variante_id = :id order by m.date_creation desc, m.id desc limit :taille offset :decalage
                        """)
                .param("id", varianteId).param("taille", t).param("decalage", (long) p * t)
                .query((rs, i) -> new Mouvement(rs.getLong("id"), rs.getTimestamp("date_creation").toInstant(),
                        TypeMouvementStock.valueOf(rs.getString("type")), rs.getInt("quantite"), rs.getInt("stock_apres"),
                        rs.getString("motif"), rs.getString("auteur"), rs.getString("numero")))
                .list();
        return new PageMouvements(liste, total, p, t);
    }

    // ---------------------------------------------------------------------------------------------- écriture

    @Transactional
    public Resultat receptionner(long varianteId, int quantite, String reference) {
        String motif = reference == null || reference.isBlank() ? "Réception de marchandise" : "Réception : " + reference.strip();
        int apres = appliquer(varianteId, quantite, TypeMouvementStock.ENTREE, motif);
        return resultat(varianteId, quantite, apres, "Entrée enregistrée : +" + quantite + ".");
    }

    @Transactional
    public Resultat ajuster(long varianteId, int variation, String motif) {
        if (variation == 0) {
            throw new RegleMetierException("VARIATION_NULLE", "Une variation de 0 n'a rien à corriger.");
        }
        int apres = appliquer(varianteId, variation, TypeMouvementStock.AJUSTEMENT, "Ajustement : " + motif.strip());
        return resultat(varianteId, variation, apres, "Ajustement enregistré : " + signe(variation) + ".");
    }

    /**
     * Inventaire d'une variante. Le verrou de la ligne est pris d'abord ; le réservé est relu ensuite (une réservation
     * concurrente attend ce verrou), donc stock et réservé sont cohérents entre eux au moment du calcul.
     */
    @Transactional
    public Resultat inventorier(long varianteId, int quantiteComptee, String motif) {
        int stock = jdbc.sql("select stock from variante_produit where id = :id for update").param("id", varianteId)
                .query(Integer.class).optional()
                .orElseThrow(() -> new RessourceIntrouvableException("Variante", String.valueOf(varianteId)));
        int reserve = reserve(varianteId);
        int cible = quantiteComptee - reserve;
        if (cible < 0) {
            throw new RegleMetierException("COMPTAGE_INFERIEUR_AU_RESERVE", "Vous avez compté " + quantiteComptee
                    + " mais " + reserve + " article(s) sont réservés par des commandes pas encore expédiées : recomptez, ou vérifiez ces commandes.");
        }
        int variation = cible - stock;
        if (variation == 0) {
            return new Resultat(lire(varianteId), 0, false, "Le comptage correspond au stock : rien à corriger.");
        }
        String precision = motif == null || motif.isBlank() ? "" : " — " + motif.strip();
        appliquer(varianteId, variation, TypeMouvementStock.AJUSTEMENT, "Inventaire : compté " + quantiteComptee
                + ", réservé " + reserve + ", stock " + stock + precision);
        return resultat(varianteId, variation, stock + variation, "Inventaire enregistré : écart de " + signe(variation) + ".");
    }

    @Transactional
    public Map<String, Object> definirSeuil(long varianteId, int seuil) {
        Integer ancien = jdbc.sql("select seuil_alerte from variante_produit where id = :id for update").param("id", varianteId)
                .query(Integer.class).optional()
                .orElseThrow(() -> new RessourceIntrouvableException("Variante", String.valueOf(varianteId)));
        jdbc.sql("update variante_produit set seuil_alerte = :seuil, version = version + 1, date_modification = :maintenant where id = :id")
                .param("seuil", seuil).param("maintenant", maintenant()).param("id", varianteId).update();
        evenements.publishEvent(new DonneesPubliquesModifiees("seuil de stock"));
        return Map.of("seuilAlerte", ancien, "nouveau", seuil);
    }

    // ---------------------------------------------------------------------------------------------- aides

    /**
     * Un seul UPDATE conditionnel puis le mouvement. {@code stock + variation >= 0} est la condition : si une vente a pris
     * les unités entre-temps, l'ajustement négatif est refusé au lieu de rendre le stock négatif.
     */
    private int appliquer(long varianteId, int variation, TypeMouvementStock type, String motif) {
        Integer apres = jdbc.sql("""
                        update variante_produit set stock = stock + :variation, version = version + 1, date_modification = :maintenant
                         where id = :id and stock + :variation >= 0
                        returning stock
                        """)
                .param("variation", variation).param("maintenant", maintenant()).param("id", varianteId)
                .query(Integer.class).optional().orElse(null);
        if (apres == null) {
            int actuel = jdbc.sql("select stock from variante_produit where id = :id").param("id", varianteId)
                    .query(Integer.class).optional()
                    .orElseThrow(() -> new RessourceIntrouvableException("Variante", String.valueOf(varianteId)));
            throw new ConflitException("STOCK_INSUFFISANT", "Le stock vendable est de " + actuel + " : on ne peut pas retirer "
                    + (-variation) + ". Une vente vient peut-être de le réduire ; rechargez la page.");
        }
        jdbc.sql("""
                        insert into mouvement_stock (variante_id, quantite, stock_apres, type, motif, auteur, date_creation, date_modification)
                        values (:variante, :quantite, :apres, :type, :motif, :auteur, :maintenant, :maintenant)
                        """)
                .param("maintenant", maintenant()).param("variante", varianteId).param("quantite", variation).param("apres", apres).param("type", type.name())
                .param("motif", motif.length() > 255 ? motif.substring(0, 255) : motif).param("auteur", auteur()).update();
        evenements.publishEvent(new DonneesPubliquesModifiees("stock"));
        return apres;
    }

    private Resultat resultat(long varianteId, int variation, int apres, String message) {
        return new Resultat(lire(varianteId), variation, true, message);
    }

    private int reserve(long varianteId) {
        // type-ligne: produit
        return jdbc.sql("select coalesce(sum(l.quantite), 0) from ligne_commande l join commande c on c.id = l.commande_id"
                        + " where l.variante_id = :id and l.type = 'PRODUIT' and c.statut in (" + STATUTS_RESERVANTS + ")")
                .param("id", varianteId).query(Integer.class).single();
    }

    private static String auteur() {
        String email = JournalAdministration.acteurCourant().email();
        return email == null || email.isBlank() ? "inconnu" : email;
    }

    private OffsetDateTime maintenant() {
        return OffsetDateTime.ofInstant(horloge.instant(), ZoneOffset.UTC);
    }

    private static String signe(int variation) {
        return (variation > 0 ? "+" : "") + variation;
    }

    private static String motifLike(String q) {
        if (q == null || q.isBlank()) {
            return null;
        }
        return "%" + q.strip().toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }

    private static Ligne ligne(ResultSet rs) throws SQLException {
        int stock = rs.getInt("stock");
        int reserve = rs.getInt("reserve");
        int seuil = rs.getInt("seuil_alerte");
        String etat = stock == 0 ? "RUPTURE" : stock <= seuil ? "FAIBLE" : "NORMAL";
        return new Ligne(rs.getLong("variante_id"), rs.getLong("produit_id"), rs.getString("produit"), rs.getString("slug"),
                rs.getString("libelle"), rs.getString("sku"), rs.getString("gtin"), stock, reserve, stock + reserve, seuil,
                rs.getBoolean("actif"), etat);
    }
}
