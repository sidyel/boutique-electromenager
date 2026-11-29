package sn.boutique.commande.web;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.administration.securite.ReauthentificationRequise;
import sn.boutique.commande.facture.RemiseClientService;
import sn.boutique.commande.facture.RemiseClientService.Etat;
import sn.boutique.commande.facture.RemiseClientService.Remise;
import sn.boutique.commande.facture.RemiseClientService.RemiseFaiteRequete;

/**
 * Argent à remettre au client en main propre (commande payée à la livraison). Administration seulement (règle dans
 * SecuriteConfig) ; « marquer remis » exige une réauthentification TOTP et est journalisé.
 */
@RestController
@RequestMapping("/api/admin/remises-client")
@RequiredArgsConstructor
public class AdminRemisesControleur {

    private final RemiseClientService remises;
    private final JournalAdministration journal;

    @GetMapping
    public ResponseEntity<List<Remise>> lister(@RequestParam(defaultValue = "A_REMETTRE") Etat etat) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(remises.lister(etat));
    }

    @Transactional
    @ReauthentificationRequise
    @PostMapping("/{id}/marquer-remis")
    public ResponseEntity<Remise> marquerRemis(@AuthenticationPrincipal Jwt jwt, @PathVariable long id,
                                               @Valid @RequestBody RemiseFaiteRequete requete) {
        Remise remise = remises.marquerRemise(id, Long.valueOf(jwt.getSubject()), requete);
        Map<String, Object> apres = new LinkedHashMap<>();
        apres.put("commande", remise.numeroCommande());
        apres.put("avoir", remise.avoir());
        apres.put("montant", remise.montantRemis());
        apres.put("moyen", remise.moyen());
        apres.put("remisPar", remise.remisPar());
        apres.put("remisLe", remise.dateRemise().toString());
        journal.enregistrer("REMISE_CLIENT_FAITE", "RemiseClient", id, Map.of("statut", "A_REMETTRE"), apres);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(remise);
    }
}
