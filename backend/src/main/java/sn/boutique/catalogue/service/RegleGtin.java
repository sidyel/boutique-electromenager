package sn.boutique.catalogue.service;

import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import sn.boutique.noyau.erreur.ConflitException;

/**
 * Un code-barres désigne un article réel : un même GTIN, porté par un produit ou par l'une de ses variantes,
 * ne peut pas servir à un autre produit. Les variantes d'un même produit peuvent le partager.
 */
public final class RegleGtin {

    private RegleGtin() {
    }

    /**
     * Refuse un GTIN déjà pris par un autre produit. Le verrou, tenu jusqu'à la fin de la transaction,
     * empêche deux saisies simultanées du même code.
     *
     * @param produitId produit qui reçoit le code ; {@code null} pour un produit pas encore enregistré
     */
    public static void verifierLibre(JdbcClient jdbc, String gtin, Long produitId) {
        if (gtin == null) {
            return;
        }
        jdbc.sql("select pg_advisory_xact_lock(hashtext('gtin:' || lpad(:gtin, 14, '0')))::text")
                .param("gtin", gtin).query(String.class).list();
        Optional<String> autre = jdbc.sql("""
                        select p.nom from produit p
                         where (cast(:produit as bigint) is null or p.id <> :produit)
                           and (lpad(p.gtin, 14, '0') = lpad(:gtin, 14, '0')
                                or exists (select 1 from variante_produit v
                                            where v.produit_id = p.id and v.gtin is not null
                                              and lpad(v.gtin, 14, '0') = lpad(:gtin, 14, '0')))
                         order by p.id limit 1
                        """).param("gtin", gtin).param("produit", produitId).query(String.class).optional();
        if (autre.isPresent()) {
            throw new ConflitException("GTIN_DEJA_UTILISE",
                    "Le GTIN " + gtin + " appartient déjà au produit « " + autre.get() + " ».");
        }
    }
}
