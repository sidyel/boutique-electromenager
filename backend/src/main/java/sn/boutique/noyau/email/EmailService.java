package sn.boutique.noyau.email;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.thymeleaf.ITemplateEngine;
import org.thymeleaf.context.Context;
import sn.boutique.noyau.config.ProprietesBoutique;

/**
 * Envoi des e-mails transactionnels, mis en forme par les modèles Thymeleaf de {@code templates/emails/}.
 * <p>
 * Appelé depuis des écouteurs asynchrones (après validation de la transaction) : un serveur SMTP lent
 * ou indisponible ne ralentit ni ne fait échouer la requête de l'utilisateur. Plusieurs tentatives,
 * puis abandon journalisé (sans le contenu, qui peut contenir un lien secret).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmailService {

    private static final Locale FRANCAIS = Locale.FRENCH;
    /**
     * E-mails dont l'absence laisse un client dans l'incertitude (commande, reçu, versement, devis, rendez-vous,
     * remboursement) : s'ils ne partent pas, le client est ajouté à la liste « à appeler ».
     */
    static final Set<String> MODELES_IMPORTANTS = Set.of("commande-recue", "commande-statut", "lien-suivi", "facture-emise",
            "avoir-emis", "echeancier-message", "devis-envoye", "devis-demande-recue", "rendez-vous", "rendez-vous-rappel",
            "paiement-a-rembourser", "intervention-terminee", "sav-statut");

    private final JavaMailSender expediteurMail;
    private final ITemplateEngine moteurModeles;
    private final ProprietesEmail proprietes;
    private final ProprietesBoutique proprietesBoutique;
    private final ApplicationEventPublisher evenements;

    /** Pièce jointe : nom de fichier, contenu et type MIME. */
    public record PieceJointe(String nom, byte[] octets, String type) {
    }

    /**
     * @param modele    nom du modèle sous {@code templates/emails/}, sans extension
     * @param variables variables du modèle ; {@code nomSite} et {@code urlSite} sont ajoutées
     */
    public boolean envoyer(String destinataire, String sujet, String modele, Map<String, Object> variables) {
        return envoyer(destinataire, sujet, modele, variables, List.of());
    }

    /**
     * Comme {@link #envoyer(String, String, String, Map)} avec des pièces jointes. Le message est toujours
     * multipart/alternative : version texte (dérivée du HTML) et version HTML.
     *
     * @return faux si toutes les tentatives ont échoué (l'échec est journalisé, aucune exception)
     */
    public boolean envoyer(String destinataire, String sujet, String modele, Map<String, Object> variables,
                        List<PieceJointe> pieces) {
        String html = rendre(modele, sujet, variables);
        for (int tentative = 1; tentative <= proprietes.tentatives(); tentative++) {
            try {
                expediteurMail.send(message(destinataire, sujet, html, pieces));
                log.info("E-mail « {} » envoyé (modèle {})", sujet, modele);
                evenements.publishEvent(new EmailEnvoye(modele));
                return true;
            } catch (MailException | MessagingException e) {
                // Quota refusé : réessayer ne sert à rien (la limite ne bouge pas dans la minute) et ferait attendre
                boolean quota = refusePourQuota(e);
                if (quota || tentative == proprietes.tentatives()) {
                    log.error("Échec définitif de l'envoi de l'e-mail (modèle {}) après {} tentative(s){} : {}",
                            modele, tentative, quota ? " (quota du fournisseur)" : "", e.getMessage());
                    if (MODELES_IMPORTANTS.contains(modele)) {
                        evenements.publishEvent(new EmailAbandonne(modele, sujet, destinataire, quota));
                    }
                    return false;
                }
                log.warn("Échec de l'envoi de l'e-mail (modèle {}), tentative {} : {}", modele, tentative, e.getMessage());
                attendre(Duration.ofSeconds(2L * tentative));
            }
        }
        return false;
    }

    /** Le fournisseur refuse pour dépassement de quota ou de débit (Resend : « daily_quota_exceeded », « 429 »). */
    static boolean refusePourQuota(Exception e) {
        String texte = String.valueOf(e.getMessage()).toLowerCase(Locale.ROOT);
        return texte.contains("quota") || texte.contains("429") || texte.contains("rate limit") || texte.contains("too many");
    }

    String rendre(String modele, String sujet, Map<String, Object> variables) {
        Map<String, Object> toutes = new HashMap<>(variables);
        toutes.put("sujet", sujet);
        toutes.put("nomSite", proprietes.nomSite());
        toutes.put("urlSite", proprietesBoutique.urlSite());
        return moteurModeles.process("emails/" + modele, new Context(FRANCAIS, toutes));
    }

    private MimeMessage message(String destinataire, String sujet, String html, List<PieceJointe> pieces)
            throws MessagingException {
        MimeMessage message = expediteurMail.createMimeMessage();
        MimeMessageHelper aide = new MimeMessageHelper(message, MimeMessageHelper.MULTIPART_MODE_MIXED_RELATED,
                "UTF-8");
        aide.setFrom(proprietes.expediteur());
        aide.setTo(destinataire);
        aide.setSubject(sujet);
        // Texte puis HTML : multipart/alternative
        aide.setText(HtmlVersTexte.convertir(html), html);
        for (PieceJointe piece : pieces) {
            aide.addAttachment(piece.nom(), new ByteArrayResource(piece.octets()), piece.type());
        }
        return message;
    }

    private static void attendre(Duration duree) {
        try {
            Thread.sleep(duree);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
