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
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.administration.securite.ReauthentificationRequise;
import sn.boutique.authentification.service.JetonAccesService;
import sn.boutique.commande.facture.AvoirService.AvoirRequete;
import sn.boutique.commande.facture.EcartEncaissementService;
import sn.boutique.commande.facture.EcartEncaissementService.ComplementRequete;
import sn.boutique.commande.facture.EcartEncaissementService.CloturePerteRequete;
import sn.boutique.commande.facture.EcartEncaissementService.EcartAFaire;
import sn.boutique.commande.facture.EcartEncaissementService.EcartCloture;
import sn.boutique.commande.facture.EcartEncaissementService.Regularisation;
import sn.boutique.commande.facture.RetourClientService;
import sn.boutique.commande.facture.RetourClientService.RetourRequete;
import sn.boutique.commande.facture.RetourClientService.RetourResultat;

/**
 * Retour client et régularisation des écarts d'encaissement. Réservé à l'administration (règle dans SecuriteConfig) ;
 * chaque geste exige une réauthentification TOTP (ADR 0009 §8) et laisse une ligne dans le journal, sans donnée client.
 */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminRetourClientControleur {

    private final RetourClientService retours;
    private final EcartEncaissementService ecarts;
    private final JournalAdministration journal;

    /** Avoir + remise en stock + paiement « à rembourser » en une seule transaction. */
    @Transactional
    @ReauthentificationRequise
    @PostMapping("/commandes/{numero}/retour-client")
    public ResponseEntity<RetourResultat> retourner(@AuthenticationPrincipal Jwt jwt, @PathVariable String numero,
                                                    @Valid @RequestBody RetourRequete requete) {
        RetourResultat resultat = retours.retourner(numero, auteur(jwt), requete);
        Map<String, Object> apres = new LinkedHashMap<>();
        apres.put("avoir", resultat.avoir().numero());
        apres.put("totalAvoir", resultat.avoir().totalTtc());
        apres.put("remisEnStock", resultat.remisEnStock());
        apres.put("argentARendre", resultat.argentARendre());
        apres.put("remboursement", resultat.remboursement().name());
        journal.enregistrer("RETOUR_CLIENT", "Commande", numero, null, apres, requete.motif());
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(resultat);
    }

    @GetMapping("/ecarts-encaissement")
    @Transactional(readOnly = true)
    public ResponseEntity<List<EcartAFaire>> lister() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ecarts.lister());
    }

    /** Écarts clôturés en perte : consultables, et repris dans l'export comptable de leur période. */
    @GetMapping("/ecarts-encaissement/clotures")
    @Transactional(readOnly = true)
    public ResponseEntity<List<EcartCloture>> listerClotures() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ecarts.listerClotures());
    }

    /** Clôture l'écart en perte, sans avoir (petit écart de monnaie) : motif obligatoire, code TOTP, journalisé. */
    @Transactional
    @ReauthentificationRequise
    @PostMapping("/commandes/{numero}/ecart/perte")
    public ResponseEntity<Regularisation> cloturerEnPerte(@AuthenticationPrincipal Jwt jwt, @PathVariable String numero,
                                                          @Valid @RequestBody CloturePerteRequete requete) {
        long montant = ecarts.lister().stream().filter(e -> e.numero().equals(numero)).mapToLong(e -> e.ecart()).findFirst()
                .orElse(0);
        Regularisation r = ecarts.cloturerEnPerte(numero, auteur(jwt), requete);
        journal.enregistrer("ECART_CLOTURE_PERTE", "Commande", numero, Map.of("ecart", montant),
                Map.of("perte", montant, "ecartRestant", r.ecartRestant()), requete.motif());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(r);
    }

    /** Régularisation par un avoir (sans remise en stock) : l'écart diminue du montant de l'avoir. */
    @Transactional
    @ReauthentificationRequise
    @PostMapping("/commandes/{numero}/ecart/avoir")
    public ResponseEntity<Regularisation> regulariserParAvoir(@AuthenticationPrincipal Jwt jwt, @PathVariable String numero,
                                                              @Valid @RequestBody AvoirRequete requete) {
        Regularisation r = ecarts.regulariserParAvoir(numero, auteur(jwt), requete);
        journal.enregistrer("ECART_REGULARISE_AVOIR", "Commande", numero, null,
                Map.of("avoir", r.avoir().numero(), "totalAvoir", r.avoir().totalTtc(), "ecartRestant", r.ecartRestant()),
                requete.motif());
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(r);
    }

    /** Régularisation par un encaissement complémentaire (le client a payé le reste). */
    @Transactional
    @ReauthentificationRequise
    @PostMapping("/commandes/{numero}/ecart/encaissement")
    public ResponseEntity<Regularisation> encaisserComplement(@AuthenticationPrincipal Jwt jwt, @PathVariable String numero,
                                                              @Valid @RequestBody ComplementRequete requete) {
        Regularisation r = ecarts.encaisserComplement(numero, auteur(jwt), Long.valueOf(jwt.getSubject()), requete);
        journal.enregistrer("ECART_REGULARISE_ENCAISSEMENT", "Commande", numero, null,
                Map.of("montant", requete.montant(), "moyen", requete.moyen().name(), "ecartRestant", r.ecartRestant()));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(r);
    }

    private static String auteur(Jwt jwt) {
        return jwt.getClaimAsString(JetonAccesService.REVENDICATION_EMAIL);
    }
}
