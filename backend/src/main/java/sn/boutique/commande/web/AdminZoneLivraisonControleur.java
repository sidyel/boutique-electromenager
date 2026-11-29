package sn.boutique.commande.web;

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
import sn.boutique.commande.dto.ZoneLivraisonAdmin.Ligne;
import sn.boutique.commande.dto.ZoneLivraisonAdmin.Requete;
import sn.boutique.commande.service.ZoneLivraisonAdminService;

/** Zones de livraison et tarifs : administration seulement (règle dans SecuriteConfig). Réponses {@code no-store}. */
@RestController
@RequestMapping("/api/admin/zones-livraison")
@RequiredArgsConstructor
public class AdminZoneLivraisonControleur {

    private final ZoneLivraisonAdminService service;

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

    /** Refusée (409 {@code ZONE_UTILISEE}) si des commandes utilisent la zone : il faut alors la désactiver. */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> supprimer(@PathVariable long id) {
        service.supprimer(id);
        return ResponseEntity.noContent().build();
    }
}
