package sn.boutique.contenu.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.administration.securite.ReauthentificationRequise;
import sn.boutique.contenu.service.ReglagesInterventionsService;
import sn.boutique.contenu.service.ReglagesInterventionsService.Reglages;

/**
 * Numéros marchands et conservation des photos. ADMIN et SUPER_ADMIN ; l'écriture exige un code TOTP récent : changer
 * un numéro marchand détourne les paiements.
 */
@RestController
@RequestMapping("/api/admin/parametres/interventions")
@RequiredArgsConstructor
public class AdminReglagesInterventionsControleur {

    private static final String NUMERO = "^$|^[+0-9][0-9 .]{3,28}$";
    private static final String NUMERO_ATTENDU = "Numéro ou code marchand : des chiffres, 4 à 29 caractères";

    private final ReglagesInterventionsService service;

    public record MiseAJour(
            @Pattern(regexp = NUMERO, message = NUMERO_ATTENDU) String numeroWave,
            @Pattern(regexp = NUMERO, message = NUMERO_ATTENDU) String numeroOrangeMoney,
            @NotNull(message = "La durée de conservation est obligatoire")
            @Min(value = 1, message = "Un mois au moins") @Max(value = 120, message = "120 mois au plus")
            Integer conservationPhotosMois) {
    }

    @GetMapping
    public ResponseEntity<Reglages> lire() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.lire());
    }

    @ReauthentificationRequise
    @PutMapping
    public ResponseEntity<Reglages> modifier(@RequestParam long version, @Valid @RequestBody MiseAJour requete) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.modifier(version,
                requete.numeroWave(), requete.numeroOrangeMoney(), requete.conservationPhotosMois()));
    }
}
