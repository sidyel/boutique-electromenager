package sn.boutique.contenu.web;

import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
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
import sn.boutique.administration.journal.JournalAdministration;
import sn.boutique.contenu.dto.ContenuAdmin.ModelePage;
import sn.boutique.contenu.dto.ContenuAdmin.PageDetail;
import sn.boutique.contenu.dto.ContenuAdmin.PageLigne;
import sn.boutique.contenu.dto.ContenuAdmin.PageRequete;
import sn.boutique.contenu.service.PageAdminService;
import sn.boutique.contenu.service.PageAdminService.Resultat;

/**
 * Pages de contenu fixe dans le back-office : ADMIN et SUPER_ADMIN (règle dans SecuriteConfig). {@code confirmer=true} :
 * « Publier quand même » une page qui porte encore un marqueur de modèle à relire.
 */
@RestController
@RequestMapping("/api/admin/pages")
@RequiredArgsConstructor
public class AdminPageControleur {

    private final PageAdminService pages;
    private final JournalAdministration journal;

    @GetMapping
    public ResponseEntity<List<PageLigne>> lister() {
        return sansCache(pages.lister());
    }

    @GetMapping("/modeles")
    public ResponseEntity<List<ModelePage>> modeles() {
        return sansCache(pages.modeles());
    }

    @GetMapping("/{id}")
    public ResponseEntity<PageDetail> lire(@PathVariable Long id) {
        return sansCache(pages.lire(id));
    }

    @Transactional
    @PostMapping("/modeles/{slug}")
    public ResponseEntity<PageDetail> creerDepuisModele(@PathVariable String slug) {
        PageDetail detail = pages.creerDepuisModele(slug);
        journal.enregistrer("PAGE_CREEE_DEPUIS_MODELE", "PageStatique", detail.id(), null, Map.of("slug", detail.slug()));
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(detail);
    }

    @Transactional
    @PostMapping
    public ResponseEntity<PageDetail> creer(@RequestParam(defaultValue = "false") boolean confirmer,
                                            @Valid @RequestBody PageRequete requete) {
        PageDetail detail = pages.creer(requete, confirmer);
        journal.enregistrer("PAGE_CREEE", "PageStatique", detail.id(), null,
                Map.of("slug", detail.slug(), "publiee", detail.publiee()));
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(detail);
    }

    @Transactional
    @PutMapping("/{id}")
    public ResponseEntity<PageDetail> modifier(@PathVariable Long id, @RequestParam(defaultValue = "false") boolean confirmer,
                                               @Valid @RequestBody PageRequete requete) {
        Resultat resultat = pages.modifier(id, requete, confirmer);
        journal.enregistrer("PAGE_MODIFIEE", "PageStatique", id, resultat.avant(), resultat.apres());
        return sansCache(resultat.detail());
    }

    @Transactional
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> supprimer(@PathVariable Long id) {
        Map<String, Object> resume = pages.supprimer(id);
        journal.enregistrer("PAGE_SUPPRIMEE", "PageStatique", id, resume, null);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private static <T> ResponseEntity<T> sansCache(T corps) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(corps);
    }
}
