package sn.boutique.noyau.alerte;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import sn.boutique.noyau.email.EmailAbandonne;
import sn.boutique.noyau.email.ProprietesEmail;

/**
 * Liste « à appeler » des messages importants qui n'ont pas pu partir par e-mail (confirmation de commande, reçu,
 * versement, devis, rendez-vous, remboursement) : ils ne se perdent pas, l'équipe appelle le client. Chaque ajout
 * prévient aussi l'équipe, en nommant la boutique.
 */
@Service
@RequiredArgsConstructor
public class MessagesAAppeler {

    public record Ligne(long id, OffsetDateTime creeLe, String sujet, String destinataire, String raison, OffsetDateTime traiteLe) {
    }

    private final JdbcClient jdbc;
    private final Clock horloge;
    private final AlerteAdminService alertes;
    private final ProprietesEmail email;

    @EventListener
    public void surEmailAbandonne(EmailAbandonne e) {
        jdbc.sql("""
                        insert into message_a_appeler (cree_le, modele, sujet, destinataire, raison)
                        values (:c, :m, :s, :d, :r)
                        """)
                .param("c", OffsetDateTime.ofInstant(horloge.instant(), ZoneOffset.UTC)).param("m", e.modele())
                .param("s", limiter(e.sujet(), 300)).param("d", limiter(e.destinataire(), 254)).param("r", e.quota() ? "QUOTA" : "ECHEC")
                .update();
        // Sans l'adresse du client dans l'alerte : seulement le sujet, qui porte le numéro de commande
        alertes.signaler("[" + email.nomSite() + "] Client à appeler : e-mail non parti",
                "« %s » n'a pas pu être envoyé (%s). Voir la liste « Messages à appeler » de l'administration.".formatted(e.sujet(),
                        e.quota() ? "quota d'e-mails du fournisseur atteint" : "échec d'envoi"));
    }

    public List<Ligne> lister(boolean traites) {
        return jdbc.sql("""
                        select id, cree_le, sujet, destinataire, raison, traite_le from message_a_appeler
                         where (traite_le is not null) = :t order by cree_le desc, id desc limit 200
                        """)
                .param("t", traites)
                .query((rs, i) -> new Ligne(rs.getLong(1), rs.getObject(2, OffsetDateTime.class), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getObject(6, OffsetDateTime.class)))
                .list();
    }

    public long ouverts() {
        return jdbc.sql("select count(*) from message_a_appeler where traite_le is null").query(Long.class).single();
    }

    /** @return faux si le message n'existe pas ou est déjà traité */
    public boolean marquerTraite(long id) {
        return jdbc.sql("update message_a_appeler set traite_le = :t where id = :id and traite_le is null")
                .param("t", OffsetDateTime.ofInstant(horloge.instant(), ZoneOffset.UTC)).param("id", id).update() == 1;
    }

    private static String limiter(String texte, int max) {
        return texte == null ? "" : texte.length() <= max ? texte : texte.substring(0, max);
    }
}
