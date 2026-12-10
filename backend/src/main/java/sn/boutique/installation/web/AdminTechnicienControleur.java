package sn.boutique.installation.web;

import java.time.LocalDate;
import java.util.Set;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.installation.service.ProfilTechnicienService;
import sn.boutique.installation.service.ProfilTechnicienService.MotifAbsence;

/** Compétences, zones et absences : écriture réservée à l'administration (voir SecuriteConfig). */
@Tag(name = "Administration : techniciens")
@RestController
@RequestMapping("/api/admin/techniciens")
@RequiredArgsConstructor
public class AdminTechnicienControleur {

    private final ProfilTechnicienService service;

    public record ProfilRequete(@NotNull @Size(max = 200) Set<@NotNull Long> prestationIds,
                                @NotNull @Size(max = 200) Set<@NotNull Long> zoneIds) {
    }

    public record AbsenceRequete(@NotNull(message = "La date de début est obligatoire") LocalDate du,
                                 @NotNull(message = "La date de fin est obligatoire") LocalDate au,
                                 @NotNull(message = "Le motif est obligatoire") MotifAbsence motif) {
    }

    @GetMapping
    public ProfilTechnicienService.Equipe lister() {
        return service.lister();
    }

    @PutMapping("/{id}/profil")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void enregistrer(@PathVariable long id, @Valid @RequestBody ProfilRequete r) {
        service.enregistrer(id, r.prestationIds(), r.zoneIds());
    }

    @PostMapping("/{id}/absences")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void ajouterAbsence(@PathVariable long id, @Valid @RequestBody AbsenceRequete r) {
        service.ajouterAbsence(id, r.du(), r.au(), r.motif());
    }

    @DeleteMapping("/{id}/absences/{absence}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void supprimerAbsence(@PathVariable long id, @PathVariable long absence) {
        service.supprimerAbsence(id, absence);
    }
}
