package sn.boutique.installation.web;

import java.time.Duration;

import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.installation.service.InstallationPublicService;

/** Pages publiques d'installation par service et par zone (référencement local). Public, sans donnée personnelle. */
@RestController
@RequestMapping("/api/installation")
@RequiredArgsConstructor
public class InstallationPublicControleur {

    private static final CacheControl CINQ_MINUTES = CacheControl.maxAge(Duration.ofMinutes(5)).cachePublic();

    private final InstallationPublicService service;

    @GetMapping
    public ResponseEntity<InstallationPublicService.Index> index() {
        return ResponseEntity.ok().cacheControl(CINQ_MINUTES).body(service.index());
    }

    @GetMapping("/{service}/{zone}")
    public ResponseEntity<InstallationPublicService.Page> page(@PathVariable("service") String slugService,
                                                              @PathVariable("zone") String slugZone) {
        return service.page(slugService, slugZone)
                .map(p -> ResponseEntity.ok().cacheControl(CINQ_MINUTES).body(p))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
