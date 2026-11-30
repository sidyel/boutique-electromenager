package sn.boutique.tableaudebord.web;

import java.time.LocalDate;

import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.tableaudebord.dto.TableauDeBord.Actions;
import sn.boutique.tableaudebord.dto.TableauDeBord.Chiffres;
import sn.boutique.tableaudebord.service.TableauDeBordService;

/**
 * Tableau de bord : les compteurs d'actions sont ouverts à toute l'équipe (chacun ne voit que ce qu'il peut traiter), les
 * chiffres sur période sont réservés à l'administration (règle dans SecuriteConfig). Lecture seule, jamais mis en cache.
 */
@RestController
@RequestMapping("/api/admin/tableau-de-bord")
@RequiredArgsConstructor
public class AdminTableauDeBordControleur {

    private final TableauDeBordService service;

    @GetMapping("/actions")
    public ResponseEntity<Actions> actions() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.actions(JournalAdministration.acteurCourant().role()));
    }

    /** {@code du} et {@code au} (AAAA-MM-JJ, inclus) ; sans eux : les 30 derniers jours. */
    @GetMapping("/chiffres")
    public ResponseEntity<Chiffres> chiffres(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate du,
                                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate au) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.chiffres(du, au));
    }
}
