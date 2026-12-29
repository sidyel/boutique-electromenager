package sn.boutique.installation.service;

import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Date de livraison prévue d'une commande, pour toutes les commandes livrées à domicile.
 *
 * <ul>
 *   <li>fixée par l'équipe ({@code commande.date_livraison_prevue}) : c'est la date ;</li>
 *   <li>sinon estimée : le délai de la zone compté en jours ouvrés à partir de la <strong>confirmation</strong> (appel
 *       de confirmation, paiement reçu, premier versement ou acompte), jamais avant ;</li>
 *   <li>rien tant que la commande n'est pas confirmée, ni pour un retrait en boutique, une commande annulée ou livrée.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class LivraisonPrevueService {

    private static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");

    private final JdbcClient jdbc;
    private final DisponibiliteService disponibilites;
    private final Clock horloge;

    /** @param fixee vrai si l'équipe l'a fixée, faux si elle est estimée */
    public record Livraison(LocalDate date, boolean fixee) {
    }

    /** Ce que l'écran d'administration affiche : la date (ou rien), et si un rendez-vous d'installation la borne. */
    public record Fiche(LocalDate date, boolean fixee, boolean avecRendezVous) {
    }

    public Optional<Livraison> lire(long commandeId) {
        // type-ligne: tous — seules les lignes d'appareil peuvent être sur commande
        return jdbc.sql("""
                        select c.statut, c.date_livraison_prevue, z.delai_jours,
                               (select min(h.date_creation) from historique_statut_commande h
                                 where h.commande_id = c.id and h.nouveau_statut in ('PAYEE', 'CONFIRMEE')),
                               (select max(l.delai_sur_commande_jours) from ligne_commande l
                                 where l.commande_id = c.id and l.sur_commande)
                          from commande c
                          left join zone_livraison z on z.id = c.zone_livraison_id
                         where c.id = :c
                        """)
                .param("c", commandeId)
                .query((rs, i) -> {
                    String statut = rs.getString(1);
                    if ("ANNULEE".equals(statut) || "REMBOURSEE".equals(statut) || "LIVREE".equals(statut)
                            || "EN_ATTENTE_PAIEMENT".equals(statut) || "EN_ATTENTE_CONFIRMATION".equals(statut)) {
                        return Optional.<Livraison>empty();
                    }
                    Date fixee = rs.getDate(2);
                    if (fixee != null) {
                        return Optional.of(new Livraison(fixee.toLocalDate(), true));
                    }
                    int delai = rs.getObject(3) == null ? -1 : rs.getInt(3);
                    var confirmation = rs.getObject(4, java.time.OffsetDateTime.class);
                    if (rs.getObject(5) != null && confirmation != null) {
                        // Sur commande : jour du premier versement + délai en jours calendaires, reporté au jour de
                        // livraison suivant (le délai de la zone est compris dans celui du fournisseur)
                        LocalDate jour = confirmation.toInstant().atZone(DAKAR).toLocalDate().plusDays(rs.getInt(5));
                        return Optional.of(new Livraison(disponibilites.livraisonEstimee(jour, 0), false));
                    }
                    if (delai < 0 || confirmation == null) {
                        return Optional.<Livraison>empty();
                    }
                    LocalDate jour = confirmation.toInstant().atZone(DAKAR).toLocalDate();
                    return Optional.of(new Livraison(disponibilites.livraisonEstimee(jour, delai), false));
                })
                .optional().flatMap(o -> o);
    }

    public Fiche fiche(long commandeId) {
        Optional<Livraison> l = lire(commandeId);
        boolean rendezVous = jdbc.sql("select exists (select 1 from rendez_vous where commande_id = :c and type = 'INSTALLATION')")
                .param("c", commandeId).query(Boolean.class).single();
        return new Fiche(l.map(Livraison::date).orElse(null), l.map(Livraison::fixee).orElse(false), rendezVous);
    }

    /** Ce qu'il faut annoncer au client : la date, et s'il s'agit d'un changement. */
    public record Annonce(LocalDate date, boolean changement) {
    }

    /**
     * Réserve l'annonce de la date courante : renvoie quelque chose seulement si cette date n'a pas déjà été annoncée,
     * donc un seul e-mail par date, même si plusieurs événements arrivent ensemble.
     */
    @Transactional
    public Optional<Annonce> annoncer(long commandeId) {
        Optional<Livraison> l = lire(commandeId);
        if (l.isEmpty()) {
            return Optional.empty();
        }
        Date precedente = jdbc.sql("select date_livraison_annoncee from commande where id = :c")
                .param("c", commandeId).query(Date.class).optional().orElse(null);
        int maj = jdbc.sql("""
                        update commande set date_livraison_annoncee = :d
                         where id = :c and date_livraison_annoncee is distinct from :d
                        """)
                .param("d", Date.valueOf(l.get().date())).param("c", commandeId).update();
        return maj == 1 ? Optional.of(new Annonce(l.get().date(), precedente != null)) : Optional.empty();
    }
}
