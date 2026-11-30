package sn.boutique.relationclient.web;

import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.relationclient.dto.RelationClient.PageConversions;
import sn.boutique.relationclient.service.ConversionAdminService;

/** Journal des conversions publicitaires : lecture seule, ADMIN et SUPER_ADMIN (règle dans SecuriteConfig). */
@RestController
@RequestMapping("/api/admin/conversions")
@RequiredArgsConstructor
public class AdminConversionControleur {

    private static final int TAILLE_MAX = 100;

    private final ConversionAdminService conversions;

    @GetMapping
    public ResponseEntity<PageConversions> lister(@RequestParam(required = false) String statut,
                                                  @RequestParam(required = false) String plateforme,
                                                  @RequestParam(defaultValue = "1") int page,
                                                  @RequestParam(defaultValue = "25") int taille) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(conversions.lister(statut, plateforme, Math.max(page, 1), Math.clamp(taille, 1, TAILLE_MAX)));
    }
}
