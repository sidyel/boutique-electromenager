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
import sn.boutique.commande.paiement.PaiementService;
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

    static ResponseEntity<byte[]> pdf(RecuPaiementService.Recu recu) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("Pragma", "no-cache")
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Disposition", org.springframework.http.ContentDisposition.attachment()
                        .filename(recu.nomFichier()).build().toString())
                .contentType(org.springframework.http.MediaType.APPLICATION_PDF).body(recu.contenu());
    }

    /** Reçus et échéancier d'une commande depuis le compte du client. */
    @RestController
    @RequiredArgsConstructor
    public static class CompteEcheancierControleur {

        private final sn.boutique.commande.service.AccesCommandeClient acces;
        private final EcheancierService echeancier;
        private final RecuPaiementService recus;
        private final CommandeDepot commandeDepot;

        @GetMapping("/api/compte/commandes/{numero}/echeancier")
        @Transactional(readOnly = true)
        ResponseEntity<EcheancierService.Etat> echeancier(@AuthenticationPrincipal Jwt jwt, @PathVariable String numero) {
            long id = acces.parCompte(numero, Long.parseLong(jwt.getSubject()));
            return prive(echeancier.etat(commandeDepot.findById(id).orElseThrow()));
        }

        @GetMapping("/api/compte/commandes/{numero}/recus/{numeroRecu}")
        ResponseEntity<byte[]> recu(@AuthenticationPrincipal Jwt jwt, @PathVariable String numero, @PathVariable String numeroRecu) {
            return pdf(recus.recu(acces.parCompte(numero, Long.parseLong(jwt.getSubject())), numeroRecu));
        }
    }

    @RestController
    @RequiredArgsConstructor
    public static class ClientEcheancierControleur {

        private final ApercuEcheancier apercu;
        private final EcheancierService echeancier;
        private final CommandeDepot commandeDepot;
        private final LimitesCommande limites;
        private final ProprietesPanier proprietesPanier;
        private final LienEcheancier liens;
        private final PaiementService paiementService;
        private final RecuPaiementService recus;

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

        /** « Mes versements » depuis le lien des e-mails (rappels, reçus) : l'échéancier de cette seule commande. */
        @GetMapping("/api/echeancier/{jeton}")
        @Transactional(readOnly = true)
        ResponseEntity<EcheancierService.Etat> parLien(HttpServletRequest http, @PathVariable String jeton) {
            limites.suivi(http.getRemoteAddr());
            var commande = commandeDepot.findById(liens.commandeDe(jeton))
                    .filter(c -> c.getModePaiement().avecEcheancier())
                    .orElseThrow(() -> new RessourceIntrouvableException("Versements", "lien"));
            return prive(echeancier.etat(commande));
        }

        /** Page de paiement du prestataire pour le prochain versement. */
        @PostMapping("/api/echeancier/{jeton}/paiement")
        ResponseEntity<java.util.Map<String, String>> payer(HttpServletRequest http, @PathVariable String jeton) {
            limites.suivi(http.getRemoteAddr());
            String numero = commandeDepot.findById(liens.commandeDe(jeton)).map(c -> c.getNumero())
                    .orElseThrow(() -> new RessourceIntrouvableException("Versements", "lien"));
            return prive(java.util.Map.of("urlPaiement", paiementService.reprendre(numero)));
        }

        @GetMapping("/api/echeancier/{jeton}/recus/{numeroRecu}")
        ResponseEntity<byte[]> recuParLien(HttpServletRequest http, @PathVariable String jeton, @PathVariable String numeroRecu) {
            limites.suivi(http.getRemoteAddr());
            return pdf(recus.recu(liens.commandeDe(jeton), numeroRecu));
        }

        @GetMapping("/api/commandes/suivi/{jeton}/recus/{numeroRecu}")
        ResponseEntity<byte[]> recuParSuivi(HttpServletRequest http, @PathVariable String jeton, @PathVariable String numeroRecu) {
            limites.suivi(http.getRemoteAddr());
            long id = commandeDepot.findByEmpreinteJetonSuivi(GenerateurJetons.empreinte(jeton))
                    .orElseThrow(() -> new RessourceIntrouvableException("Commande", "suivi")).getId();
            return pdf(recus.recu(id, numeroRecu));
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
        private final RetardsEcheancier retards;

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

        /** Commandes dont une échéance est impayée après le délai de grâce alors que le client a déjà versé : à appeler. */
        @GetMapping("/api/admin/echeancier/retards")
        ResponseEntity<List<RetardsEcheancier.Retard>> retards() {
            return prive(retards.aTraiter());
        }

        @PostMapping("/api/admin/commandes/{numero}/echeancier/prolongation")
        @ReauthentificationRequise
        ResponseEntity<Void> prolonger(@PathVariable String numero, @RequestBody RetardsEcheancier.Prolongation corps) {
            retards.prolonger(numero, corps, JournalAdministration.acteurCourant().email());
            return ResponseEntity.noContent().build();
        }

        @PostMapping("/api/admin/commandes/{numero}/echeancier/annulation")
        @ReauthentificationRequise
        RetardsEcheancier.Remboursement annuler(@PathVariable String numero, @RequestBody RetardsEcheancier.Annulation corps) {
            return retards.annulerEtRembourser(numero, corps, JournalAdministration.acteurCourant().email());
        }

        @GetMapping("/api/admin/echeancier/remboursements")
        ResponseEntity<List<RetardsEcheancier.Remboursement>> remboursements() {
            return prive(retards.remboursements());
        }

        public record Rembourse(String reference) {
        }

        @PostMapping("/api/admin/echeancier/remboursements/{id}/fait")
        @ReauthentificationRequise
        ResponseEntity<Void> rembourse(@PathVariable long id, @RequestBody Rembourse corps) {
            retards.marquerRembourse(id, corps.reference(), JournalAdministration.acteurCourant().email());
            return ResponseEntity.noContent().build();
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
