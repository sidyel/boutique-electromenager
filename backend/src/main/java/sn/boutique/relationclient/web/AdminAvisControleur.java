package sn.boutique.relationclient.web;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.catalogue.dto.PageReponse;
import sn.boutique.relationclient.dto.RelationClient.AvisAdmin;
import sn.boutique.relationclient.dto.RelationClient.DecisionAvisRequete;
import sn.boutique.relationclient.dto.RelationClient.RejetAvisRequete;
import sn.boutique.relationclient.dto.RelationClient.ReponseAvisRequete;
import sn.boutique.relationclient.service.AvisAdminService;
import sn.boutique.relationclient.service.AvisAdminService.Resultat;

/** Modération des avis : SERVICE_CLIENT, ADMIN et SUPER_ADMIN (règles dans SecuriteConfig). Journal avant/après. */
@RestController
@RequestMapping("/api/admin/avis")
@RequiredArgsConstructor
public class AdminAvisControleur {

    private static final int TAILLE_MAX = 100;

    private final AvisAdminService avis;
    private final JournalAdministration journal;

    /** {@code statut} : EN_ATTENTE (par défaut), APPROUVE, REJETE ou TOUS. */
    @GetMapping
    public ResponseEntity<PageReponse<AvisAdmin>> lister(@RequestParam(defaultValue = "EN_ATTENTE") String statut,
                                                         @RequestParam(required = false) String q,
                                                         @RequestParam(defaultValue = "1") int page,
                                                         @RequestParam(defaultValue = "20") int taille) {
        return sansCache(avis.lister(statut, q, Math.max(page, 1), Math.clamp(taille, 1, TAILLE_MAX)));
    }

    @GetMapping("/{id}")
    public ResponseEntity<AvisAdmin> lire(@PathVariable Long id) {
        return sansCache(avis.lire(id));
    }

    @Transactional
    @PostMapping("/{id}/approuver")
    public ResponseEntity<AvisAdmin> approuver(@PathVariable Long id, @Valid @RequestBody DecisionAvisRequete requete) {
        return journaliser("AVIS_APPROUVE", id, avis.approuver(id, requete.version()));
    }

    @Transactional
    @PostMapping("/{id}/rejeter")
    public ResponseEntity<AvisAdmin> rejeter(@PathVariable Long id, @Valid @RequestBody RejetAvisRequete requete) {
        return journaliser("AVIS_REJETE", id, avis.rejeter(id, requete.version(), requete.motif()));
    }

    @Transactional
    @PutMapping("/{id}/reponse")
    public ResponseEntity<AvisAdmin> repondre(@PathVariable Long id, @Valid @RequestBody ReponseAvisRequete requete) {
        return journaliser("AVIS_REPONSE_BOUTIQUE", id, avis.repondre(id, requete.version(), requete.reponse()));
    }

    private ResponseEntity<AvisAdmin> journaliser(String action, Long id, Resultat resultat) {
        journal.enregistrer(action, "Avis", id, resultat.avant(), resultat.apres());
        return sansCache(resultat.avis());
    }

    private static <T> ResponseEntity<T> sansCache(T corps) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(corps);
    }
}
