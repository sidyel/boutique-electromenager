package sn.boutique.installation.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.administration.securite.ReauthentificationRequise;
import sn.boutique.installation.service.CaisseService;

/** Caisse des techniciens : administration seulement ; solder une caisse exige un code TOTP récent. */
@RestController
@RequestMapping("/api/admin/caisse")
@RequiredArgsConstructor
public class AdminCaisseControleur {

    public record RemiseRequete(@NotNull Long montantAttendu,
                                @NotNull(message = "Le montant remis est obligatoire") @PositiveOrZero Long montantRemis,
                                @Size(max = 500) String motif) {
    }

    public record RapprochementRequete(
            @NotBlank(message = "La référence de la transaction est obligatoire") @Size(max = 80) String reference) {
    }

    private final CaisseService caisse;

    @GetMapping
    public ResponseEntity<CaisseService.Vue> vue() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(caisse.vue());
    }

    @ReauthentificationRequise
    @PostMapping("/encaissements/{id}/rapprochement")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void rapprocher(@AuthenticationPrincipal Jwt jwt, @PathVariable long id,
                           @Valid @RequestBody RapprochementRequete requete) {
        caisse.rapprocher(id, Long.parseLong(jwt.getSubject()), requete.reference());
    }

    @ReauthentificationRequise
    @PostMapping("/{technicienId}/remises")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remettre(@AuthenticationPrincipal Jwt jwt, @PathVariable long technicienId,
                         @Valid @RequestBody RemiseRequete requete) {
        caisse.remettre(technicienId, Long.parseLong(jwt.getSubject()), requete.montantAttendu(), requete.montantRemis(),
                requete.motif());
    }
}
