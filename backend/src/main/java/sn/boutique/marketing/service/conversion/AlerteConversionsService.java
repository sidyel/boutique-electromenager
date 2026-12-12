package sn.boutique.marketing.service.conversion;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import sn.boutique.contenu.depot.ParametresSiteDepot;
import sn.boutique.noyau.alerte.AlerteAdminService;

/**
 * Prévient l'équipe quand des conversions publicitaires restent en échec depuis plus longtemps que le délai réglé
 * (6 heures par défaut) : jeton expiré, refus de la régie… Au bout de 7 jours Meta ne les accepte plus.
 * <p>
 * Au plus un e-mail par période de la même durée (heure du dernier envoi en base). Une ligne abandonnée n'est signalée
 * qu'une fois ; une ligne qui attend toujours l'est à chaque période. Aucune donnée personnelle : des nombres et un
 * numéro de commande.
 */
@Service
@RequiredArgsConstructor
public class AlerteConversionsService {

    private static final String CODE = "CONVERSIONS_EN_ECHEC";
    private static final DateTimeFormatter FORMAT =
            DateTimeFormatter.ofPattern("dd/MM/yyyy 'à' HH:mm").withZone(ZoneId.of("Africa/Dakar"));

    private final JdbcClient jdbc;
    private final ParametresSiteDepot parametres;
    private final AlerteAdminService alertes;
    private final Clock horloge;

    private record Etat(long enAttente, long abandonnees, long nouveaux, String numero, OffsetDateTime plusAncien) {
    }

    @Scheduled(fixedDelayString = "${boutique.meta-capi.intervalle-alerte:PT15M}",
            initialDelayString = "${boutique.meta-capi.delai-initial:PT1M}")
    public void verifier() {
        Instant maintenant = horloge.instant();
        int heures = parametres.lire().getDelaiAlerteConversionsHeures();
        Duration delai = Duration.ofHours(heures);
        OffsetDateTime seuil = date(maintenant.minus(delai));
        Etat etat = jdbc.sql("""
                        with dernier as (
                            select coalesce(max(dernier_envoi), timestamptz '1970-01-01 00:00:00+00') as quand
                              from etat_alerte where code = :code),
                        probleme as (
                            select j.id, j.statut, j.date_creation,
                                   coalesce('commande ' || c.numero, 'demande de devis ' || d.reference) as numero,
                                   greatest(j.date_modification, j.date_creation + make_interval(hours => :heures)) as depuis
                              from journal_conversion j
                              left join commande c on c.id = j.commande_id
                              left join demande_devis d on d.id = j.demande_devis_id
                             where j.date_creation <= :seuil
                               and (j.statut in ('EN_ATTENTE', 'ECHOUEE')
                                    or (j.statut = 'ABANDONNEE' and j.nombre_tentatives > 0 and j.date_creation > :recent)))
                        select count(*) filter (where statut <> 'ABANDONNEE') as en_attente,
                               count(*) filter (where statut = 'ABANDONNEE') as abandonnees,
                               count(*) filter (where statut <> 'ABANDONNEE' or depuis > (select quand from dernier)) as nouveaux,
                               (array_agg(numero order by date_creation, id))[1] as numero,
                               min(date_creation) as plus_ancien
                          from probleme
                        """)
                .param("code", CODE)
                .param("heures", heures)
                .param("seuil", seuil)
                .param("recent", date(maintenant.minus(Duration.ofDays(7))))
                .query((rs, i) -> new Etat(rs.getLong("en_attente"), rs.getLong("abandonnees"), rs.getLong("nouveaux"),
                        rs.getString("numero"), rs.getObject("plus_ancien", OffsetDateTime.class)))
                .single();
        if (etat.nouveaux() == 0 || !reserverLaPeriode(maintenant, delai)) {
            return;
        }
        alertes.signaler("Conversions publicitaires en échec",
                ("%d envoi(s) en attente et %d abandonné(s) depuis plus de %d h. Le plus ancien : %s, inscrit le %s. "
                        + "Détail dans l'administration, Conversions publicitaires. Meta refuse les ventes de plus de 7 jours.")
                        .formatted(etat.enAttente(), etat.abandonnees(), heures, etat.numero(),
                                FORMAT.format(etat.plusAncien().toInstant())));
    }

    /** Prend la période en une seule instruction : une seule instance envoie l'e-mail. */
    private boolean reserverLaPeriode(Instant maintenant, Duration delai) {
        return jdbc.sql("""
                        insert into etat_alerte (code, dernier_envoi) values (:code, :maintenant)
                        on conflict (code) do update set dernier_envoi = excluded.dernier_envoi
                         where etat_alerte.dernier_envoi <= :limite
                        """)
                .param("code", CODE)
                .param("maintenant", date(maintenant))
                .param("limite", date(maintenant.minus(delai)))
                .update() == 1;
    }

    private static OffsetDateTime date(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
