package sn.boutique.contenu.web;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.contenu.depot.ParametresSiteDepot;
import sn.boutique.contenu.modele.ParametresSite;
import sn.boutique.noyau.erreur.RegleMetierException;

/**
 * Réglages du service client (6b) : message WhatsApp prérempli de l'écran de confirmation et destinataires de l'e-mail
 * envoyé à chaque nouvelle commande. Jamais exposés au public. ADMIN et SUPER_ADMIN (règle dans SecuriteConfig).
 */
@RestController
@RequestMapping("/api/admin/parametres/commandes")
@RequiredArgsConstructor
public class AdminParametresCommandesControleur {

    private static final int DESTINATAIRES_MAX = 10;
    private static final String ADRESSE = "^[^\\s@,;]+@[^\\s@,;]+\\.[^\\s@,;]{2,}$";

    private final ParametresSiteDepot depot;
    private final JournalAdministration journal;

    public record ParametresCommandes(String messageWhatsappConfirmation, List<String> emailsNouvellesCommandes) {
    }

    public record MiseAJour(
            @NotBlank(message = "Le message est obligatoire")
            @Size(max = 500, message = "Le message ne doit pas dépasser 500 caractères") String messageWhatsappConfirmation,
            @Size(max = DESTINATAIRES_MAX, message = "10 destinataires au plus") List<@Size(max = 254) String> emailsNouvellesCommandes) {
    }

    @GetMapping
    @Transactional(readOnly = true)
    public ResponseEntity<ParametresCommandes> lire() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(vue(parametres()));
    }

    @PutMapping
    @Transactional
    public ResponseEntity<ParametresCommandes> modifier(@Valid @RequestBody MiseAJour requete) {
        ParametresSite p = parametres();
        Set<String> adresses = new LinkedHashSet<>();
        for (String brute : requete.emailsNouvellesCommandes() == null ? List.<String>of() : requete.emailsNouvellesCommandes()) {
            String adresse = brute == null ? "" : brute.strip().toLowerCase();
            if (adresse.isEmpty()) {
                continue;
            }
            if (!adresse.matches(ADRESSE)) {
                throw new RegleMetierException("EMAIL_INVALIDE", "Adresse e-mail invalide : " + adresse);
            }
            adresses.add(adresse);
        }
        Map<String, Object> avant = Map.of("destinataires", lister(p.getEmailsNouvellesCommandes()).size());
        p.setMessageWhatsappConfirmation(requete.messageWhatsappConfirmation().strip());
        p.setEmailsNouvellesCommandes(String.join(",", adresses));
        journal.enregistrer("PARAMETRES_COMMANDES_MODIFIES", "ParametresSite", "1", avant,
                Map.of("destinataires", adresses.size()));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(vue(p));
    }

    /** Adresses enregistrées (séparées par des virgules), sans blancs ni doublons. */
    public static List<String> lister(String valeur) {
        if (valeur == null || valeur.isBlank()) {
            return List.of();
        }
        return Arrays.stream(valeur.split(",")).map(String::strip).filter(a -> !a.isEmpty()).toList();
    }

    private ParametresCommandes vue(ParametresSite p) {
        return new ParametresCommandes(p.getMessageWhatsappConfirmation(), lister(p.getEmailsNouvellesCommandes()));
    }

    private ParametresSite parametres() {
        return depot.findById(ParametresSite.ID_UNIQUE).orElseThrow();
    }
}
