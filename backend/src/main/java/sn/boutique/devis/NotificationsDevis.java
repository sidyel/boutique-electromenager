package sn.boutique.devis;

import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import sn.boutique.commande.service.GestionCommandeService;
import sn.boutique.noyau.alerte.AlerteAdminService;
import sn.boutique.noyau.config.ProprietesBoutique;
import sn.boutique.noyau.email.EmailService;
import sn.boutique.noyau.format.FormatFcfa;

/** E-mails des devis : accusé de réception, avis à l'équipe, envoi du devis, relance et visite. */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationsDevis {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.FRENCH);

    private final JdbcClient jdbc;
    private final EmailService emails;
    private final AlerteAdminService alertes;
    private final LienDevis liens;
    private final ProprietesBoutique proprietes;

    @Async
    @TransactionalEventListener
    void surDemande(DemandeDevisService.DemandeRecue evenement) {
        jdbc.sql("""
                        select d.reference, d.nom_client, d.telephone_client, d.email_client, d.type_projet, z.nom
                          from demande_devis d left join zone_livraison z on z.id = d.zone_id where d.id = :i
                        """)
                .param("i", evenement.demandeId())
                .query((rs, i) -> {
                    String reference = rs.getString(1);
                    alertes.signaler("Nouvelle demande de devis " + reference,
                            "%s (%s), %s, zone %s. %s/admin/devis".formatted(rs.getString(2), rs.getString(3),
                                    rs.getString(5), rs.getString(6), proprietes.urlSiteSansBarre()));
                    if (rs.getString(4) != null) {
                        envoyer(rs.getString(4), "Votre demande de devis " + reference, "devis-demande-recue",
                                variables(rs.getString(2), "Nous avons bien reçu votre demande. Nous vous appelons au "
                                        + rs.getString(3) + " pour la préciser.", reference, null, null));
                    }
                    return 0;
                }).list();
    }

    @Async
    @TransactionalEventListener
    void surEnvoi(DevisService.DevisEnvoye evenement) {
        envoyerDevis(evenement.devisId(), "Votre devis", "Votre devis est prêt. Vous pouvez le lire et l'accepter en ligne.");
    }

    /** Une commande sur devis annulée après des versements : l'argent est à rendre à la main. */
    @Async
    @TransactionalEventListener
    void surAnnulation(GestionCommandeService.CommandeAnnulee evenement) {
        jdbc.sql("""
                        select c.numero, sum(r.montant) from commande c join echeance_commande r on r.commande_id = c.id and r.statut = 'PAYEE'
                         where c.id = :c group by c.numero
                        """)
                .param("c", evenement.commandeId())
                .query((rs, i) -> {
                    alertes.signaler("Versements à rendre : commande " + rs.getString(1),
                            "La commande %s est annulée alors que %s ont été versés.".formatted(rs.getString(1),
                                    FormatFcfa.formater(rs.getLong(2))));
                    return 0;
                }).list();
    }

    /** @return faux si le client n'a pas d'adresse : l'équipe doit alors l'appeler */
    boolean relancer(long devisId) {
        return envoyerDevis(devisId, "Votre devis expire bientôt", "Votre devis expire bientôt.");
    }

    private boolean envoyerDevis(long devisId, String objet, String message) {
        return jdbc.sql("""
                        select numero, numero_version, nom_client, email_client, total, valable_jusqua from devis where id = :i
                        """)
                .param("i", devisId)
                .query((rs, i) -> {
                    String email = rs.getString(4);
                    if (email == null) {
                        return false;
                    }
                    String numero = DevisService.numeroAffiche(rs.getString(1), rs.getInt(2));
                    Map<String, Object> variables = variables(rs.getString(3), message, numero, liens.url(devisId),
                            DATE.format(rs.getDate(6).toLocalDate()));
                    variables.put("total", FormatFcfa.formater(rs.getLong(5)));
                    return envoyer(email, objet + " " + numero, "devis-envoye", variables);
                })
                .optional().orElse(false);
    }

    @Async
    @TransactionalEventListener
    void surVisite(VisiteService.VisitePlanifiee evenement) {
        jdbc.sql("""
                        select d.reference, d.nom_client, d.email_client, v.date_visite, v.creneau, v.prix
                          from visite_technique v join demande_devis d on d.id = v.demande_id where v.id = :i
                        """)
                .param("i", evenement.visiteId())
                .query((rs, i) -> {
                    if (rs.getString(3) != null) {
                        long prix = rs.getLong(6);
                        String message = "Notre technicien passera le %s, %s. %s".formatted(
                                DATE.format(rs.getDate(4).toLocalDate()),
                                sn.boutique.installation.modele.Creneau.valueOf(rs.getString(5)).libelle(),
                                prix == 0 ? "La visite est gratuite." : "La visite coûte " + FormatFcfa.formater(prix) + ".");
                        envoyer(rs.getString(3), "Visite technique : demande " + rs.getString(1), "devis-demande-recue",
                                variables(rs.getString(2), message, rs.getString(1), null, null));
                    }
                    return 0;
                }).list();
    }

    private static Map<String, Object> variables(String nom, String message, String numero, String lien, String validite) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("prenom", nom == null || nom.isBlank() ? "" : nom.strip().split("\\s+")[0]);
        variables.put("message", message);
        variables.put("numero", numero);
        variables.put("lien", lien);
        variables.put("validite", validite);
        return variables;
    }

    private boolean envoyer(String destinataire, String objet, String modele, Map<String, Object> variables) {
        try {
            return emails.envoyer(destinataire, objet, modele, variables);
        } catch (RuntimeException e) {
            log.error("E-mail de devis ({}) non envoyé", modele, e);
            return false;
        }
    }
}
