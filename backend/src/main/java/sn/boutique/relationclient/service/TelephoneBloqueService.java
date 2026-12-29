package sn.boutique.relationclient.service;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.noyau.erreur.ConflitException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;
import sn.boutique.noyau.telephone.TelephoneSenegal;
import sn.boutique.relationclient.dto.RelationClient.Blocage;

/**
 * Blocage du paiement à la livraison par numéro de téléphone (colis refusés, faux numéros, commandes non honorées).
 * <p>
 * Le motif est obligatoire (au blocage comme à la levée), l'auteur et la date sont gardés, et un blocage levé reste dans
 * l'historique. Le numéro bloqué garde le <strong>paiement mobile money</strong> : seul le paiement à la livraison est refusé,
 * avec un message neutre qui n'accuse pas le client (voir {@link #MESSAGE_CLIENT}).
 */
@Service
@RequiredArgsConstructor
public class TelephoneBloqueService {

    /** Ce que voit le client : aucune mention du blocage ni de son motif. */
    /** Commande sur commande refusée pour un numéro bloqué : message neutre, sans motif. */
    public static final String MESSAGE_CLIENT_SUR_COMMANDE =
            "Cette commande ne peut pas être passée en ligne : contactez-nous pour trouver une solution.";

    public static final String MESSAGE_CLIENT =
            "Le paiement à la livraison n'est pas disponible pour cette commande. Vous pouvez payer par mobile money, "
                    + "ou nous contacter pour trouver une solution.";

    private final JdbcClient jdbc;
    private final Clock horloge;

    /** Numéro déjà normalisé (+221…). */
    @Transactional(readOnly = true)
    public boolean estBloque(String telephoneNormalise) {
        return telephoneNormalise != null && jdbc.sql("select exists (select 1 from telephone_bloque where telephone = :t and not leve)")
                .param("t", telephoneNormalise).query(Boolean.class).single();
    }

    @Transactional(readOnly = true)
    public List<Blocage> lister(boolean actifsSeulement) {
        return jdbc.sql("select * from telephone_bloque " + (actifsSeulement ? "where not leve " : "")
                        + "order by date_blocage desc, id desc limit 500")
                .query((rs, i) -> blocage(rs)).list();
    }

    @Transactional(readOnly = true)
    public Optional<Blocage> actif(String telephone) {
        return jdbc.sql("select * from telephone_bloque where telephone = :t and not leve").param("t", telephone)
                .query((rs, i) -> blocage(rs)).optional();
    }

    @Transactional(readOnly = true)
    public List<Blocage> historique(String telephone) {
        return jdbc.sql("select * from telephone_bloque where telephone = :t order by date_blocage desc, id desc")
                .param("t", telephone).query((rs, i) -> blocage(rs)).list();
    }

    @Transactional
    public Blocage bloquer(String saisie, String motif) {
        String telephone = TelephoneSenegal.normaliserOuEchouer(saisie);
        if (estBloque(telephone)) {
            throw new ConflitException("TELEPHONE_DEJA_BLOQUE", "Ce numéro est déjà bloqué pour le paiement à la livraison.");
        }
        Long id = jdbc.sql("""
                        insert into telephone_bloque (telephone, motif, bloque_par, date_blocage, date_creation, date_modification)
                        values (:t, :m, :par, :d, :d, :d) returning id
                        """)
                .param("t", telephone).param("m", motif.strip()).param("par", JournalAdministration.acteurCourant().email())
                .param("d", Timestamp.from(horloge.instant())).query(Long.class).single();
        return lire(id);
    }

    @Transactional
    public Blocage lever(Long id, String motif) {
        Blocage actuel = lire(id);
        if (actuel.leve()) {
            throw new ConflitException("BLOCAGE_DEJA_LEVE", "Ce blocage est déjà levé.");
        }
        jdbc.sql("""
                        update telephone_bloque set leve = true, motif_levee = :m, leve_par = :par, date_levee = :d,
                               date_modification = :d where id = :id and not leve
                        """)
                .param("m", motif.strip()).param("par", JournalAdministration.acteurCourant().email())
                .param("d", Timestamp.from(horloge.instant())).param("id", id).update();
        return lire(id);
    }

    @Transactional(readOnly = true)
    public Blocage lire(Long id) {
        return jdbc.sql("select * from telephone_bloque where id = :id").param("id", id).query((rs, i) -> blocage(rs)).optional()
                .orElseThrow(() -> new RessourceIntrouvableException("Blocage", String.valueOf(id)));
    }

    private static Blocage blocage(java.sql.ResultSet rs) throws java.sql.SQLException {
        Timestamp levee = rs.getTimestamp("date_levee");
        return new Blocage(rs.getLong("id"), rs.getString("telephone"), rs.getString("motif"), rs.getString("bloque_par"),
                rs.getTimestamp("date_blocage").toInstant(), rs.getBoolean("leve"), rs.getString("motif_levee"),
                rs.getString("leve_par"), levee == null ? null : levee.toInstant());
    }
}
