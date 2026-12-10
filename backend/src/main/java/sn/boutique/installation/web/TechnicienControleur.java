package sn.boutique.installation.web;

import java.util.UUID;

import jakarta.validation.Valid;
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
import sn.boutique.installation.dto.InterventionDto.Action;
import sn.boutique.installation.dto.InterventionDto.DemandePhoto;
import sn.boutique.installation.dto.InterventionDto.Intervention;
import sn.boutique.installation.dto.InterventionDto.Tournee;
import sn.boutique.installation.service.InterventionService;
import sn.boutique.installation.service.PhotosInterventionService;

/** Espace du technicien : réservé au rôle TECHNICIEN, compte actif revérifié à chaque appel. */
@RestController
@RequestMapping("/api/technicien")
@RequiredArgsConstructor
public class TechnicienControleur {

    private final InterventionService interventions;
    private final PhotosInterventionService photos;

    @GetMapping("/interventions")
    public ResponseEntity<Tournee> tournee(@AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(interventions.tournee(id(jwt)));
    }

    @PostMapping("/interventions/{rendezVousId}/actions")
    public ResponseEntity<Intervention> agir(@AuthenticationPrincipal Jwt jwt, @PathVariable long rendezVousId,
                                             @Valid @RequestBody Action action) {
        return interventions.agir(id(jwt), rendezVousId, action).map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PostMapping("/interventions/{rendezVousId}/photos")
    public PhotosInterventionService.PreparationEnvoi preparerPhoto(@AuthenticationPrincipal Jwt jwt,
            @PathVariable long rendezVousId, @Valid @RequestBody DemandePhoto demande) {
        return photos.preparer(id(jwt), rendezVousId, demande);
    }

    @PostMapping("/interventions/{rendezVousId}/photos/{cle}/confirmation")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void confirmerPhoto(@AuthenticationPrincipal Jwt jwt, @PathVariable long rendezVousId, @PathVariable UUID cle) {
        photos.confirmer(id(jwt), rendezVousId, cle);
    }

    private static long id(Jwt jwt) {
        return Long.parseLong(jwt.getSubject());
    }
}
