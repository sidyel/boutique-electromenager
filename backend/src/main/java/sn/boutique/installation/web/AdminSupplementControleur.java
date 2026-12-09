package sn.boutique.installation.web;

import java.util.List;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.installation.dto.SupplementAdmin.Ligne;
import sn.boutique.installation.dto.SupplementAdmin.Requete;
import sn.boutique.installation.service.SupplementAdminService;

/** Supplements : administration seulement (règle dans SecuriteConfig). Réponses {@code no-store}. */
@RestController
@RequestMapping("/api/admin/supplements")
@RequiredArgsConstructor
public class AdminSupplementControleur {

    private final SupplementAdminService service;

    @GetMapping
    public ResponseEntity<List<Ligne>> lister() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.lister());
    }

    @PostMapping
    public ResponseEntity<Ligne> creer(@Valid @RequestBody Requete requete) {
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(service.creer(requete));
    }

    @PutMapping("/{id}")
    public ResponseEntity<Ligne> modifier(@PathVariable long id, @Valid @RequestBody Requete requete) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.modifier(id, requete));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> supprimer(@PathVariable long id) {
        service.supprimer(id);
        return ResponseEntity.noContent().build();
    }
}
