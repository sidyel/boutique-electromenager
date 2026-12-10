package sn.boutique.installation.web;

import java.time.LocalDate;

import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.installation.service.InterventionService;
import sn.boutique.installation.service.PlanningTechniciensService;

@Tag(name = "Administration : planning des techniciens")
@RestController
@RequestMapping("/api/admin/rendez-vous/planning")
@RequiredArgsConstructor
public class AdminPlanningControleur {

    private final PlanningTechniciensService planning;
    private final InterventionService interventions;

    @GetMapping
    public PlanningTechniciensService.Vue vue(@RequestParam(required = false) LocalDate du,
                                              @RequestParam(defaultValue = "7") int jours) {
        return planning.vue(du, jours);
    }

    /** Contient les coordonnées des clients : jamais mise en cache. */
    @GetMapping("/feuille-de-route")
    public ResponseEntity<InterventionService.FeuilleDeRoute> feuilleDeRoute(@RequestParam long technicien,
                                                                             @RequestParam LocalDate date) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(interventions.feuilleDeRoute(technicien, date));
    }
}
