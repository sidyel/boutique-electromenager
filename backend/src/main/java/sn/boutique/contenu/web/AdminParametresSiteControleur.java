package sn.boutique.contenu.web;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.administration.securite.ReauthentificationRequise;
import sn.boutique.contenu.dto.ParametresSiteAdmin;
import sn.boutique.contenu.dto.ParametresSiteAdmin.BoutiquePhysique;
import sn.boutique.contenu.dto.ParametresSiteAdmin.Coordonnees;
import sn.boutique.contenu.dto.ParametresSiteAdmin.FicheProduit;
import sn.boutique.contenu.dto.ParametresSiteAdmin.Identite;
import sn.boutique.contenu.dto.ParametresSiteAdmin.Livraison;
import sn.boutique.contenu.dto.ParametresSiteAdmin.PaiementLivraison;
import sn.boutique.contenu.dto.ParametresSiteAdmin.SurCommande;
import sn.boutique.contenu.dto.ParametresSiteAdmin.Promesses;
import sn.boutique.contenu.dto.ParametresSiteAdmin.Retours;
import sn.boutique.contenu.dto.ParametresSiteAdmin.Suivi;
import sn.boutique.contenu.service.ParametresSiteAdminService;

/**
 * Paramètres du site dans le back-office, par section. ADMIN et SUPER_ADMIN (règle {@code /api/admin/parametres/**}
 * de SecuriteConfig). Chaque {@code PUT} reçoit la {@code version} lue (verrou optimiste) et renvoie les paramètres
 * complets à jour. Les textes libres qui citent un moyen de paiement inactif renvoient 409 {@code AVERTISSEMENT}
 * jusqu'à {@code confirmer=true}. Les réglages du paiement à la livraison exigent la réauthentification TOTP.
 */
@RestController
@RequestMapping("/api/admin/parametres/site")
@RequiredArgsConstructor
public class AdminParametresSiteControleur {

    private final ParametresSiteAdminService service;

    @GetMapping
    public ResponseEntity<ParametresSiteAdmin> lire() {
        return reponse(service.lire());
    }

    @PutMapping("/identite")
    public ResponseEntity<ParametresSiteAdmin> identite(@RequestParam long version, @Valid @RequestBody Identite section) {
        return reponse(service.modifierIdentite(version, section));
    }

    @PutMapping("/coordonnees")
    public ResponseEntity<ParametresSiteAdmin> coordonnees(@RequestParam long version, @Valid @RequestBody Coordonnees section) {
        return reponse(service.modifierCoordonnees(version, section));
    }

    @PutMapping("/boutique-physique")
    public ResponseEntity<ParametresSiteAdmin> boutiquePhysique(@RequestParam long version,
                                                                @Valid @RequestBody BoutiquePhysique section) {
        return reponse(service.modifierBoutiquePhysique(version, section));
    }

    @PutMapping("/retours")
    public ResponseEntity<ParametresSiteAdmin> retours(@RequestParam long version, @Valid @RequestBody Retours section) {
        return reponse(service.modifierRetours(version, section));
    }

    @PutMapping("/livraison")
    public ResponseEntity<ParametresSiteAdmin> livraison(@RequestParam long version,
                                                         @RequestParam(defaultValue = "false") boolean confirmer,
                                                         @Valid @RequestBody Livraison section) {
        return reponse(service.modifierLivraison(version, confirmer, section));
    }

    @ReauthentificationRequise
    @PutMapping("/paiement-livraison")
    public ResponseEntity<ParametresSiteAdmin> paiementLivraison(@RequestParam long version,
                                                                 @Valid @RequestBody PaiementLivraison section) {
        return reponse(service.modifierPaiementLivraison(version, section));
    }

    @ReauthentificationRequise
    @PutMapping("/sur-commande")
    public ResponseEntity<ParametresSiteAdmin> surCommande(@RequestParam long version,
                                                           @Valid @RequestBody SurCommande section) {
        return reponse(service.modifierSurCommande(version, section));
    }

    @PutMapping("/promesses")
    public ResponseEntity<ParametresSiteAdmin> promesses(@RequestParam long version,
                                                         @RequestParam(defaultValue = "false") boolean confirmer,
                                                         @Valid @RequestBody Promesses section) {
        return reponse(service.modifierPromesses(version, confirmer, section));
    }

    @PutMapping("/fiche-produit")
    public ResponseEntity<ParametresSiteAdmin> ficheProduit(@RequestParam long version, @Valid @RequestBody FicheProduit section) {
        return reponse(service.modifierFicheProduit(version, section));
    }

    @PutMapping("/suivi")
    public ResponseEntity<ParametresSiteAdmin> suivi(@RequestParam long version, @Valid @RequestBody Suivi section) {
        return reponse(service.modifierSuivi(version, section));
    }

    private static ResponseEntity<ParametresSiteAdmin> reponse(ParametresSiteAdmin corps) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(corps);
    }
}
