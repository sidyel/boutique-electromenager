package sn.boutique.installation.web;

import java.util.List;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.commande.service.AccesCommandeClient;
import sn.boutique.installation.dto.RendezVousDto.ChoixCreneau;
import sn.boutique.installation.dto.RendezVousDto.VueClient;
import sn.boutique.installation.service.DisponibiliteService.Jour;
import sn.boutique.installation.service.LienRendezVous;
import sn.boutique.installation.service.RendezVousService;

/**
 * Rendez-vous côté client, par trois accès équivalents : lien de suivi de la commande, espace client, lien « choisir mon
 * créneau » des e-mails. 204 si la commande n'a pas (ou plus) d'installation à planifier.
 */
@Tag(name = "Rendez-vous d'installation")
@RestController
@RequiredArgsConstructor
public class RendezVousControleur {

    private final RendezVousService service;
    private final AccesCommandeClient acces;
    private final LienRendezVous liens;

    /** Rendez-vous et créneaux proposés (jamais de nombre de places). */
    public record Fiche(VueClient rendezVous, List<Jour> creneaux) {
    }

    // ------------------------------------------------------------------ lien de suivi

    @GetMapping("/api/commandes/suivi/{jeton}/rendez-vous")
    public ResponseEntity<Fiche> parSuivi(@PathVariable String jeton) {
        return fiche(acces.parSuivi(jeton));
    }

    @PutMapping("/api/commandes/suivi/{jeton}/rendez-vous")
    public ResponseEntity<Fiche> choisirParSuivi(@PathVariable String jeton, @Valid @RequestBody ChoixCreneau choix) {
        return choisir(acces.parSuivi(jeton), choix);
    }

    @DeleteMapping("/api/commandes/suivi/{jeton}/rendez-vous")
    public ResponseEntity<Fiche> annulerParSuivi(@PathVariable String jeton) {
        return annuler(acces.parSuivi(jeton));
    }

    // ------------------------------------------------------------------ espace client

    @GetMapping("/api/compte/commandes/{numero}/rendez-vous")
    public ResponseEntity<Fiche> parCompte(@AuthenticationPrincipal Jwt jwt, @PathVariable String numero) {
        return fiche(acces.parCompte(numero, Long.parseLong(jwt.getSubject())));
    }

    @PutMapping("/api/compte/commandes/{numero}/rendez-vous")
    public ResponseEntity<Fiche> choisirParCompte(@AuthenticationPrincipal Jwt jwt, @PathVariable String numero,
                                                  @Valid @RequestBody ChoixCreneau choix) {
        return choisir(acces.parCompte(numero, Long.parseLong(jwt.getSubject())), choix);
    }

    @DeleteMapping("/api/compte/commandes/{numero}/rendez-vous")
    public ResponseEntity<Fiche> annulerParCompte(@AuthenticationPrincipal Jwt jwt, @PathVariable String numero) {
        return annuler(acces.parCompte(numero, Long.parseLong(jwt.getSubject())));
    }

    // ------------------------------------------------------------------ lien des e-mails

    @GetMapping("/api/rendez-vous/{jeton}")
    public ResponseEntity<Fiche> parLien(@PathVariable String jeton) {
        return fiche(liens.commandeDe(jeton));
    }

    @PutMapping("/api/rendez-vous/{jeton}")
    public ResponseEntity<Fiche> choisirParLien(@PathVariable String jeton, @Valid @RequestBody ChoixCreneau choix) {
        return choisir(liens.commandeDe(jeton), choix);
    }

    @DeleteMapping("/api/rendez-vous/{jeton}")
    public ResponseEntity<Fiche> annulerParLien(@PathVariable String jeton) {
        return annuler(liens.commandeDe(jeton));
    }

    private ResponseEntity<Fiche> fiche(long commandeId) {
        return service.vueClient(commandeId)
                .map(v -> ResponseEntity.ok().cacheControl(CacheControl.noStore())
                        .body(new Fiche(v, v.peutChoisir() ? service.creneaux(commandeId, true) : List.of())))
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    private ResponseEntity<Fiche> choisir(long commandeId, ChoixCreneau choix) {
        service.choisirParClient(commandeId, choix.date(), choix.creneau());
        return fiche(commandeId);
    }

    private ResponseEntity<Fiche> annuler(long commandeId) {
        service.annulerParClient(commandeId);
        return fiche(commandeId);
    }
}
