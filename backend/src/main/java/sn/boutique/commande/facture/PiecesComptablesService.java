package sn.boutique.commande.facture;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.noyau.erreur.RegleMetierException;

/**
 * Factures et avoirs vus comme une seule liste (écran comptable) et son export CSV.
 * <p>
 * Les avoirs sont comptés en négatif. La période se lit en jours civils UTC (le Sénégal est à UTC+0 toute l'année).
 * L'export ne contient que le nom du client (aucun téléphone, e-mail ni adresse) : le comptable n'en a pas besoin.
 */
@Service
@RequiredArgsConstructor
public class PiecesComptablesService {

    /** Au-delà d'un an, l'export devient une extraction de masse : refusé. */
    public static final int PERIODE_MAX_JOURS = 366;
    private static final byte[] BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};

    public enum Type { TOUS, FACTURE, AVOIR }

    public record Piece(String type, String numero, Instant dateEmission, String numeroCommande, String factureOrigine,
                        String client, long totalTtc, long totalHt, long totalTva, String modePaiement, String motif) {
    }

    public record Resultat(List<Piece> elements, int page, int taille, long totalElements, int totalPages,
                           long totalFactures, long totalAvoirs) {
    }

    private static final String PIECES = """
            select 'FACTURE' as type, f.numero, f.date_emission, c.numero as commande, null::varchar as origine,
                   f.client_nom, f.client_telephone, f.total_ttc as ttc, f.total_ht as ht, f.total_tva as tva,
                   f.mode_paiement
              from facture f join commande c on c.id = f.commande_id
            union all
            select 'AVOIR', a.numero, a.date_emission, c.numero, f.numero, f.client_nom, f.client_telephone,
                   -a.total_ttc, -a.total_ht, -a.total_tva, f.mode_paiement
              from avoir a join facture f on f.id = a.facture_id join commande c on c.id = f.commande_id
            """;

    private static final String FILTRE = """
             where (:type = 'TOUS' or t.type = :type)
               and (cast(:du as timestamptz) is null or t.date_emission >= cast(:du as timestamptz))
               and (cast(:au as timestamptz) is null or t.date_emission < cast(:au as timestamptz))
               and (cast(:motif as varchar) is null or t.numero ilike :motif or t.commande ilike :motif
                    or unaccent(t.client_nom) ilike unaccent(:motif) or t.client_telephone like :motif)
            """;

    private final JdbcClient jdbc;

    @Transactional(readOnly = true)
    public Resultat rechercher(String recherche, LocalDate du, LocalDate au, Type type, int page, int taille) {
        String motif = motif(recherche);
        Instant debut = debut(du);
        Instant fin = fin(au);
        long total = jdbc.sql("select count(*) from (" + PIECES + ") t" + FILTRE).param("type", type.name())
                .param("du", debut == null ? null : java.sql.Timestamp.from(debut))
                .param("au", fin == null ? null : java.sql.Timestamp.from(fin)).param("motif", motif)
                .query(Long.class).single();
        long factures = somme("FACTURE", motif, debut, fin, type);
        long avoirs = somme("AVOIR", motif, debut, fin, type);
        List<Piece> elements = jdbc.sql("select * from (" + PIECES + ") t" + FILTRE
                        + " order by t.date_emission desc, t.numero desc limit :limite offset :decalage")
                .param("type", type.name()).param("du", debut == null ? null : java.sql.Timestamp.from(debut))
                .param("au", fin == null ? null : java.sql.Timestamp.from(fin)).param("motif", motif)
                .param("limite", taille).param("decalage", (long) (page - 1) * taille)
                .query((rs, i) -> piece(rs)).list();
        return new Resultat(elements, page, taille, total, (int) ((total + taille - 1) / taille), factures, avoirs);
    }

    private long somme(String type, String motif, Instant debut, Instant fin, Type filtre) {
        if (filtre != Type.TOUS && !filtre.name().equals(type)) {
            return 0;
        }
        return jdbc.sql("select coalesce(sum(t.ttc), 0) from (" + PIECES + ") t" + FILTRE + " and t.type = :precis")
                .param("type", filtre.name()).param("precis", type)
                .param("du", debut == null ? null : java.sql.Timestamp.from(debut))
                .param("au", fin == null ? null : java.sql.Timestamp.from(fin)).param("motif", motif)
                .query(Long.class).single();
    }

    /** CSV pour le comptable (séparateur « ; », UTF-8 avec BOM pour Excel). Période obligatoire et bornée. */
    @Transactional(readOnly = true)
    public ExportCsv exporter(LocalDate du, LocalDate au) {
        if (du == null || au == null) {
            throw new RegleMetierException("PERIODE_REQUISE", "Indiquez la période à exporter (du… au…).");
        }
        if (au.isBefore(du)) {
            throw new RegleMetierException("PERIODE_INVALIDE", "La fin de la période précède son début.");
        }
        if (du.plusDays(PERIODE_MAX_JOURS).isBefore(au)) {
            throw new RegleMetierException("PERIODE_TROP_LONGUE",
                    "La période d'un export ne peut pas dépasser %d jours.".formatted(PERIODE_MAX_JOURS));
        }
        List<Piece> pieces = jdbc.sql("select * from (" + PIECES + ") t" + FILTRE + " order by t.date_emission, t.numero")
                .param("type", "TOUS").param("du", java.sql.Timestamp.from(debut(du)))
                .param("au", java.sql.Timestamp.from(fin(au))).param("motif", null)
                .query((rs, i) -> piece(rs)).list();
        // Écarts d'encaissement clôturés en perte pendant la période (traitement comptable à valider avec le comptable)
        List<Piece> toutes = new java.util.ArrayList<>(pieces);
        toutes.addAll(jdbc.sql("""
                        select c.ecart_perte_le, c.numero as commande, f.numero as facture, f.client_nom,
                               c.ecart_perte_montant, f.mode_paiement, c.ecart_perte_motif
                          from commande c join facture f on f.commande_id = c.id
                         where c.ecart_perte_montant is not null and c.ecart_perte_le >= :du and c.ecart_perte_le < :au
                        """)
                .param("du", java.sql.Timestamp.from(debut(du))).param("au", java.sql.Timestamp.from(fin(au)))
                .query((rs, i) -> new Piece("PERTE", rs.getString("facture"), rs.getTimestamp("ecart_perte_le").toInstant(),
                        rs.getString("commande"), rs.getString("facture"), rs.getString("client_nom"),
                        -rs.getLong("ecart_perte_montant"), 0, 0, rs.getString("mode_paiement"),
                        rs.getString("ecart_perte_motif")))
                .list());
        toutes.sort(java.util.Comparator.comparing(Piece::dateEmission).thenComparing(Piece::numero));
        StringBuilder csv = new StringBuilder(
                "Type;Numéro;Date;Commande;Facture d'origine;Client;Total TTC;Total HT;TVA;Mode de paiement;Motif\r\n");
        for (Piece p : toutes) {
            boolean perte = p.type().equals("PERTE");
            csv.append(String.join(";", cellule(switch (p.type()) {
                        case "FACTURE" -> "Facture";
                        case "AVOIR" -> "Avoir";
                        default -> "Écart clôturé en perte";
                    }), perte ? "" : cellule(p.numero()),
                            p.dateEmission().atOffset(ZoneOffset.UTC).toLocalDate().toString(), cellule(p.numeroCommande()),
                            cellule(p.factureOrigine()), cellule(p.client()), String.valueOf(p.totalTtc()),
                            perte ? "" : String.valueOf(p.totalHt()), perte ? "" : String.valueOf(p.totalTva()),
                            cellule(p.modePaiement()), cellule(p.motif())))
                    .append("\r\n");
        }
        byte[] texte = csv.toString().getBytes(StandardCharsets.UTF_8);
        byte[] octets = new byte[BOM.length + texte.length];
        System.arraycopy(BOM, 0, octets, 0, BOM.length);
        System.arraycopy(texte, 0, octets, BOM.length, texte.length);
        return new ExportCsv("pieces-comptables-%s-%s.csv".formatted(du, au), octets, toutes.size());
    }

    public record ExportCsv(String nomFichier, byte[] octets, int lignes) {
    }

    private static Piece piece(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Piece(rs.getString("type"), rs.getString("numero"), rs.getTimestamp("date_emission").toInstant(),
                rs.getString("commande"), rs.getString("origine"), rs.getString("client_nom"), rs.getLong("ttc"),
                rs.getLong("ht"), rs.getLong("tva"), rs.getString("mode_paiement"), null);
    }

    /**
     * Cellule CSV : guillemets doublés, et une apostrophe devant tout texte qui commence par {@code = + - @} (ou une
     * tabulation) pour qu'un tableur ne l'exécute jamais comme une formule (injection CSV).
     */
    static String cellule(String valeur) {
        if (valeur == null) {
            return "";
        }
        String v = valeur.strip();
        if (!v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0) {
            v = "'" + v;
        }
        return "\"" + v.replace("\"", "\"\"") + "\"";
    }

    private static String motif(String recherche) {
        if (recherche == null || recherche.isBlank()) {
            return null;
        }
        String echappe = recherche.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return "%" + echappe + "%";
    }

    private static Instant debut(LocalDate jour) {
        return jour == null ? null : jour.atStartOfDay().toInstant(ZoneOffset.UTC);
    }

    private static Instant fin(LocalDate jour) {
        return jour == null ? null : jour.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);
    }
}
