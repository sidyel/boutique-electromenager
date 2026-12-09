package sn.boutique.contenu.web;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.contenu.modele.ReglagesCalculateur;
import sn.boutique.contenu.service.CalculateurService;

/** Coefficients du calculateur : lecture publique ; modification par ADMIN et SUPER_ADMIN (règle de SecuriteConfig). */
@RestController
@RequiredArgsConstructor
public class CalculateurControleur {

    private final CalculateurService service;

    @GetMapping("/api/calculateur-climatisation")
    public ResponseEntity<ReglagesCalculateur> lire() {
        return ResponseEntity.ok().cacheControl(CacheControl.noCache()).body(service.lire());
    }

    @GetMapping("/api/admin/parametres/calculateur")
    public ResponseEntity<CalculateurService.ReglagesAdmin> lirePourAdmin() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.lirePourAdmin());
    }

    @PutMapping("/api/admin/parametres/calculateur")
    public ResponseEntity<CalculateurService.ReglagesAdmin> modifier(@RequestParam long version,
                                                                     @Valid @RequestBody ReglagesCalculateur reglages) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.modifier(version, reglages));
    }
}
