package sn.boutique.devis;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.administration.securite.ReauthentificationRequise;
import sn.boutique.media.StockageMedia;

/** Routes des devis : publiques (demande, lien client) et de l'équipe. */
public final class DevisControleurs {

    private DevisControleurs() {
    }

    private static <T> ResponseEntity<T> prive(T corps) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(corps);
    }

    private static ResponseEntity<byte[]> pdf(byte[] octets) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"devis.pdf\"").body(octets);
    }

    @RestController
    @RequiredArgsConstructor
    public static class DevisPublicControleur {

        private final DemandeDevisService demandes;
        private final AcceptationDevisService acceptation;
        private final ReglageDevisService reglages;

        @PostMapping("/api/demandes-devis")
        @ResponseStatus(HttpStatus.CREATED)
        DemandeDevisService.Recue demander(@Valid @RequestBody DemandeDevisService.Creation corps, HttpServletRequest requete) {
            return demandes.creer(corps, requete.getRemoteAddr(), requete.getHeader("User-Agent"));
        }

        /** Prix de la visite technique, affiché sur le formulaire. */
        @GetMapping("/api/demandes-devis/visite")
        Map<String, Object> visite() {
            var r = reglages.lire();
            return Map.of("prix", r.visitePrix(), "deductible", r.visiteDeductible());
        }

        @PostMapping("/api/demandes-devis/{reference}/photos/{cle}")
        StockageMedia.SignatureEnvoi preparer(@PathVariable String reference, @PathVariable UUID cle,
                                              @RequestHeader("X-Jeton-Photos") String jeton) {
            return demandes.preparerPhoto(reference, jeton, cle);
        }

        @PostMapping("/api/demandes-devis/{reference}/photos/{cle}/confirmation")
        @ResponseStatus(HttpStatus.NO_CONTENT)
        void confirmer(@PathVariable String reference, @PathVariable UUID cle, @RequestHeader("X-Jeton-Photos") String jeton) {
            demandes.confirmerPhoto(reference, jeton, cle);
        }

        @GetMapping("/api/mon-devis/{jeton}")
        ResponseEntity<AcceptationDevisService.VueClient> voir(@PathVariable String jeton) {
            return prive(acceptation.voir(jeton));
        }

        @GetMapping("/api/mon-devis/{jeton}/pdf")
        ResponseEntity<byte[]> telecharger(@PathVariable String jeton) {
            return pdf(acceptation.pdf(jeton));
        }

        @PostMapping("/api/mon-devis/{jeton}/acceptation")
        ResponseEntity<AcceptationDevisService.VueClient> accepter(@PathVariable String jeton,
                @Valid @RequestBody AcceptationDevisService.Acceptation corps, HttpServletRequest requete) {
            return prive(acceptation.accepter(jeton, corps, requete.getRemoteAddr(), requete.getHeader(HttpHeaders.USER_AGENT)));
        }

        @PostMapping("/api/mon-devis/{jeton}/refus")
        ResponseEntity<AcceptationDevisService.VueClient> refuser(@PathVariable String jeton,
                @Valid @RequestBody AcceptationDevisService.Refus corps, HttpServletRequest requete) {
            return prive(acceptation.refuser(jeton, corps, requete.getRemoteAddr()));
        }
    }

    @RestController
    @RequiredArgsConstructor
    public static class AdminDevisControleur {

        private final DemandeDevisService demandes;
        private final DevisService devis;
        private final VisiteService visites;
        private final ReglageDevisService reglages;

        @GetMapping("/api/admin/demandes-devis")
        ResponseEntity<List<DemandeDevisService.Resume>> lister(@RequestParam(required = false) String statut) {
            return prive(demandes.lister(statut));
        }

        record Demande(DemandeDevisService.Fiche demande, List<VisiteService.Visite> visites, List<DevisService.Resume> devis) {
        }

        @GetMapping("/api/admin/demandes-devis/{id}")
        ResponseEntity<Demande> fiche(@PathVariable long id) {
            return prive(new Demande(demandes.fiche(id), visites.deLaDemande(id), devis.deLaDemande(id)));
        }

        @PostMapping("/api/admin/demandes-devis/{id}/clore")
        @ResponseStatus(HttpStatus.NO_CONTENT)
        void clore(@PathVariable long id) {
            demandes.clore(id);
        }

        @PostMapping("/api/admin/demandes-devis/{id}/visite")
        VisiteService.Visite planifier(@PathVariable long id, @Valid @RequestBody VisiteService.Planification corps) {
            return visites.planifier(id, corps);
        }

        @GetMapping("/api/admin/visites")
        ResponseEntity<List<VisiteService.Visite>> visites(@RequestParam LocalDate du, @RequestParam LocalDate au) {
            return prive(visites.entre(du, au));
        }

        @DeleteMapping("/api/admin/visites/{id}")
        @ResponseStatus(HttpStatus.NO_CONTENT)
        void annuler(@PathVariable long id) {
            visites.annuler(id);
        }

        @PostMapping("/api/admin/visites/{id}/compte-rendu")
        @ResponseStatus(HttpStatus.NO_CONTENT)
        void terminer(@PathVariable long id, @Valid @RequestBody VisiteService.CompteRendu corps) {
            visites.terminer(id, null, corps);
        }

        @PostMapping("/api/admin/visites/{id}/reglement")
        @ReauthentificationRequise
        VisiteService.Visite encaisser(@PathVariable long id, @Valid @RequestBody VisiteService.Paiement corps) {
            return visites.encaisser(id, corps);
        }

        @GetMapping("/api/admin/devis")
        ResponseEntity<List<DevisService.Resume>> devis(@RequestParam(required = false) String statut) {
            return prive(devis.lister(statut));
        }

        @GetMapping("/api/admin/devis/statistiques")
        ResponseEntity<DevisService.Statistiques> statistiques() {
            return prive(devis.statistiques());
        }

        @GetMapping("/api/admin/devis/choix")
        ResponseEntity<List<DevisService.Choix>> choix(@RequestParam String q) {
            return prive(devis.choisir(q));
        }

        @GetMapping("/api/admin/devis/{id}")
        ResponseEntity<DevisService.Vue> lire(@PathVariable long id) {
            return prive(devis.fiche(id));
        }

        @GetMapping("/api/admin/devis/{id}/pdf")
        ResponseEntity<byte[]> telecharger(@PathVariable long id) {
            return pdf(devis.pdf(id));
        }

        @PostMapping("/api/admin/devis")
        @ResponseStatus(HttpStatus.CREATED)
        DevisService.Vue creer(@Valid @RequestBody DevisService.Saisie corps) {
            return devis.fiche(devis.creer(corps));
        }

        @PutMapping("/api/admin/devis/{id}")
        DevisService.Vue modifier(@PathVariable long id, @Valid @RequestBody DevisService.Saisie corps) {
            return devis.fiche(devis.modifier(id, corps));
        }

        @PostMapping("/api/admin/devis/{id}/duplication")
        @ResponseStatus(HttpStatus.CREATED)
        DevisService.Vue dupliquer(@PathVariable long id) {
            return devis.fiche(devis.dupliquer(id));
        }

        @PostMapping("/api/admin/devis/{id}/envoi")
        DevisService.Vue envoyer(@PathVariable long id) {
            return devis.envoyer(id);
        }

        @GetMapping("/api/admin/reglages-devis")
        ReglageDevisService.Reglages reglages() {
            return reglages.lire();
        }

        @PutMapping("/api/admin/reglages-devis")
        ReglageDevisService.Reglages regler(@Valid @RequestBody ReglageDevisService.Reglages corps) {
            return reglages.modifier(corps);
        }
    }

    @RestController
    @RequiredArgsConstructor
    public static class AdminReglementControleur {

        private final ReglementService reglements;

        @GetMapping("/api/admin/commandes/{numero}/reglements")
        ResponseEntity<ReglementService.Etat> etat(@PathVariable String numero) {
            return prive(reglements.etat(numero));
        }

        @PostMapping("/api/admin/commandes/{numero}/reglements")
        @ReauthentificationRequise
        ReglementService.Etat enregistrer(@PathVariable String numero, @Valid @RequestBody ReglementService.Saisie corps) {
            var acteur = sn.boutique.administration.journal.JournalAdministration.acteurCourant();
            return reglements.enregistrer(numero, corps, acteur.id(), acteur.email());
        }

        @PostMapping("/api/admin/commandes/{numero}/reservation-stock")
        ReglementService.Etat reserver(@PathVariable String numero) {
            return reglements.reserverStock(numero);
        }
    }

    @RestController
    @RequiredArgsConstructor
    public static class TechnicienVisiteControleur {

        private final VisiteService visites;

        @GetMapping("/api/technicien/visites")
        ResponseEntity<List<VisiteService.Visite>> miennes() {
            return prive(visites.duTechnicien(moi()));
        }

        @PostMapping("/api/technicien/visites/{id}/compte-rendu")
        @ResponseStatus(HttpStatus.NO_CONTENT)
        void terminer(@PathVariable long id, @Valid @RequestBody VisiteService.CompteRendu corps) {
            visites.terminer(id, moi(), corps);
        }

        private static long moi() {
            return sn.boutique.administration.journal.JournalAdministration.acteurCourant().id();
        }
    }
}
