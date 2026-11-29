package sn.boutique.commande.web;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import sn.boutique.administration.journal.JournalAdministration;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Page;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.authentification.service.JetonAccesService;
import sn.boutique.catalogue.dto.PageReponse;
import sn.boutique.commande.depot.CommandeDepot;
import sn.boutique.commande.facture.EncaissementService;
import sn.boutique.commande.facture.EncaissementService.LivraisonRequete;
import sn.boutique.commande.facture.EncaissementService.LivraisonResultat;
import sn.boutique.commande.modele.Commande;
import sn.boutique.commande.modele.ModeLivraison;
import sn.boutique.commande.modele.MotifAnnulation;
import sn.boutique.commande.modele.ModePaiement;
import sn.boutique.commande.modele.StatutCommande;
import sn.boutique.commande.service.DetailCommandeAdminService;
import sn.boutique.commande.service.GestionCommandeService;

/**
 * Commandes pour le service client ({@code /api/admin/commandes}, rôles internes).
 * <p>
 * Le service client appelle chaque commande à la livraison, puis la <strong>confirme</strong> ou l'<strong>annule</strong>.
 * Une commande non confirmée dans le délai réglé est annulée automatiquement (stock libéré).
 */
@RestController
@RequestMapping("/api/admin/commandes")
@RequiredArgsConstructor
public class AdminCommandeControleur {

    private static final int TAILLE_MAX = 100;

    private final CommandeDepot commandeDepot;
    private final GestionCommandeService gestion;
    private final EncaissementService encaissement;
    private final JournalAdministration journal;
    private final DetailCommandeAdminService detail;
    private final Clock horloge;

    /**
     * @param telephone numéro complet : le service client doit pouvoir rappeler le client
     */
    public record CommandeAdminResume(String numero, Instant dateCreation, Instant expireLe, StatutCommande statut,
                                      String nomClient, String telephone, String email, ModeLivraison modeLivraison,
                                      ModePaiement modePaiement, long total) {

        static CommandeAdminResume de(Commande c) {
            return new CommandeAdminResume(c.getNumero(), c.getDateCreation(), c.getExpireLe(), c.getStatut(),
                    c.getNomClient(), c.getTelephoneClient(), c.getEmailClient(), c.getModeLivraison(),
                    c.getModePaiement(), c.getTotal());
        }
    }

    /**
     * @param motif     motif choisi dans la liste (jamais {@code DELAI_DEPASSE})
     * @param precision texte libre, obligatoire pour « AUTRE »
     */
    public record AnnulationRequete(
            @NotNull(message = "Le motif est obligatoire") MotifAnnulation motif,
            @Size(max = 500, message = "La précision ne doit pas dépasser 500 caractères") String precision) {
    }

