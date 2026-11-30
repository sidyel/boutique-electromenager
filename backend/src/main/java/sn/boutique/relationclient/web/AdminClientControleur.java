package sn.boutique.relationclient.web;

import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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
import sn.boutique.catalogue.dto.PageReponse;
import sn.boutique.relationclient.dto.RelationClient.Blocage;
import sn.boutique.relationclient.dto.RelationClient.BlocageRequete;
import sn.boutique.relationclient.dto.RelationClient.ClientFiche;
import sn.boutique.relationclient.dto.RelationClient.ClientLigne;
import sn.boutique.relationclient.dto.RelationClient.LeveeRequete;
import sn.boutique.relationclient.service.ClientAdminService;
import sn.boutique.relationclient.service.ClientAdminService.Export;
import sn.boutique.relationclient.service.TelephoneBloqueService;

/**
 * Clients (lecture seule) et blocage du paiement à la livraison par numéro de téléphone. Clients, fiche et blocages :
 * SERVICE_CLIENT, ADMIN, SUPER_ADMIN ; export CSV : ADMIN et SUPER_ADMIN avec réauthentification TOTP, journalisé
 * (règles dans SecuriteConfig).
 */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminClientControleur {

    private static final int TAILLE_MAX = 100;

    private final ClientAdminService clients;
    private final TelephoneBloqueService blocages;
    private final JournalAdministration journal;

    @GetMapping("/clients")
    public ResponseEntity<PageReponse<ClientLigne>> lister(@RequestParam(required = false) String q,
                                                           @RequestParam(defaultValue = "1") int page,
                                                           @RequestParam(defaultValue = "25") int taille) {
        return sansCache(clients.lister(q, Math.max(page, 1), Math.clamp(taille, 1, TAILLE_MAX)));
    }

    @GetMapping("/clients/{id}")
    public ResponseEntity<ClientFiche> fiche(@PathVariable Long id) {
        return sansCache(clients.fiche(id));
    }

    @ReauthentificationRequise
    @GetMapping("/clients/export.csv")
    public ResponseEntity<byte[]> exporter() {
        Export export = clients.exporter();
        journal.enregistrer("EXPORT_CLIENTS", "Utilisateur", "export", null, Map.of("lignes", export.lignes()));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("clients.csv").build().toString())
                .header("X-Content-Type-Options", "nosniff").body(export.octets());
    }

    @GetMapping("/blocages-telephone")
    public ResponseEntity<List<Blocage>> lister(@RequestParam(defaultValue = "true") boolean actifs) {
        return sansCache(blocages.lister(actifs));
    }

    @Transactional
    @PostMapping("/blocages-telephone")
    public ResponseEntity<Blocage> bloquer(@Valid @RequestBody BlocageRequete requete) {
        Blocage blocage = blocages.bloquer(requete.telephone(), requete.motif());
        journal.enregistrer("PAIEMENT_LIVRAISON_BLOQUE", "TelephoneBloque", blocage.id(), null,
                Map.of("telephone", blocage.telephone(), "motif", blocage.motif()));
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(blocage);
    }

    @Transactional
    @PostMapping("/blocages-telephone/{id}/lever")
    public ResponseEntity<Blocage> lever(@PathVariable Long id, @Valid @RequestBody LeveeRequete requete) {
        Blocage avant = blocages.lire(id);
        Blocage apres = blocages.lever(id, requete.motif());
        journal.enregistrer("PAIEMENT_LIVRAISON_DEBLOQUE", "TelephoneBloque", id,
                Map.of("telephone", avant.telephone(), "motifBlocage", avant.motif()),
                Map.of("telephone", apres.telephone(), "motifLevee", apres.motifLevee()));
        return sansCache(apres);
    }

    private static <T> ResponseEntity<T> sansCache(T corps) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(corps);
    }
}
