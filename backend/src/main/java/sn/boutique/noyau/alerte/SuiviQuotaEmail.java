package sn.boutique.noyau.alerte;

import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import sn.boutique.noyau.email.EmailEnvoye;
import sn.boutique.noyau.email.ProprietesEmail;
import sn.boutique.noyau.email.ProprietesQuotaEmail;

/**
 * Compte les e-mails envoyés (jours et mois calendaires, UTC) et prévient l'équipe quand le quota du fournisseur approche
 * (seuil), puis quand il est atteint. Chaque alerte part une seule fois : au passage exact du nombre.
 * <p>
 * Chaque environnement compte ses propres envois : la préproduction et la production partagent le même compte chez le
 * fournisseur, dont la console reste la référence.
 */
@Slf4j
@Component
public class SuiviQuotaEmail {

    /** Envois du jour et du mois en cours. */
    public record Etat(int envoyesJour, int envoyesMois, int quotaJour, int quotaMois, boolean seuilAtteint) {
    }

    private final JdbcClient jdbc;
    private final Clock horloge;
    private final ProprietesQuotaEmail quota;
    private final ProprietesEmail email;
    private final AlerteAdminService alertes;
    private final TransactionTemplate transaction;

    public SuiviQuotaEmail(JdbcClient jdbc, Clock horloge, ProprietesQuotaEmail quota, ProprietesEmail email,
                           AlerteAdminService alertes, PlatformTransactionManager gestionnaire) {
        this.jdbc = jdbc;
        this.horloge = horloge;
        this.quota = quota;
        this.email = email;
        this.alertes = alertes;
        // Transaction à part : le compteur du jour n'est jamais verrouillé par la transaction de l'appelant
        this.transaction = new TransactionTemplate(gestionnaire);
        this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @EventListener
    public void surEmailEnvoye(EmailEnvoye evenement) {
        try {
            int[] totaux = transaction.execute(statut -> {
                int jour = jdbc.sql("""
                                insert into email_envoye_jour (jour, nombre) values (:jour, 1)
                                on conflict (jour) do update set nombre = email_envoye_jour.nombre + 1
                                returning nombre""")
                        .param("jour", Date.valueOf(aujourdhui()))
                        .query(Integer.class)
                        .single();
                return new int[] {jour, envoyesDepuis(aujourdhui().withDayOfMonth(1))};
            });
            prevenir("jour", totaux[0], quota.jour());
            prevenir("mois", totaux[1], quota.mois());
        } catch (RuntimeException e) {
            // Un compteur en panne ne doit pas faire échouer un envoi déjà parti
            log.error("Compteur d'e-mails non mis à jour : {}", e.getMessage());
        }
    }

    public Etat etat() {
        LocalDate jour = aujourdhui();
        int envoyesJour = envoyesDepuis(jour);
        int envoyesMois = envoyesDepuis(jour.withDayOfMonth(1));
        boolean atteint = (quota.jour() > 0 && envoyesJour >= quota.seuil(quota.jour()))
                || (quota.mois() > 0 && envoyesMois >= quota.seuil(quota.mois()));
        return new Etat(envoyesJour, envoyesMois, quota.jour(), quota.mois(), atteint);
    }

    private void prevenir(String periode, int envoyes, int maximum) {
        if (maximum <= 0) {
            return;
        }
        boolean partage = quota.partage() != null && !quota.partage().isBlank();
        String contexte = envoyes + " e-mails envoyés sur " + maximum + " autorisés par " + periode + " pour " + email.nomSite()
                + (partage ? ". Ce quota est PARTAGÉ avec " + quota.partage() + " (même compte chez le fournisseur) : ce compteur ne"
                        + " compte que les envois de cette boutique, la console du fournisseur fait foi" : "")
                + ". Au-delà du quota, les messages ne partent plus ; ceux qui concernent un client (commande, reçu, versement) "
                + "sont mis dans la liste « Messages à appeler ». Voir le guide « e-mails » pour passer à l'offre payante.";
        String boutique = " — " + email.nomSite();
        if (envoyes == maximum) {
            alertes.signaler("Quota d'e-mails du " + periode + " atteint" + boutique, contexte);
        } else if (envoyes == quota.seuil(maximum)) {
            alertes.signaler("Quota d'e-mails du " + periode + " bientôt atteint" + boutique, contexte);
        }
    }

    private int envoyesDepuis(LocalDate depuis) {
        return jdbc.sql("select coalesce(sum(nombre), 0) from email_envoye_jour where jour >= :depuis")
                .param("depuis", Date.valueOf(depuis))
                .query(Integer.class)
                .single();
    }

    private LocalDate aujourdhui() {
        return LocalDate.ofInstant(horloge.instant(), ZoneOffset.UTC);
    }
}
