package sn.boutique.surcommande;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.administration.securite.ReauthentificationRequise;
import sn.boutique.commande.service.LimitesCommande;
import sn.boutique.commande.service.SuiviCommandeService;
import sn.boutique.echeancier.RetardsEcheancier;

/** Routes de la vente sur commande : page de suivi (client) et fiche de la commande (équipe). */
public final class SurCommandeControleurs {

    private SurCommandeControleurs() {
    }

    private static <T> ResponseEntity<T> prive(T corps) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(corps);
    }

    /** Corps des actions : un motif, une référence ou une précision, selon l'action. */
    public record Texte(String texte) {
    }

    /** Page de suivi : où en est la commande, « J'ai payé », demande d'annulation après un report. */
    @RestController
    @RequiredArgsConstructor
    public static class SuiviSurCommandeControleur {

        private final SuiviCommandeService suivi;
        private final SurCommandeService service;
        private final LimitesCommande limites;

        /** 204 si la commande n'est pas sur commande. */
        @GetMapping("/api/commandes/suivi/{jeton}/sur-commande")
        ResponseEntity<SurCommandeService.Suivi> lire(HttpServletRequest http, @PathVariable String jeton) {
            limites.suivi(http.getRemoteAddr());
            return service.suivi(suivi.commandeDuJeton(jeton).getId()).map(SurCommandeControleurs::prive)
                    .orElseGet(() -> ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build());
        }

        @PostMapping("/api/commandes/suivi/{jeton}/sur-commande/paiement-declare")
        ResponseEntity<Void> declarer(HttpServletRequest http, @PathVariable String jeton, @RequestBody Texte corps) {
            limites.suivi(http.getRemoteAddr());
            service.declarerPaiement(suivi.commandeDuJeton(jeton), corps == null ? null : corps.texte());
            return ResponseEntity.noContent().build();
        }

        @PostMapping("/api/commandes/suivi/{jeton}/sur-commande/demande-annulation")
        ResponseEntity<Void> demanderAnnulation(HttpServletRequest http, @PathVariable String jeton) {
            limites.suivi(http.getRemoteAddr());
            service.demanderAnnulation(suivi.commandeDuJeton(jeton));
            return ResponseEntity.noContent().build();
        }
    }

    /** Liste « À acheter chez le fournisseur » : toute l'équipe ; prix d'achat et fournisseur, l'administration. */
    @RestController
    @RequiredArgsConstructor
    public static class AdminAchatsSurCommandeControleur {

        private final AchatsSurCommandeService achats;

        @GetMapping("/api/admin/sur-commande/a-acheter")
        ResponseEntity<java.util.List<AchatsSurCommandeService.LigneAAcheter>> lister(
                org.springframework.security.core.Authentication authentification) {
            return prive(achats.lister(estAdministration(authentification)));
        }

        @org.springframework.web.bind.annotation.PutMapping("/api/admin/sur-commande/lignes/{ligneId}/achat")
        AchatsSurCommandeService.LigneAAcheter renseigner(@PathVariable long ligneId,
                                                           @RequestBody AchatsSurCommandeService.Achat corps) {
            return achats.renseigner(ligneId, corps);
        }

        static boolean estAdministration(org.springframework.security.core.Authentication authentification) {
            return authentification != null && authentification.getAuthorities().stream()
                    .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN") || a.getAuthority().equals("ROLE_SUPER_ADMIN"));
        }
    }

    /**
     * Fiche de la commande : la relation client vérifie, demande l'acompte, suspend l'annulation, constate l'arrivée ;
     * l'administration décide de l'argent (réouverture après un paiement tardif, annulation avec remboursement).
     */
    @RestController
    @RequiredArgsConstructor
    public static class AdminSurCommandeControleur {

        private final SurCommandeService service;

        private static String auteur() {
            return JournalAdministration.acteurCourant().email();
        }

        @GetMapping("/api/admin/commandes/{numero}/sur-commande")
        ResponseEntity<SurCommandeService.Etat> etat(@PathVariable String numero) {
            return prive(service.etat(numero));
        }

        @PostMapping("/api/admin/commandes/{numero}/sur-commande/demande-acompte")
        SurCommandeService.Etat demanderAcompte(@PathVariable String numero) {
            return service.demanderAcompte(numero, auteur());
        }

        @PostMapping("/api/admin/commandes/{numero}/sur-commande/annulation")
        ResponseEntity<Void> annuler(@PathVariable String numero, @RequestBody(required = false) Texte corps) {
            service.annulerIndisponible(numero, corps == null ? null : corps.texte(), auteur());
            return ResponseEntity.noContent().build();
        }

        @PostMapping("/api/admin/commandes/{numero}/sur-commande/paiement-a-verifier")
        SurCommandeService.Etat paiementAVerifier(@PathVariable String numero) {
            return service.marquerPaiementAVerifier(numero, auteur());
        }

        @PostMapping("/api/admin/commandes/{numero}/sur-commande/arrivee")
        SurCommandeService.Etat arrivee(@PathVariable String numero) {
            return service.reserverArrivee(numero, auteur());
        }

        @PostMapping("/api/admin/commandes/{numero}/sur-commande/reouverture")
        @ReauthentificationRequise
        SurCommandeService.Etat rouvrir(@PathVariable String numero) {
            return service.rouvrir(numero, auteur());
        }

        @PostMapping("/api/admin/commandes/{numero}/sur-commande/annulation-remboursement")
        @ReauthentificationRequise
        RetardsEcheancier.Remboursement annulerEtRembourser(@PathVariable String numero, @RequestBody Texte corps) {
            return service.annulerEtRembourser(numero, corps == null ? null : corps.texte(), auteur());
        }
    }
}
