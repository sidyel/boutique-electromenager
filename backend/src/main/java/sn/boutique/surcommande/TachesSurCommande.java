package sn.boutique.surcommande;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.noyau.alerte.AlerteAdminService;

/**
 * Surveillance des commandes sur commande : vérification chez le fournisseur en retard (alerte à l'équipe seulement)
 * et date limite de l'acompte dépassée (client et équipe prévenus). Chaque message ne part qu'une fois : la ligne est
 * revendiquée par une mise à jour conditionnelle avant l'envoi. L'annulation elle-même reste celle de
 * {@code ExpirationCommandes}, sur {@code expire_le}.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TachesSurCommande {

    private final JdbcClient jdbc;
    private final RegleSurCommande regle;
    private final AlerteAdminService alertes;
    private final ApplicationEventPublisher evenements;
    private final Clock horloge;

    @Scheduled(fixedDelayString = "${boutique.planification.sur-commande:PT5M}",
            initialDelayString = "${boutique.planification.sur-commande:PT5M}")
    @Transactional
    public void surveiller() {
        alerterVerificationsEnRetard();
        prevenirLimitesDepassees();
    }

    /** @return commandes signalées à l'équipe : à vérifier depuis plus que le délai (24 h par défaut) */
    @Transactional
    public int alerterVerificationsEnRetard() {
        Instant maintenant = horloge.instant();
        Instant seuil = maintenant.minus(Duration.ofHours(regle.lire().delaiVerificationHeures()));
        List<String> numeros = jdbc.sql("""
                        update commande set sur_commande_alerte_le = :maintenant
                         where sur_commande_etape = 'A_VERIFIER' and statut = 'EN_ATTENTE_PAIEMENT'
                           and sur_commande_alerte_le is null and date_creation <= :seuil
                        returning numero
                        """)
                .param("maintenant", SurCommandeService.enUtc(maintenant)).param("seuil", SurCommandeService.enUtc(seuil))
                .query(String.class).list();
        for (String numero : numeros) {
            alertes.signaler("Vérification en retard : commande " + numero,
                    "La commande sur commande %s attend toujours la vérification chez le fournisseur. Vérifiez, puis demandez l'acompte ou annulez."
                            .formatted(numero));
        }
        return numeros.size();
    }

    /** @return commandes dont la date limite de l'acompte vient de passer (client et équipe prévenus) */
    @Transactional
    public int prevenirLimitesDepassees() {
        Instant maintenant = horloge.instant();
        List<Long> ids = jdbc.sql("""
                        update commande set acompte_limite_prevenu_le = :maintenant
                         where sur_commande_etape = 'ACOMPTE_DEMANDE' and statut = 'EN_ATTENTE_PAIEMENT'
                           and acompte_limite_prevenu_le is null and acompte_limite_le <= :maintenant
                           and paiement_a_verifier_le is null
                        returning id
                        """)
                .param("maintenant", SurCommandeService.enUtc(maintenant)).query(Long.class).list();
        ids.forEach(id -> evenements.publishEvent(new SurCommandeService.LimiteDepassee(id)));
        return ids.size();
    }
}
