package sn.boutique.installation.web;

import java.time.LocalDate;
import java.util.List;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.commande.depot.CommandeDepot;
import sn.boutique.installation.dto.RendezVousDto.ChoixCreneau;
import sn.boutique.installation.dto.RendezVousDto.VueClient;
import sn.boutique.installation.service.DisponibiliteService.Jour;
import sn.boutique.installation.service.PlanningService;
import sn.boutique.installation.service.RendezVousService;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

@Tag(name = "Administration : rendez-vous d'installation")
@RestController
@RequestMapping("/api/admin/rendez-vous")
@RequiredArgsConstructor
public class AdminRendezVousControleur {

    private final PlanningService planning;
    private final RendezVousService service;
    private final CommandeDepot commandes;

    /** Rendez-vous d'une commande et créneaux qu'on peut proposer au client. */
    public record Fiche(VueClient rendezVous, List<Jour> creneaux) {
    }

    @GetMapping
    public PlanningService.Planning planning(@RequestParam(required = false) LocalDate du,
                                             @RequestParam(required = false) LocalDate au,
                                             @RequestParam(required = false) Long zone) {
        return planning.planning(du, au, zone);
    }

    @GetMapping("/a-fixer")
    public List<PlanningService.Ligne> aFixer() {
        return planning.aFixer();
    }

    @GetMapping("/a-appeler")
    public List<PlanningService.Ligne> aAppeler() {
        return planning.aAppeler();
    }

    /** 204 pour une commande sans installation ou annulée. */
    @GetMapping("/{numero}")
    public ResponseEntity<Fiche> fiche(@PathVariable String numero) {
        long id = id(numero);
        return service.vueClient(id).map(v -> ResponseEntity.ok(new Fiche(v, service.creneaux(id, false))))
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PutMapping("/{numero}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void fixer(@PathVariable String numero, @Valid @RequestBody ChoixCreneau choix) {
        service.fixerParAdmin(id(numero), choix.date(), choix.creneau());
    }

    @DeleteMapping("/{numero}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void annuler(@PathVariable String numero) {
        service.annulerParAdmin(id(numero));
    }

    @PostMapping("/{numero}/appele")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void appele(@PathVariable String numero) {
        service.marquerAppele(id(numero));
    }

    private long id(String numero) {
        return commandes.findByNumero(numero).orElseThrow(() -> new RessourceIntrouvableException("Commande", numero)).getId();
    }
}
