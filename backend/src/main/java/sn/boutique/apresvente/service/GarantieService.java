package sn.boutique.apresvente.service;

import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.apresvente.modele.ObjetSav;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/**
 * Garantie d'une demande d'après-vente, calculée par le serveur (jamais saisie) :
 * <ul>
 *   <li><strong>appareil</strong> : garantie du produit ({@code produit.garantie_mois}) à partir du jour de livraison ;</li>
 *   <li><strong>installation</strong> : garantie de la prestation (12 mois par défaut) à partir de la fin de
 *       l'intervention de pose, si nos techniciens l'ont faite ;</li>
 *   <li><strong>entretien</strong> : toujours payant.</li>
 * </ul>
 * Le client la voit avant d'envoyer sa demande. Hors garantie, l'intervention est payante : le déplacement de la zone,
 * annoncé à l'avance ; les pièces éventuelles sont chiffrées sur place.
 */
@Service
@RequiredArgsConstructor
public class GarantieService {

    static final int GARANTIE_INSTALLATION_PAR_DEFAUT = 12;
    private static final ZoneId DAKAR = ZoneId.of("Africa/Dakar");

    private final JdbcClient jdbc;
    private final Clock horloge;

    /**
     * @param garantie       FABRICANT, INSTALLATION ou HORS_GARANTIE
     * @param jusquAu        fin de la garantie, ou null s'il n'y en a pas
     * @param payante        l'intervention sera à régler sur place
     * @param montantEstime  déplacement annoncé (0 : communiqué par téléphone)
     */
    public record Couverture(ObjetSav objet, String garantie, boolean couverte, LocalDate jusquAu, boolean payante,
                             long montantEstime, String message) {
    }

    @Transactional(readOnly = true)
    public Couverture evaluer(long commandeId, Long ligneId, ObjetSav objet) {
        var c = jdbc.sql("""
                        select c.statut, c.zone_livraison_id,
                               (select min(h.date_creation) from historique_statut_commande h
                                 where h.commande_id = c.id and h.nouveau_statut = 'LIVREE'),
                               coalesce(z.supplement_deplacement, 0)
                          from commande c left join zone_livraison z on z.id = c.zone_livraison_id
                         where c.id = :c
                        """).param("c", commandeId)
                .query((rs, i) -> new Object[]{rs.getString(1), rs.getObject(3, OffsetDateTime.class), rs.getLong(4)})
                .optional().orElseThrow(() -> new RessourceIntrouvableException("Commande", commandeId));
        if (!"LIVREE".equals(c[0]) || c[1] == null) {
            throw new RegleMetierException("COMMANDE_NON_LIVREE",
                    "Le service après-vente s'ouvre une fois la commande livrée. Avant, contactez-nous par téléphone ou WhatsApp.");
        }
        LocalDate livraison = ((OffsetDateTime) c[1]).toInstant().atZone(DAKAR).toLocalDate();
        long deplacement = (Long) c[2];
        LocalDate aujourdhui = LocalDate.ofInstant(horloge.instant(), DAKAR);
        return switch (objet) {
            case ENTRETIEN -> payant(objet, deplacement, "Un entretien n'est pas couvert par la garantie : il est payant.");
            case APPAREIL -> appareil(commandeId, ligneId, livraison, aujourdhui, deplacement);
            case INSTALLATION -> installation(commandeId, ligneId, aujourdhui, deplacement);
        };
    }

    private Couverture appareil(long commandeId, Long ligneId, LocalDate livraison, LocalDate aujourdhui, long deplacement) {
        if (ligneId == null) {
            throw new RegleMetierException("APPAREIL_REQUIS", "Choisissez l'appareil concerné.");
        }
        // type-ligne: produit — la garantie du fabricant ne vise qu'un produit
        Integer mois = jdbc.sql("""
                        select p.garantie_mois from ligne_commande l
                          join variante_produit v on v.id = l.variante_id join produit p on p.id = v.produit_id
                         where l.id = :l and l.commande_id = :c and l.type = 'PRODUIT'
                        """).param("l", ligneId).param("c", commandeId).query(Integer.class).optional()
                .orElseThrow(() -> new RegleMetierException("LIGNE_HORS_COMMANDE", "Cet appareil n'appartient pas à la commande."));
        if (mois == null || mois <= 0) {
            return payant(ObjetSav.APPAREIL, deplacement, "Cet appareil n'a pas de garantie du fabricant : l'intervention est payante.");
        }
        LocalDate fin = livraison.plusMonths(mois);
        return fin.isBefore(aujourdhui)
                ? payant(ObjetSav.APPAREIL, deplacement, "La garantie du fabricant (" + mois + " mois) s'est terminée le " + jour(fin)
                        + " : l'intervention est payante.")
                : new Couverture(ObjetSav.APPAREIL, "FABRICANT", true, fin, false, 0,
                        "Couvert par la garantie du fabricant jusqu'au " + jour(fin) + " : l'intervention est gratuite.");
    }

    private Couverture installation(long commandeId, Long ligneId, LocalDate aujourdhui, long deplacement) {
        Optional<OffsetDateTime> terminee = jdbc.sql("""
                        select i.terminee_le from intervention i join rendez_vous r on r.id = i.rendez_vous_id
                         where r.commande_id = :c and r.type = 'INSTALLATION' and i.etape = 'TERMINEE'
                        """).param("c", commandeId).query(OffsetDateTime.class).optional();
        if (terminee.isEmpty()) {
            return payant(ObjetSav.INSTALLATION, deplacement,
                    "Nous n'avons pas fait d'installation sur cette commande : l'intervention est payante.");
        }
        // type-ligne: tous — la prestation liée à l'appareil, sinon la plus longue garantie de la commande
        int mois = jdbc.sql("""
                        select coalesce(max(p.garantie_mois), :defaut) from ligne_commande l join prestation p on p.id = l.prestation_id
                         where l.commande_id = :c and l.type = 'PRESTATION' and (cast(:ligne as bigint) is null or l.ligne_liee_id = :ligne)
                        """).param("c", commandeId).param("defaut", GARANTIE_INSTALLATION_PAR_DEFAUT).param("ligne", ligneId, java.sql.Types.BIGINT)
                .query(Integer.class).single();
        LocalDate fin = terminee.get().toInstant().atZone(DAKAR).toLocalDate().plusMonths(mois);
        return fin.isBefore(aujourdhui)
                ? payant(ObjetSav.INSTALLATION, deplacement, "La garantie d'installation (" + mois + " mois) s'est terminée le "
                        + jour(fin) + " : l'intervention est payante.")
                : new Couverture(ObjetSav.INSTALLATION, "INSTALLATION", true, fin, false, 0,
                        "Couvert par la garantie d'installation jusqu'au " + jour(fin) + " : l'intervention est gratuite.");
    }

    private static Couverture payant(ObjetSav objet, long deplacement, String raison) {
        String prix = deplacement > 0
                ? " Déplacement : " + sn.boutique.noyau.format.FormatFcfa.formater(deplacement) + " (pièces éventuelles chiffrées sur place, avec votre accord)."
                : " Le prix du déplacement vous est communiqué par téléphone avant de planifier.";
        return new Couverture(objet, "HORS_GARANTIE", false, null, true, deplacement, raison + prix);
    }

    private static String jour(LocalDate date) {
        return date.format(java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy", java.util.Locale.FRENCH));
    }

    static Date sql(LocalDate d) {
        return d == null ? null : Date.valueOf(d);
    }
}
