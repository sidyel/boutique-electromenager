package sn.boutique.installation.web;

import java.time.LocalDate;
import java.util.List;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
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
import sn.boutique.installation.modele.Creneau;
import sn.boutique.installation.service.AffectationService;
import sn.boutique.installation.service.LivraisonPrevueService;
import sn.boutique.installation.service.PlanningService;
import sn.boutique.installation.service.RendezVousService;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;

@Tag(name = "Administration : rendez-vous d'installation")
@RestController
@RequestMapping("/api/admin/rendez-vous")
@RequiredArgsConstructor
public class AdminRendezVousControleur {

    private final PlanningService planning;
    private final AffectationService affectation;
    private final RendezVousService service;
    private final CommandeDepot commandes;
    private final LivraisonPrevueService livraisonPrevue;

    /** @param forcer confirmation explicite d'un créneau complet ou sous le délai habituel */
    public record FixationRequete(@NotNull(message = "La date est obligatoire") LocalDate date,
                                  @NotNull(message = "Le créneau est obligatoire") Creneau creneau, Boolean forcer) {
    }

    /**
     * @param technicienId null pour retirer l'affectation
     * @param forcer       confirmation d'un technicien sans la compétence
     */
    public record AffectationRequete(Long technicienId, Boolean forcer) {
    }

    /** @param date nulle pour revenir à la date estimée */
    public record LivraisonRequete(LocalDate date) {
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
    public ResponseEntity<RendezVousService.FicheEquipe> fiche(@PathVariable String numero) {
        return service.ficheEquipe(id(numero)).map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PutMapping("/{numero}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void fixer(@PathVariable String numero, @Valid @RequestBody FixationRequete r) {
        service.fixerParAdmin(id(numero), r.date(), r.creneau(), Boolean.TRUE.equals(r.forcer()));
    }

    @GetMapping("/{numero}/suggestions")
    public List<AffectationService.Candidat> suggestions(@PathVariable String numero) {
        return affectation.suggestions(id(numero));
    }

    @PutMapping("/{numero}/technicien")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void affecter(@PathVariable String numero, @Valid @RequestBody AffectationRequete r) {
        affectation.affecter(id(numero), r.technicienId(), Boolean.TRUE.equals(r.forcer()));
    }

    /** Date de livraison prévue d'une commande (fixée ou estimée), avec ou sans rendez-vous d'installation. */
    @GetMapping("/{numero}/livraison")
    public LivraisonPrevueService.Fiche livraisonPrevue(@PathVariable String numero) {
        return livraisonPrevue.fiche(id(numero));
    }

    @PutMapping("/{numero}/livraison")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void livraison(@PathVariable String numero, @Valid @RequestBody LivraisonRequete r) {
        service.fixerLivraison(id(numero), r.date());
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
