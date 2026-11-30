package sn.boutique.contenu.web;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.contenu.service.ParametresSiteAdminService;
import sn.boutique.contenu.service.ParametresSiteAdminService.Messages;

/**
 * Réglages du service client (6b, alignés en 6f-1) : message WhatsApp prérempli de l'écran de confirmation et
 * destinataires de l'e-mail envoyé à chaque nouvelle commande. Jamais exposés au public. ADMIN et SUPER_ADMIN (règle dans
 * SecuriteConfig).
 * <p>
 * Comme les autres réglages : {@code version} lue obligatoire (409 {@code MODIFICATION_CONCURRENTE}), 409
 * {@code AVERTISSEMENT} si le message cite un moyen de paiement inactif tant que {@code confirmer=true} manque, journal.
 */
@RestController
@RequestMapping("/api/admin/parametres/commandes")
@RequiredArgsConstructor
public class AdminParametresCommandesControleur {

    private static final int DESTINATAIRES_MAX = 10;

    private final ParametresSiteAdminService service;

    public record MiseAJour(
            @NotBlank(message = "Le message est obligatoire")
            @Size(max = 500, message = "Le message ne doit pas dépasser 500 caractères") String messageWhatsappConfirmation,
            @Size(max = DESTINATAIRES_MAX, message = "10 destinataires au plus") List<@Size(max = 254) String> emailsNouvellesCommandes) {
    }

    @GetMapping
    public ResponseEntity<Messages> lire() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.lireMessages());
    }

    @PutMapping
    public ResponseEntity<Messages> modifier(@RequestParam long version, @RequestParam(defaultValue = "false") boolean confirmer,
                                             @Valid @RequestBody MiseAJour requete) {
        Messages messages = service.modifierMessages(version, confirmer, requete.messageWhatsappConfirmation(),
                requete.emailsNouvellesCommandes());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(messages);
    }

    /** Adresses enregistrées (séparées par des virgules), sans blancs ni doublons. */
    public static List<String> lister(String valeur) {
        return ParametresSiteAdminService.listerAdresses(valeur);
    }
}
