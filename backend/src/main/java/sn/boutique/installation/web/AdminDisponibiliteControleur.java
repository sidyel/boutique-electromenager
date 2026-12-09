package sn.boutique.installation.web;

import java.time.LocalDate;
import java.util.Set;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.installation.modele.Creneau;
import sn.boutique.installation.service.ReglagesRendezVousService;

@Tag(name = "Administration : capacités et jours fermés")
@RestController
@RequestMapping("/api/admin/disponibilites")
@RequiredArgsConstructor
public class AdminDisponibiliteControleur {

    private final ReglagesRendezVousService service;

    public record ExceptionRequete(@NotNull Long zoneId, @NotNull LocalDate date, Creneau creneau,
                                   @NotNull @Min(0) @Max(1000) Integer capacite, @Size(max = 200) String motif) {
    }

    public record JourFermeRequete(@NotBlank @Size(max = 100) String libelle) {
    }

    public record HebdomadairesRequete(@NotNull @Size(max = 6) Set<@Min(1) @Max(7) Integer> jours) {
    }

    @GetMapping
    public ReglagesRendezVousService.Reglages lire() {
        return service.lire();
    }

    @PutMapping("/exceptions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void definir(@Valid @RequestBody ExceptionRequete r) {
        service.definirException(r.zoneId(), r.date(), r.creneau(), r.capacite(), r.motif());
    }

    @DeleteMapping("/exceptions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void supprimer(@PathVariable long id) {
        service.supprimerException(id);
    }

    @PutMapping("/jours-fermes/{date}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void fermer(@PathVariable LocalDate date, @Valid @RequestBody JourFermeRequete r) {
        service.fermerJour(date, r.libelle());
    }

    @DeleteMapping("/jours-fermes/{date}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void rouvrir(@PathVariable LocalDate date) {
        service.rouvrirJour(date);
    }

    @PutMapping("/jours-hebdomadaires")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void hebdomadaires(@Valid @RequestBody HebdomadairesRequete r) {
        service.definirJoursHebdomadaires(r.jours());
    }
}
