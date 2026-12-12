package sn.boutique.apresvente.web;

import java.util.List;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.apresvente.dto.SavClient;
import sn.boutique.apresvente.modele.ObjetSav;
import sn.boutique.apresvente.service.GarantieService;
import sn.boutique.apresvente.service.SavClientService;
import sn.boutique.media.StockageMedia;
import sn.boutique.noyau.config.OpenApiConfig;

/** Après-vente du client connecté : commandes concernées, garantie, envoi de photos, demandes et suivi. */
@RestController
@RequestMapping("/api/compte/sav")
@RequiredArgsConstructor
public class SavClientControleur {

    private final SavClientService service;

    @Operation(summary = "Mes commandes livrées et leurs appareils, pour ouvrir une demande", security = @SecurityRequirement(name = OpenApiConfig.SCHEMA_JWT))
    @GetMapping("/commandes")
    public ResponseEntity<List<SavClient.CommandeEligible>> commandes(@AuthenticationPrincipal Jwt jwt) {
        return prive(service.commandes(id(jwt)));
    }

    @Operation(summary = "Ce qui est couvert ou payant, avant d'envoyer la demande", security = @SecurityRequirement(name = OpenApiConfig.SCHEMA_JWT))
    @GetMapping("/garantie")
    public ResponseEntity<GarantieService.Couverture> garantie(@AuthenticationPrincipal Jwt jwt, @RequestParam String commande,
                                                              @RequestParam(required = false) Long ligne, @RequestParam ObjetSav objet) {
        return prive(service.couverture(id(jwt), commande, ligne, objet));
    }

    @Operation(summary = "Signature d'envoi d'une photo (fichier privé du dossier sav)", security = @SecurityRequirement(name = OpenApiConfig.SCHEMA_JWT))
    @PostMapping("/photos/signature")
    public ResponseEntity<StockageMedia.SignatureEnvoi> signer(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody SavClient.DemandePhoto demande) {
        return prive(service.signerPhoto(id(jwt), demande.cle()));
    }

    @Operation(summary = "Ouvrir une demande d'après-vente", security = @SecurityRequirement(name = OpenApiConfig.SCHEMA_JWT))
    @PostMapping
    public ResponseEntity<SavClient.Detail> creer(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody SavClient.Creation requete) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(service.creer(id(jwt), requete));
    }

    @Operation(summary = "Mes demandes d'après-vente", security = @SecurityRequirement(name = OpenApiConfig.SCHEMA_JWT))
    @GetMapping
    public ResponseEntity<List<SavClient.Ligne>> lister(@AuthenticationPrincipal Jwt jwt) {
        return prive(service.lister(id(jwt)));
    }

    @Operation(summary = "Une de mes demandes : statut, garantie, passage prévu, messages", security = @SecurityRequirement(name = OpenApiConfig.SCHEMA_JWT))
    @GetMapping("/{id}")
    public ResponseEntity<SavClient.Detail> detail(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
        return prive(service.detail(id(jwt), id));
    }

    private static long id(Jwt jwt) {
        return Long.parseLong(jwt.getSubject());
    }

    private static <T> ResponseEntity<T> prive(T corps) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(corps);
    }
}
