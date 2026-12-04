package sn.boutique.marketing.service.conversion;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Remet en file les conversions Meta abandonnées après un refus, quand la devise des envois change : sans cela, les
 * ventes refusées avec l'ancienne devise seraient perdues. Les lignes jamais envoyées (commande annulée, sans
 * consentement) restent abandonnées, et celles de plus de 7 jours le redeviennent au passage suivant.
 */
@Component
@RequiredArgsConstructor
public class RelanceConversions {

    private final JdbcClient jdbc;
    private final Clock horloge;

    public int relancerAbandonnees() {
        OffsetDateTime maintenant = OffsetDateTime.ofInstant(horloge.instant(), ZoneOffset.UTC);
        return jdbc.sql("""
                        update journal_conversion set statut = 'EN_ATTENTE', nombre_tentatives = 0, prochaine_tentative = null,
                               date_modification = :maintenant
                         where plateforme = 'META' and statut = 'ABANDONNEE' and nombre_tentatives > 0
                           and date_creation > :limite
                        """)
                .param("maintenant", maintenant)
                .param("limite", maintenant.minus(ConversionMetaService.AGE_MAXIMAL))
                .update();
    }
}
