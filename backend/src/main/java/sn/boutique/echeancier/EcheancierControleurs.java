package sn.boutique.echeancier;

import java.util.List;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.administration.securite.ReauthentificationRequise;
import sn.boutique.authentification.securite.GenerateurJetons;
import sn.boutique.commande.depot.CommandeDepot;
import sn.boutique.commande.service.LimitesCommande;
import sn.boutique.noyau.erreur.RessourceIntrouvableException;
import sn.boutique.panier.service.ProprietesPanier;
import sn.boutique.panier.service.PanierService.Demandeur;

/** Routes du paiement en plusieurs fois : tunnel et suivi (client), réglages et versements (équipe). */
public final class EcheancierControleurs {

    private EcheancierControleurs() {
    }

    private static <T> ResponseEntity<T> prive(T corps) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(corps);
    }

    @RestController
    @RequiredArgsConstructor
    public static class ClientEcheancierControleur {

        private final ApercuEcheancier apercu;
        private final EcheancierService echeancier;
        private final CommandeDepot commandeDepot;
        private final LimitesCommande limites;
        private final ProprietesPanier proprietesPanier;

        /** Les versements proposés pour le panier du visiteur, avec le détail de chaque échéance. */
        @GetMapping("/api/commandes/echeanciers")
        ResponseEntity<EcheancierService.Propositions> proposer(@AuthenticationPrincipal Jwt jwt, HttpServletRequest http,
                                                                @RequestParam(required = false) Long zoneId) {
            limites.suivi(http.getRemoteAddr());
            Demandeur demandeur = new Demandeur(jwt == null ? null : Long.valueOf(jwt.getSubject()), jetonPanier(http));
            return prive(apercu.pour(demandeur, zoneId));
        }

        @GetMapping("/api/commandes/suivi/{jeton}/echeancier")
        @Transactional(readOnly = true)
        ResponseEntity<EcheancierService.Etat> suivi(HttpServletRequest http, @PathVariable String jeton) {
            limites.suivi(http.getRemoteAddr());
            var commande = commandeDepot.findByEmpreinteJetonSuivi(GenerateurJetons.empreinte(jeton))
                    .filter(c -> c.getModePaiement().parVersements())
                    .orElseThrow(() -> new RessourceIntrouvableException("Commande", "suivi"));
            return prive(echeancier.etat(commande));
        }

        private String jetonPanier(HttpServletRequest http) {
            if (http.getCookies() != null) {
                for (Cookie cookie : http.getCookies()) {
                    if (proprietesPanier.cookie().nom().equals(cookie.getName())) {
                        return cookie.getValue();
                    }
                }
            }
            return null;
        }
    }

    @RestController
    @RequiredArgsConstructor
    public static class AdminEcheancierControleur {

        private final ReglageEcheancierService reglages;
        private final EcheancierService echeancier;
        private final EligibiliteEcheancier eligibilite;

        @GetMapping("/api/admin/reglages-echeancier")
        ResponseEntity<ReglageEcheancierService.Reglages> lireReglages() {
            return prive(reglages.lire());
        }

        @PutMapping("/api/admin/reglages-echeancier")
        ReglageEcheancierService.Reglages regler(@Valid @RequestBody ReglageEcheancierService.Reglages corps) {
            return reglages.modifier(corps);
        }

        @GetMapping("/api/admin/commandes/{numero}/echeancier")
        ResponseEntity<EcheancierService.Etat> etat(@PathVariable String numero) {
            return prive(echeancier.etat(numero));
        }

        @PostMapping("/api/admin/commandes/{numero}/echeancier/versements")
        @ReauthentificationRequise
        EcheancierService.Etat verser(@PathVariable String numero, @Valid @RequestBody EcheancierService.Saisie corps) {
            var acteur = JournalAdministration.acteurCourant();
            return echeancier.enregistrer(numero, corps, acteur.id(), acteur.email());
        }

        @GetMapping("/api/admin/echeancier/eligibilite")
        ResponseEntity<EligibiliteEcheancier.Vue> lireEligibilite() {
            return prive(eligibilite.lire());
        }

        @PutMapping("/api/admin/echeancier/eligibilite/categories/{id}")
        EligibiliteEcheancier.Vue categorie(@PathVariable long id, @RequestBody EligibiliteEcheancier.Choix choix) {
            return eligibilite.categorie(id, choix.autorise());
        }

        @PutMapping("/api/admin/echeancier/eligibilite/produits/{id}")
        EligibiliteEcheancier.Vue produit(@PathVariable long id, @RequestBody EligibiliteEcheancier.Choix choix) {
            return eligibilite.produit(id, choix.autorise());
        }
    }
}
