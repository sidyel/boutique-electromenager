package sn.boutique.surcommande;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.installation.service.DisponibiliteService;
import sn.boutique.noyau.erreur.RegleMetierException;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

/**
 * Liste « À acheter chez le fournisseur » : les lignes sur commande d'une commande ouverte dont l'appareil n'est pas
 * encore arrivé. Le prix d'achat et le fournisseur ne sont lus et saisis que par l'administration.
 */
@Service
@RequiredArgsConstructor
public class AchatsSurCommandeService {

    private final JdbcClient jdbc;
    private final DisponibiliteService disponibilites;
    private final JournalAdministration journal;
    private final Clock horloge;

    /**
     * @param acompteRecuLe premier versement (la commande au fournisseur peut partir) ; null avant
     * @param datePromise   jour du premier versement + délai, reporté au jour de livraison suivant
     * @param joursRetard   jours écoulés depuis la date promise (0 si elle n'est pas passée)
     * @param prixAchat     administration seulement (null pour les autres rôles)
     * @param fournisseur   administration seulement (null pour les autres rôles)
     */
    public record LigneAAcheter(long ligneId, String numero, String client, String telephone, String statut,
                                String etape, String produit, String sku, int quantite, int delaiJours,
                                long prixUnitaire, Instant acompteRecuLe, LocalDate datePromise, int joursRetard,
                                Long prixAchat, String fournisseur) {
    }

    public record Achat(Long prixAchat, String fournisseur) {
    }

    @Transactional(readOnly = true)
    public List<LigneAAcheter> lister(boolean administration) {
        LocalDate aujourdhui = horloge.instant().atZone(SurCommandeService.DAKAR).toLocalDate();
        // type-ligne: tous — seules les lignes d'appareil peuvent être sur commande
        return jdbc.sql("""
                        select l.id, c.numero, c.nom_client, c.telephone_client, c.statut, c.sur_commande_etape,
                               l.nom_produit || ' ' || l.libelle_variante, l.sku, l.quantite, l.delai_sur_commande_jours,
                               l.prix_unitaire,
                               (select min(h.date_creation) from historique_statut_commande h
                                 where h.commande_id = c.id and h.nouveau_statut = 'CONFIRMEE'),
                               l.prix_achat, l.fournisseur
                          from ligne_commande l join commande c on c.id = l.commande_id
                         where l.sur_commande and l.stock_a_reserver
                           and c.statut not in ('ANNULEE', 'REMBOURSEE', 'LIVREE')
                        """)
                .query((rs, i) -> {
                    OffsetDateTime acompte = rs.getObject(12, OffsetDateTime.class);
                    int delai = rs.getInt(10);
                    LocalDate promise = acompte == null ? null : disponibilites.livraisonEstimee(
                            acompte.toInstant().atZone(SurCommandeService.DAKAR).toLocalDate().plusDays(delai), 0);
                    int retard = promise == null || !aujourdhui.isAfter(promise) ? 0
                            : (int) ChronoUnit.DAYS.between(promise, aujourdhui);
                    return new LigneAAcheter(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                            rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getInt(9), delai,
                            rs.getLong(11), acompte == null ? null : acompte.toInstant(), promise, retard,
                            administration ? (Long) rs.getObject(13, Long.class) : null,
                            administration ? rs.getString(14) : null);
                })
                .list().stream()
                // Acompte reçu d'abord (à commander), les plus en retard puis les plus proches ; ensuite les commandes
                // encore à vérifier ou en attente d'acompte
                .sorted(Comparator.comparing((LigneAAcheter l) -> l.acompteRecuLe() == null)
                        .thenComparing(LigneAAcheter::joursRetard, Comparator.reverseOrder())
                        .thenComparing(LigneAAcheter::datePromise, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(LigneAAcheter::numero))
                .toList();
    }

    /** Prix d'achat et fournisseur d'une ligne sur commande (administration). Vide = effacer. */
    @Transactional
    public LigneAAcheter renseigner(long ligneId, Achat achat) {
        Long prix = achat == null ? null : achat.prixAchat();
        String fournisseur = achat == null || achat.fournisseur() == null || achat.fournisseur().isBlank()
                ? null : achat.fournisseur().strip();
        if (prix != null && prix < 0) {
            throw new RegleMetierException("PRIX_ACHAT_INVALIDE", "Le prix d'achat ne peut pas être négatif.");
        }
        if (fournisseur != null && fournisseur.length() > 120) {
            throw new RegleMetierException("FOURNISSEUR_TROP_LONG", "Le nom du fournisseur ne doit pas dépasser 120 caractères.");
        }
        // type-ligne: tous — seules les lignes d'appareil peuvent être sur commande
        int maj = jdbc.sql("update ligne_commande set prix_achat = :p, fournisseur = :f where id = :id and sur_commande")
                .param("p", prix).param("f", fournisseur).param("id", ligneId).update();
        if (maj == 0) {
            throw new RessourceIntrouvableException("Ligne sur commande", ligneId);
        }
        journal.enregistrer("SUR_COMMANDE_ACHAT", "LigneCommande", ligneId, null,
                fournisseur == null ? Map.of("prixAchatRenseigne", prix != null) : Map.of("prixAchatRenseigne", prix != null, "fournisseur", fournisseur));
        return lister(true).stream().filter(l -> l.ligneId() == ligneId).findFirst()
                .orElseGet(() -> new LigneAAcheter(ligneId, null, null, null, null, null, null, null, 0, 0, 0, null, null,
                        0, prix, fournisseur));
    }
}