    /**
     * Par défaut : les commandes à la livraison en attente de confirmation, les plus anciennes d'abord. L'ETag change dès
     * que la file change : l'écran la réinterroge toutes les 30 s et reçoit 304 tant que rien n'a bougé.
     */
    @GetMapping
    public ResponseEntity<PageReponse<CommandeAdminResume>> lister(
            @RequestParam(defaultValue = "EN_ATTENTE_CONFIRMATION") StatutCommande statut,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int taille,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String siEtagDifferent) {
        int tailleBornee = Math.clamp(taille, 1, TAILLE_MAX);
        int pageBornee = Math.max(page, 1);
        String etag = "W/\"" + detail.signature(statut) + "-" + pageBornee + "-" + tailleBornee + "\"";
        if (etag.equals(siEtagDifferent)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).header(HttpHeaders.ETAG, etag)
                    .cacheControl(CacheControl.noStore()).build();
        }
        Page<Commande> resultat = commandeDepot.findByStatutOrderByDateCreationAsc(statut,
                PageRequest.of(pageBornee - 1, tailleBornee));
        return ResponseEntity.ok().header(HttpHeaders.ETAG, etag).cacheControl(CacheControl.noStore()).body(PageReponse.de(
                resultat.map(CommandeAdminResume::de).getContent(), pageBornee, tailleBornee,
                resultat.getTotalElements()));
    }

    /** Fiche complète : contenu, historique du numéro de téléphone, liens d'appel et WhatsApp. */
    @GetMapping("/{numero}")
    public ResponseEntity<DetailCommandeAdminService.Detail> fiche(@PathVariable String numero) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(detail.detail(numero));
    }

    /** Commande suivante à confirmer (la plus ancienne après celle-ci) : 204 s'il n'y en a plus. */
    @GetMapping("/a-confirmer/suivante")
    public ResponseEntity<CommandeAdminResume> suivante(@RequestParam(required = false, defaultValue = "") String apres) {
        List<Commande> suivantes = commandeDepot.findByStatutAndNumeroNotOrderByDateCreationAsc(
                StatutCommande.EN_ATTENTE_CONFIRMATION, apres, PageRequest.of(0, 1));
        return suivantes.isEmpty() ? ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build()
                : ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(CommandeAdminResume.de(suivantes.get(0)));
    }

    /** Annulations des 90 derniers jours par motif (faux numéros, injoignables, ruptures…). */
    @GetMapping("/statistiques-annulation")
    public ResponseEntity<Map<String, Long>> statistiquesAnnulation() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(detail.statistiquesAnnulation(horloge.instant().minus(Duration.ofDays(90))));
    }

    @Transactional
    @PostMapping("/{numero}/confirmer")
    public ResponseEntity<CommandeAdminResume> confirmer(@AuthenticationPrincipal Jwt jwt,
                                                         @PathVariable String numero) {
        Commande commande = gestion.confirmer(numero, auteur(jwt));
        journal.enregistrer("COMMANDE_CONFIRMEE", "Commande", numero,
                Map.of("statut", StatutCommande.EN_ATTENTE_CONFIRMATION.name()), Map.of("statut", commande.getStatut().name()));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(CommandeAdminResume.de(commande));
    }

    @Transactional
    @PostMapping("/{numero}/annuler")
    public ResponseEntity<CommandeAdminResume> annuler(@AuthenticationPrincipal Jwt jwt, @PathVariable String numero,
                                                       @Valid @RequestBody AnnulationRequete requete) {
        Commande commande = gestion.annuler(numero, auteur(jwt), requete.motif(), requete.precision());
        journal.enregistrer("COMMANDE_ANNULEE", "Commande", numero, null,
                Map.of("statut", commande.getStatut().name(), "motif", requete.motif().name()), requete.precision());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(CommandeAdminResume.de(commande));
    }

    @Transactional
    @PostMapping("/{numero}/preparer")
    public ResponseEntity<CommandeAdminResume> preparer(@AuthenticationPrincipal Jwt jwt, @PathVariable String numero) {
        Commande commande = gestion.preparer(numero, auteur(jwt));
        journal.enregistrer("COMMANDE_EN_PREPARATION", "Commande", numero, null, Map.of("statut", commande.getStatut().name()));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(CommandeAdminResume.de(commande));
    }

    @Transactional
    @PostMapping("/{numero}/expedier")
    public ResponseEntity<CommandeAdminResume> expedier(@AuthenticationPrincipal Jwt jwt, @PathVariable String numero) {
        Commande commande = gestion.expedier(numero, auteur(jwt));
        journal.enregistrer("COMMANDE_EXPEDIEE", "Commande", numero, null, Map.of("statut", commande.getStatut().name()));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(CommandeAdminResume.de(commande));
    }

    /**
     * La commande est livrée. Paiement à la livraison : corps obligatoire (montant encaissé, moyen, motif de l'écart
     * si le montant est inférieur au total) ; la facture est émise à ce moment. Commande déjà payée en ligne : pas de
     * corps. Un montant supérieur au total est refusé (422).
     */
    @Transactional
    @PostMapping("/{numero}/livrer")
    public ResponseEntity<LivraisonResultat> livrer(@AuthenticationPrincipal Jwt jwt, @PathVariable String numero,
                                                    @RequestBody(required = false) LivraisonRequete requete) {
        LivraisonResultat resultat = encaissement.livrer(numero, auteur(jwt), Long.valueOf(jwt.getSubject()), requete);
        Map<String, Object> apres = new LinkedHashMap<>();
        apres.put("statut", StatutCommande.LIVREE.name());
        apres.put("total", resultat.total());
        apres.put("montantRecu", resultat.montantRecu());
        apres.put("ecartEncaissement", resultat.ecartEncaissement());
        journal.enregistrer("COMMANDE_LIVREE", "Commande", numero, null, apres);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(resultat);
    }

    /**
     * Le client a perdu son lien : un nouveau lien lui est envoyé (e-mail et message). L'ancien cesse de
     * fonctionner ; le lien n'est jamais renvoyé dans la réponse.
     */
    @Transactional
    @PostMapping("/{numero}/renvoyer-lien-suivi")
    public ResponseEntity<Void> renvoyerLienSuivi(@AuthenticationPrincipal Jwt jwt, @PathVariable String numero) {
        gestion.renvoyerLienSuivi(numero, auteur(jwt));
        journal.enregistrer("LIEN_SUIVI_RENVOYE", "Commande", numero, null, null);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private static String auteur(Jwt jwt) {
        return jwt.getClaimAsString(JetonAccesService.REVENDICATION_EMAIL);
    }
}
