package sn.boutique.catalogue.web;

import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.catalogue.dto.MarqueAdmin.Detail;
import sn.boutique.catalogue.dto.MarqueAdmin.Ligne;
import sn.boutique.catalogue.dto.MarqueAdmin.Requete;
import sn.boutique.catalogue.service.MarqueAdminService;
import sn.boutique.catalogue.service.MarqueAdminService.Resultat;

/** Marques dans le back-office : administration seulement (règles dans SecuriteConfig). Réponses {@code no-store}. */
@RestController
@RequestMapping("/api/admin/marques")
@RequiredArgsConstructor
public class AdminMarqueControleur {

    private final MarqueAdminService marques;
    private final JournalAdministration journal;

    @GetMapping
    public ResponseEntity<List<Ligne>> lister() {
        return sansCache(marques.lister());
    }

    @GetMapping("/{id}")
    public ResponseEntity<Detail> lire(@PathVariable Long id) {
        return sansCache(marques.lire(id));
    }

    @Transactional
    @PostMapping
    public ResponseEntity<Detail> creer(@Valid @RequestBody Requete requete,
                                        @RequestParam(defaultValue = "false") boolean recupererAdresse) {
        Detail detail = marques.creer(requete, recupererAdresse);
        journal.enregistrer("MARQUE_CREEE", "Marque", detail.id(), null, Map.of("nom", detail.nom(), "slug", detail.slug()));
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(detail);
    }

    @Transactional
    @PutMapping("/{id}")
    public ResponseEntity<Detail> modifier(@PathVariable Long id, @Valid @RequestBody Requete requete,
                                           @RequestParam(defaultValue = "false") boolean confirmerRenommage,
                                           @RequestParam(defaultValue = "false") boolean recupererAdresse) {
        Resultat resultat = marques.modifier(id, requete, confirmerRenommage, recupererAdresse);
        journal.enregistrer("MARQUE_MODIFIEE", "Marque", id, resultat.avant(), resultat.apres());
        return sansCache(resultat.detail());
    }

    @Transactional
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> supprimer(@PathVariable Long id) {
        Map<String, Object> resume = marques.supprimer(id);
        journal.enregistrer("MARQUE_SUPPRIMEE", "Marque", id, resume, null);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @PostMapping(value = "/{id}/logo", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Detail> remplacerLogo(@PathVariable Long id, @RequestParam("fichier") MultipartFile fichier) {
        return sansCache(marques.remplacerLogo(id, fichier));
    }

    @DeleteMapping("/{id}/logo")
    public ResponseEntity<Detail> retirerLogo(@PathVariable Long id) {
        return sansCache(marques.retirerLogo(id));
    }

    private static <T> ResponseEntity<T> sansCache(T corps) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(corps);
    }
}
